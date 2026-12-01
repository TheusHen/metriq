# Food data and attribution

The bundled food database combines the following redistributable sources:

- **USDA FoodData Central, SR Legacy (April 2018)**, under CC0 1.0. The embedded pack keeps the source name with each row. USDA requests attribution to FoodData Central: <https://fdc.nal.usda.gov/>.
- **Open Food Facts**, under the Open Database License (ODbL 1.0), including barcoded products from the original seed and live search/barcode results. The app labels these entries “Open Food Facts.” Its database requires attribution and share-alike; individual contents are provided under the Database Contents License. See [Open Food Facts reuse terms](https://world.openfoodfacts.org/terms-of-use) and [API conditions](https://support.openfoodfacts.org/help/en-gb/12-api-data-reuse/94-are-there-conditions-to-use-the-api).
- **Metriq seed rows without recorded upstream provenance**, labeled “Metriq seed (source unspecified).” These records are preserved for backward compatibility; their values should be reviewed before relying on them for medical or precision use.

Because the bundled database includes Open Food Facts records together with CC0 data, the combined food database is offered under [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/). This data license applies to the food database, not to the Metriq application source code, which is licensed under AGPL-3.0. The exact source is stored on each food row in the 27-column pack format; older 26-column packs remain readable and carry no per-row source field.

The shipped offline pack is built by `metriq-foodpacks/scripts/build_offline_pack.py` from the official SR Legacy archive plus the existing seed rows. The pack generator preserves each row's source and writes atomically only after validating row count and the 2 MB asset limit.
