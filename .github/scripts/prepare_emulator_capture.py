#!/usr/bin/env python3
"""Dismiss only the known Pixel Launcher ANR dialog before UI screenshots."""

from __future__ import annotations

import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


def adb(*args: str) -> str:
    result = subprocess.run(
        ["adb", *args], check=True, text=True, capture_output=True, timeout=45
    )
    return result.stdout


def current_ui() -> tuple[ET.Element, list[str]]:
    adb("shell", "uiautomator", "dump", "--compressed", "/sdcard/metriq-window.xml")
    xml = adb("shell", "cat", "/sdcard/metriq-window.xml")
    root = ET.fromstring(xml)
    labels = [
        value
        for node in root.iter()
        for value in (node.attrib.get("text", ""), node.attrib.get("content-desc", ""))
        if value
    ]
    return root, labels


def main() -> int:
    _, labels = current_ui()
    dialog_titles = [label for label in labels if "not responding" in label.lower()]
    if dialog_titles:
        if not any("pixel launcher" in title.lower() for title in dialog_titles):
            print(f"Unexpected app ANR dialog before capture: {dialog_titles}", file=sys.stderr)
            return 1

        root, _ = current_ui()
        wait_bounds = next(
            (
                node.attrib.get("bounds", "")
                for node in root.iter()
                if node.attrib.get("text", "").strip().lower() == "wait"
            ),
            "",
        )
        match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", wait_bounds)
        if not match:
            print("Pixel Launcher ANR dialog did not expose its Wait button", file=sys.stderr)
            return 1
        x1, y1, x2, y2 = map(int, match.groups())
        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        time.sleep(2)
        _, labels = current_ui()
        if any("not responding" in label.lower() for label in labels):
            print("ANR dialog remained after tapping Wait", file=sys.stderr)
            return 1
        print("Dismissed the Pixel Launcher emulator ANR dialog before capture.")

    activities = adb("shell", "dumpsys", "activity", "activities")
    resumed_lines = [
        line
        for line in activities.splitlines()
        if "mResumedActivity" in line or "topResumedActivity" in line
    ]
    if not any("com.metriq.app" in line for line in resumed_lines):
        detail = " | ".join(line.strip() for line in resumed_lines) or "no resumed activity reported"
        print(f"Metriq is not the resumed activity before capture: {detail}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
