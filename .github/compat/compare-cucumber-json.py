#!/usr/bin/env python3
"""Compare Cucumber's and PickleFlow's cucumber.json reports for equality.

Mirrors CucumberParityTest's normalization rules:
- Features are sorted by URI.
- Run-to-run fields (duration, start_timestamp) are replaced with placeholders.
- error_message is compared by its first line only (stack frames differ per runner).
"""

import json
import re
import sys
from pathlib import Path


_GENERIC_ARGS = re.compile(r"<[^<>]*>")


def normalize_uri(uri: str) -> str:
    if uri.startswith("classpath:"):
        return uri.removeprefix("classpath:")
    marker = "/src/test/resources/"
    if marker in uri:
        return uri.split(marker, 1)[1]
    return uri


def normalize_location(location: str) -> str:
    while True:
        stripped = _GENERIC_ARGS.sub("", location)
        if stripped == location:
            return stripped
        location = stripped


def clean(value):
    if isinstance(value, dict):
        result = {}
        for key, item in value.items():
            if key in ("duration", "start_timestamp"):
                result[key] = f"<{key}>"
            elif key == "uri" and isinstance(item, str):
                result[key] = normalize_uri(item)
            elif key == "location" and isinstance(item, str):
                result[key] = normalize_location(item)
            elif key == "error_message" and isinstance(item, str):
                lines = item.splitlines()
                result[key] = lines[0].strip() if lines else ""
            else:
                result[key] = clean(item)
        return result
    if isinstance(value, list):
        return [clean(item) for item in value]
    return value


def normalised(path: Path):
    with path.open(encoding="utf-8") as handle:
        raw = json.load(handle)
    if not isinstance(raw, list):
        raise ValueError(f"{path}: expected top-level JSON array, got {type(raw).__name__}")
    features = [clean(item) for item in raw]
    features.sort(key=lambda feature: feature.get("uri", "") if isinstance(feature, dict) else "")
    return features


def shown(value) -> str:
    if isinstance(value, str):
        text = '"' + value.replace("\n", "\\n") + '"'
    elif isinstance(value, (int, float)) and not isinstance(value, bool):
        text = str(value)
    elif isinstance(value, dict):
        text = "an object"
    elif isinstance(value, list):
        text = "a list"
    elif value is None:
        text = "null"
    else:
        text = str(value).lower()
    return text if len(text) <= 100 else text[:100] + "..."


def compare(path: str, cucumber, pickleflow, differences: set[str]):
    if isinstance(cucumber, dict) and isinstance(pickleflow, dict):
        for key in sorted(set(cucumber.keys()) | set(pickleflow.keys())):
            at = key if not path else f"{path}.{key}"
            if key not in pickleflow:
                differences.add(f"{at}: only Cucumber writes it")
            elif key not in cucumber:
                differences.add(f"{at}: only PickleFlow writes it")
            else:
                compare(at, cucumber[key], pickleflow[key], differences)
    elif isinstance(cucumber, list) and isinstance(pickleflow, list):
        if len(cucumber) != len(pickleflow):
            differences.add(f"{path}[]: Cucumber writes {len(cucumber)}, PickleFlow {len(pickleflow)}")
        for one, other in zip(cucumber, pickleflow):
            compare(f"{path}[]", one, other, differences)
    elif type(cucumber) is not type(pickleflow) or cucumber != pickleflow:
        differences.add(f"{path}: Cucumber writes {shown(cucumber)}, PickleFlow {shown(pickleflow)}")


def main() -> int:
    if len(sys.argv) != 3:
        print(f"Usage: {sys.argv[0]} <cucumber.json> <pickleflow.json>", file=sys.stderr)
        return 2

    cucumber_path = Path(sys.argv[1])
    pickleflow_path = Path(sys.argv[2])
    if not cucumber_path.is_file():
        print(f"ERROR: Missing Cucumber report: {cucumber_path}", file=sys.stderr)
        return 2
    if not pickleflow_path.is_file():
        print(f"ERROR: Missing PickleFlow report: {pickleflow_path}", file=sys.stderr)
        return 2

    cucumber = normalised(cucumber_path)
    pickleflow = normalised(pickleflow_path)
    differences: set[str] = set()
    compare("", cucumber, pickleflow, differences)

    if differences:
        print(f"cucumber.json differs between Cucumber and PickleFlow ({len(differences)} difference(s)):")
        for diff in sorted(differences):
            print(f"  - {diff}")
        return 1

    print(f"cucumber.json reports match ({len(cucumber)} feature(s)).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
