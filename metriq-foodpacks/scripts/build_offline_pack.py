#!/usr/bin/env python3
"""Build Metriq's offline generic-food pack from USDA's public SR Legacy archive."""
import argparse
import io
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).parent
ROOT = HERE.parent.parent
sys.path.insert(0, str(HERE))

from convert_expanded import build_pack, read_seed_pack, write_if_valid
from process_usda import _convert_normalized, load_mapping

USDA_URL = "https://fdc.nal.usda.gov/fdc-datasets/FoodData_Central_sr_legacy_food_csv_2018-04.zip"
USDA_DIRECTORY = "FoodData_Central_sr_legacy_food_csv_2018-04"
DEFAULT_OUT = ROOT / "core-data" / "src" / "main" / "assets" / "foods.tsv"
DEFAULT_SEED = HERE.parent / "data" / "seed_foods.tsv"
DEFAULT_MAPPING = HERE.parent / "config" / "usda_nutrients.yaml"
USER_AGENT = "Metriq/0.1 (offline food-pack builder; USDA FoodData Central)"


def download_archive():
    request = urllib.request.Request(USDA_URL, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=90) as response:
        data = response.read(25_000_001)
    if len(data) > 25_000_000:
        raise ValueError("USDA archive exceeded the 25 MB download limit")
    return data


def build(out=DEFAULT_OUT, seed=DEFAULT_SEED, mapping_path=DEFAULT_MAPPING, max_bytes=2_000_000):
    archive_data = download_archive()
    with tempfile.TemporaryDirectory(prefix="metriq-usda-") as temp_dir:
        with zipfile.ZipFile(io.BytesIO(archive_data)) as archive:
            expected = {
                f"{USDA_DIRECTORY}/food.csv",
                f"{USDA_DIRECTORY}/food_nutrient.csv",
            }
            if not expected.issubset(set(archive.namelist())):
                raise ValueError("USDA archive is missing the expected SR Legacy tables")
            root = Path(temp_dir)
            food_path = root / "food.csv"
            nutrient_path = root / "food_nutrient.csv"
            food_path.write_bytes(archive.read(f"{USDA_DIRECTORY}/food.csv"))
            nutrient_path.write_bytes(archive.read(f"{USDA_DIRECTORY}/food_nutrient.csv"))

        usda_rows = _convert_normalized(
            food_path, nutrient_path, load_mapping(mapping_path), limit=20_000,
        )
        for row in usda_rows:
            row["source"] = "USDA FoodData Central SR Legacy (April 2018)"

    seed_rows = read_seed_pack(seed) if Path(seed).exists() else []
    for row in seed_rows:
        row["source"] = row.get("source") or "Metriq seed (source unspecified)"
    rows = build_pack(seed_rows, usda_rows, [], staples_cap=10_000, branded_cap=200)
    write_if_valid(rows, out, max_bytes=max_bytes, min_rows=100, require_barcode=False)
    return len(rows), Path(out).stat().st_size


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--seed", type=Path, default=DEFAULT_SEED)
    parser.add_argument("--mapping", type=Path, default=DEFAULT_MAPPING)
    parser.add_argument("--max-bytes", type=int, default=2_000_000)
    args = parser.parse_args()
    count, size = build(args.out, args.seed, args.mapping, args.max_bytes)
    print(f"wrote {count} foods ({size} bytes) to {args.out}")
