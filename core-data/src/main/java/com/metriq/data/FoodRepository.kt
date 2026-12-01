package com.metriq.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import com.metriq.data.db.MetriqDatabase
import org.json.JSONArray
import org.json.JSONObject

data class FoodHit(
    val id: Long,
    val name: String,
    val brand: String?,
    val category: String?,
    val iconId: String?,
    val calories: Double,
    val protein: Double,
    val fat: Double,
    val carbs: Double,
    val servingLabel: String?,
    val servingGrams: Double?,
    /** Barcode from the upstream provider when available; optional for source compatibility. */
    val barcode: String? = null,
    val source: String? = null,
    /** Bit 0..3 indicate known kcal, protein, fat and carbohydrate values. */
    val macroCoverage: Int = 15,
)

/**
 * Food search with FTS5. FTS is driven with raw SQL because SQLDelight's generator cannot
 * resolve implicit rowid columns on virtual tables.
 */
class FoodRepository(
    private val db: MetriqDatabase,
    private val driver: SqlDriver,
    private val notifier: DataChangeNotifier? = null,
) {

    companion object {
        /** Online hits are cached in a single settings value; no new schema is needed. */
        const val ONLINE_CACHE_KEY = "food_online_cache_v1"
        const val ONLINE_CACHE_MAX = 200
        const val ONLINE_HIT_LIMIT = 40
        private const val SEED_BATCH_SIZE = 250
        /** Dedicated completion marker: an interrupted seed leaves it unset and is retried. */
        const val SEED_MARKER_KEY = "foods_seeded_v2"
    }

    fun count(): Long = db.metriqQueries.countFood().executeAsOne()

    fun seedIfNeeded(assetText: String) {
        synchronized(db) {
            if (db.metriqQueries.settingValue(SEED_MARKER_KEY).executeAsOneOrNull() != null) return
            val rows = assetText.lineSequence()
                .map { it.split('\t') }
                .filter { it.size >= 11 && it[0].isNotBlank() }
                .filterNot { isHeaderRow(it) }
                .toList()
            rows.chunked(SEED_BATCH_SIZE).forEach { batch ->
                db.transaction { seedRows(batch) }
            }
            // The marker commits only after every batch. A retry after process death
            // skips committed rows by name and brand, then resumes safely.
            db.transaction { db.metriqQueries.setSetting(SEED_MARKER_KEY, "1") }
        }
        notifier?.notify(DataType.FOOD_LOG)
    }

    private fun seedRows(assetText: String) {
        val rows = assetText.lineSequence()
            .map { it.split('\t') }
            .filter { it.size >= 11 && it[0].isNotBlank() }
            .filterNot { isHeaderRow(it) }
            .toList()
        seedRows(rows)
    }

    private fun seedRows(rows: List<List<String>>) {
        rows.forEach { cols ->
                val name = cols[0]
                val extended = cols.size >= 26
                val source = cols.getOrNull(26)?.ifBlank { null } ?: "bundled food data"
                val barcode = if (extended) cols[3].ifBlank { null } else null
                val rawBrand = cols[1].ifBlank { null }
                val brand = rawBrand?.takeUnless {
                    source == "Open Food Facts" && it.equals("OFF", ignoreCase = true)
                }
                // Idempotent per row: if a previous attempt already wrote this food,
                // skip it instead of creating a duplicate (custom foods are never touched).
                val existing = barcode?.let { db.metriqQueries.foodByBarcode(it).executeAsOneOrNull() }
                    ?: db.metriqQueries.foodByNameBrand(name, brand.orEmpty()).executeAsOneOrNull()
                if (existing != null) {
                    // One-time upgrade of rows seeded by the old 26-column pack. Keep
                    // user edits/custom rows intact while replacing the vague old tag.
                    if (existing.source == "base") {
                        db.metriqQueries.updateSeedFoodMetadata(source, brand, existing.id)
                    }
                    return@forEach
                }
                val offset = if (extended) 1 else 0
                db.metriqQueries.insertFood(
                    source = source,
                    sourceId = name,
                    barcode = barcode,
                    name = name,
                    brand = brand,
                    category = cols[2].ifBlank { null },
                    iconId = null,
                    calories = cols[3 + offset].toDoubleOrNull() ?: 0.0,
                    protein = cols[4 + offset].toDoubleOrNull() ?: 0.0,
                    fat = cols[5 + offset].toDoubleOrNull() ?: 0.0,
                    carbs = cols[6 + offset].toDoubleOrNull() ?: 0.0,
                    fiber = cols.getOrNull(7 + offset)?.toDoubleOrNull(),
                    sugar = cols.getOrNull(8 + offset)?.toDoubleOrNull(),
                    sodium = cols.getOrNull(9 + offset)?.toDoubleOrNull(),
                    servingLabel = cols.getOrNull(if (extended) 24 else 10)?.ifBlank { null },
                    servingGrams = cols.getOrNull(if (extended) 25 else 11)?.toDoubleOrNull(),
                    verified = 1L,
                    isCustom = 0L,
                    macroCoverage = listOf(3 + offset, 4 + offset, 5 + offset, 6 + offset)
                        .mapIndexedNotNull { index, column ->
                            if (cols.getOrNull(column)?.toDoubleOrNull() != null) 1 shl index else null
                        }.sum().toLong(),
                )
                val id = lastInsertedId()
                if (extended) {
                    val names = listOf(
                        "saturatedFat", "transFat", "cholesterol", "potassium", "calcium",
                        "iron", "magnesium", "zinc", "vitaminA", "vitaminC", "vitaminD",
                        "vitaminB12", "omega3",
                    )
                    val pairs = names.mapIndexedNotNull { i, key ->
                        cols.getOrNull(11 + i)?.toDoubleOrNull()?.let { "\"$key\":$it" }
                    }
                    if (pairs.isNotEmpty()) {
                        db.evolutionQueries.insertFoodMicros(id, pairs.joinToString(",", "{", "}"))
                    }
                }
        }
    }
    /**
     * Adds the rows of a validated food pack (no deletions). [afterInsert] runs
     * inside the same transaction, so pack metadata cannot be recorded unless every
     * row was committed. Shared by the bundled seed and the downloadable packs.
     */
    fun importPackTsv(tsv: String, afterInsert: (() -> Unit)? = null): Int {
        val before = count()
        db.transaction {
            seedRows(tsv)
            afterInsert?.invoke()
        }
        notifier?.notify(DataType.FOOD_LOG)
        return (count() - before).toInt()
    }

    /** Kept for source compatibility; search no longer depends on a separate index. */
    fun rebuildIndex() = Unit

    fun insertCustomFood(
        name: String,
        brand: String?,
        calories: Double,
        protein: Double,
        fat: Double,
        carbs: Double,
        fiber: Double?,
        sugar: Double?,
        sodium: Double?,
        servingLabel: String?,
        servingGrams: Double?,
    ): Long {
        var id = 0L
        db.transaction {
            db.metriqQueries.insertCustomFood(
                name, brand, calories, protein, fat, carbs, fiber, sugar, sodium, servingLabel, servingGrams,
            )
            id = lastInsertedId()
        }
        notifier?.notify(DataType.FOOD_LOG)
        return id
    }

    /**
     * Edits a user-created food in place. The SQL guards on `isCustom = 1`, so a seed or
     * online row can never be overwritten through this path. Logging rows keep pointing
     * at the same id, which is why an update (not delete + insert) is required.
     */
    fun updateCustomFood(
        id: Long,
        name: String,
        brand: String?,
        calories: Double,
        protein: Double,
        fat: Double,
        carbs: Double,
        fiber: Double?,
        sugar: Double?,
        sodium: Double?,
        servingLabel: String?,
        servingGrams: Double?,
    ) {
        db.metriqQueries.updateCustomFood(
            name, brand, calories, protein, fat, carbs, fiber, sugar, sodium,
            servingLabel, servingGrams, id,
        )
        notifier?.notify(DataType.FOOD_LOG)
    }

    /**
     * Turns a search hit into a row that can be logged. Online hits carry synthetic
     * negative ids (they are not database rows yet); logging them directly makes them
     * invisible to the INNER JOINs in `logsForDate` / `dailyIntake`.
     *
     * Repeated calls are idempotent: a hit is matched by barcode when it has one,
     * otherwise by name+brand. Positive ids are returned unchanged.
     */
    fun materialize(hit: FoodHit): Long {
        if (hit.id > 0) return hit.id
        var result = 0L
        db.transaction {
            // Re-check inside the transaction so concurrent materializations of the
            // same hit cannot both insert a row.
            val existing = hit.barcode?.takeIf { it.isNotBlank() }
                ?.let { db.metriqQueries.foodByBarcode(it).executeAsOneOrNull() }
                ?: db.metriqQueries.foodByNameBrand(hit.name, hit.brand.orEmpty()).executeAsOneOrNull()
            if (existing != null) {
                result = existing.id
            } else {
                db.metriqQueries.insertOnlineFood(
                    source = hit.source ?: "online",
                    sourceId = hit.barcode,
                    barcode = hit.barcode?.ifBlank { null },
                    name = hit.name,
                    brand = hit.brand,
                    category = hit.category,
                    calories = hit.calories,
                    protein = hit.protein,
                    fat = hit.fat,
                    carbs = hit.carbs,
                    servingLabel = hit.servingLabel,
                    servingGrams = hit.servingGrams,
                    macroCoverage = hit.macroCoverage.toLong(),
                )
                result = lastInsertedId()
            }
        }
        return result
    }

    fun byBarcode(barcode: String) = db.metriqQueries.foodByBarcode(barcode).executeAsOneOrNull()

    fun byId(id: Long) = db.metriqQueries.foodById(id).executeAsOneOrNull()

    fun recent(limit: Long = 30) = db.metriqQueries.recentFood(limit).executeAsList()

    /** Non-custom foods in stable insertion order, beginning with the bundled generic pack. */
    fun favorites(limit: Long = 6): List<FoodHit> = commonFoods(limit)

    fun commonFoods(limit: Long = 40): List<FoodHit> = db.metriqQueries.firstFoods(limit)
        .executeAsList()
        .map { food ->
            FoodHit(
                id = food.id,
                name = food.name,
                brand = food.brand,
                category = food.category,
                iconId = food.iconId,
                calories = food.calories,
                protein = food.protein,
                fat = food.fat,
                carbs = food.carbs,
                servingLabel = food.servingLabel,
                servingGrams = food.servingGrams,
                source = food.source,
                macroCoverage = food.macroCoverage.toInt(),
            )
        }

    /**
     * Device-compatible food search. Android's system SQLite does not always ship the FTS5
     * extension (e.g. Samsung/One UI), so search uses plain LIKE over the food table instead.
     * Only letters and digits (including accented ones) are kept, which also keeps
     * LIKE metacharacters out and makes malformed input harmless.
     */
    fun search(rawQuery: String, limit: Int = 40): List<FoodHit> {
        val terms = Regex("[\\p{L}\\p{N}]+").findAll(rawQuery)
            .map { it.value.lowercase() }
            .distinct()
            .take(6)
            .toList()
        if (terms.isEmpty()) return emptyList()

        val where = terms.joinToString(" AND ") {
            "(lower(f.name) LIKE ? OR lower(COALESCE(f.brand,'')) LIKE ? OR lower(COALESCE(f.category,'')) LIKE ?)"
        }
        val prefix = terms.first() + "%"
        val sql = """
            SELECT f.id, f.name, f.brand, f.category, f.iconId, f.calories,
                   f.protein, f.fat, f.carbs, f.servingLabel, f.servingGrams, f.source, f.macroCoverage
            FROM food f
            WHERE $where
            ORDER BY (lower(f.name) LIKE ? OR lower(COALESCE(f.brand,'')) LIKE ?) DESC,
                     f.isCustom DESC, f.name ASC
            LIMIT ?
        """.trimIndent()

        return try {
            driver.executeQuery(
                null,
                sql,
                { cursor ->
                    val out = ArrayList<FoodHit>()
                    while (cursor.next().value) out.add(cursor.toFoodHit())
                    QueryResult.Value(out)
                },
                terms.size * 3 + 3,
                {
                    var index = 0
                    terms.forEach { term ->
                        bindString(index++, "%$term%")
                        bindString(index++, "%$term%")
                        bindString(index++, "%$term%")
                    }
                    bindString(index++, prefix)
                    bindString(index++, prefix)
                    bindLong(index, limit.toLong())
                },
            ).value
        } catch (_: Exception) {
            // Search is best-effort: a bad query must never crash the screen.
            emptyList()
        }
    }

    /**
     * Unified search used by the multi-source search engine: bundled/online-imported
     * foods first, then the small cache of previously fetched online hits. Results
     * are de-duplicated by name+brand so the same food never appears twice.
     */
    fun searchAll(query: String, limit: Int = 40): List<FoodHit> {
        val local = search(query, limit)
        if (local.size >= limit) return local
        val cached = cachedOnline(query, limit - local.size)
        if (cached.isEmpty()) return local

        val seen = HashSet<String>()
        val combined = ArrayList<FoodHit>(local.size + cached.size)
        (local + cached).forEach { hit ->
            if (seen.add(cacheKey(hit))) combined.add(hit)
        }
        return combined
    }

    /** Store freshly fetched online hits, keeping the cache bounded and most-recent-first. */
    fun cacheOnline(hits: List<FoodHit>) {
        if (hits.isEmpty()) return
        val existing = decodeOnlineHits(db.metriqQueries.settingValue(ONLINE_CACHE_KEY).executeAsOneOrNull())
        val merged = (hits + existing)
            .filter { it.name.isNotBlank() }
            .distinctBy { cacheKey(it) }
            .take(ONLINE_CACHE_MAX)
        db.metriqQueries.setSetting(ONLINE_CACHE_KEY, encodeOnlineHits(merged))
    }

    /** Online hits from the cache whose name, brand or category matches the query terms. */
    fun cachedOnline(query: String, limit: Int = ONLINE_HIT_LIMIT): List<FoodHit> {
        val terms = Regex("[\\p{L}\\p{N}]+").findAll(query)
            .map { it.value.lowercase() }
            .distinct()
            .take(6)
            .toList()
        if (terms.isEmpty()) return emptyList()
        val raw = db.metriqQueries.settingValue(ONLINE_CACHE_KEY).executeAsOneOrNull()
        return decodeOnlineHits(raw)
            .filter { hit ->
                val haystack = listOfNotNull(hit.name, hit.brand, hit.category)
                    .joinToString(" ").lowercase()
                terms.all { haystack.contains(it) }
            }
            .take(limit)
    }

    /** Online hits carry synthetic ids, so identity must come from name+brand only. */
    private fun cacheKey(hit: FoodHit): String =
        "${hit.name.trim().lowercase()}|${hit.brand?.trim()?.lowercase().orEmpty()}"

    private fun encodeOnlineHits(hits: List<FoodHit>): String {
        val array = JSONArray()
        hits.forEach { hit ->
            val item = JSONObject().apply {
                put("id", hit.id)
                put("name", hit.name)
                putNullable("brand", hit.brand)
                putNullable("category", hit.category)
                putNullable("iconId", hit.iconId)
                put("calories", hit.calories)
                put("protein", hit.protein)
                put("fat", hit.fat)
                put("carbs", hit.carbs)
                putNullable("servingLabel", hit.servingLabel)
                hit.servingGrams?.let { put("servingGrams", it) }
                putNullable("barcode", hit.barcode)
                putNullable("source", hit.source)
                put("macroCoverage", hit.macroCoverage)
            }
            array.put(item)
        }
        return JSONObject().put("hits", array).toString()
    }

    private fun decodeOnlineHits(raw: String?): List<FoodHit> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONObject(raw).optJSONArray("hits") ?: return emptyList()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                FoodHit(
                    id = item.optLong("id"),
                    name = name,
                    brand = item.stringOrNull("brand"),
                    category = item.stringOrNull("category"),
                    iconId = item.stringOrNull("iconId"),
                    calories = item.optDouble("calories"),
                    protein = item.optDouble("protein"),
                    fat = item.optDouble("fat"),
                    carbs = item.optDouble("carbs"),
                    servingLabel = item.stringOrNull("servingLabel"),
                    servingGrams = if (item.has("servingGrams") && !item.isNull("servingGrams")) {
                        item.optDouble("servingGrams")
                    } else {
                        null
                    },
                    barcode = item.stringOrNull("barcode"),
                    source = item.stringOrNull("source"),
                    macroCoverage = item.optInt("macroCoverage", 0),
                )
            }
        } catch (_: Exception) {
            // A corrupt/legacy cache value must never break search.
            emptyList()
        }
    }

    private fun JSONObject.putNullable(key: String, value: String?) {
        if (!value.isNullOrBlank()) put(key, value)
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).ifBlank { null }

    private fun SqlCursor.toFoodHit() = FoodHit(
        id = getLong(0)!!,
        name = getString(1).orEmpty(),
        brand = getString(2)?.ifBlank { null },
        category = getString(3)?.ifBlank { null },
        iconId = getString(4)?.ifBlank { null },
        calories = getDouble(5) ?: 0.0,
        protein = getDouble(6) ?: 0.0,
        fat = getDouble(7) ?: 0.0,
        carbs = getDouble(8) ?: 0.0,
        servingLabel = getString(9)?.ifBlank { null },
        servingGrams = getDouble(10),
        source = getString(11),
        macroCoverage = getLong(12)?.toInt() ?: 0,
    )

    fun micros(id: Long): String? = db.evolutionQueries.selectFoodMicros(id).executeAsOneOrNull()

    /** Mirrors common.py:read_pack: an optional "name" header must not be seeded as a food. */
    private fun isHeaderRow(cols: List<String>): Boolean {
        if (cols[0].equals("name", ignoreCase = true)) return true
        val kcal = cols.getOrNull(if (cols.size >= 26) 4 else 3)?.trim().orEmpty()
        return kcal.isNotEmpty() && kcal.toDoubleOrNull() == null
    }

    private fun lastInsertedId(): Long = driver.executeQuery(
        null,
        "SELECT last_insert_rowid()",
        { cursor ->
            // Android cursors start at position -1; the JVM test driver happens to
            // auto-position. Always advance before reading so both behave the same.
            QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L)
        },
        0,
    ).value
}

