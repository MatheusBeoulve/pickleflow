#!/usr/bin/env python3
"""Compare Cucumber's and PickleFlow's cucumber.json reports for equality.

Mirrors CucumberParityTest's normalization rules:
- Features are sorted by URI.
- Run-to-run fields (duration, start_timestamp) are replaced with placeholders.
- error_message is compared by its first line only (stack frames differ per runner).
"""

import json
import sys
from pathlib import Path


def clean(value):
    if isinstance(value, dict):
        result = {}
        for key, item in value.items():
            if key in ("duration", "start_timestamp"):
                result[key] = f"<{key}>"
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


def strip_generic_type_args(location: str) -> str:
    """Erase generic type arguments from a method signature (e.g. List<String> -> List)."""
    out = []
    depth = 0
    for ch in location:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth = max(0, depth - 1)
        elif depth == 0:
            out.append(ch)
    return "".join(out)


def compare(path: str, cucumber, pickleflow, differences: set[str], erase_cucumber_location: bool = False):
    if isinstance(cucumber, dict) and isinstance(pickleflow, dict):
        for key in sorted(set(cucumber.keys()) | set(pickleflow.keys())):
            at = key if not path else f"{path}.{key}"
            if key not in pickleflow:
                differences.add(f"{at}: only Cucumber writes it")
            elif key not in cucumber:
                differences.add(f"{at}: only PickleFlow writes it")
            else:
                compare(at, cucumber[key], pickleflow[key], differences, erase_cucumber_location)
    elif isinstance(cucumber, list) and isinstance(pickleflow, list):
        if len(cucumber) != len(pickleflow):
            differences.add(f"{path}[]: Cucumber writes {len(cucumber)}, PickleFlow {len(pickleflow)}")
        for one, other in zip(cucumber, pickleflow):
            compare(f"{path}[]", one, other, differences, erase_cucumber_location)
    elif type(cucumber) is not type(pickleflow) or cucumber != pickleflow:
        if (
            erase_cucumber_location
            and path.endswith(".match.location")
            and isinstance(cucumber, str)
            and isinstance(pickleflow, str)
            and strip_generic_type_args(cucumber) == pickleflow
        ):
            return
        differences.add(f"{path}: Cucumber writes {shown(cucumber)}, PickleFlow {shown(pickleflow)}")


def main() -> int:
    args = sys.argv[1:]
    erase_cucumber_location = False
    if "--erase-cucumber-location" in args:
        erase_cucumber_location = True
        args = [a for a in args if a != "--erase-cucumber-location"]
    if len(args) != 2:
        print(f"Usage: {sys.argv[0]} [--erase-cucumber-location] <cucumber.json> <pickleflow.json>", file=sys.stderr)
        return 2

    cucumber_path = Path(args[0])
    pickleflow_path = Path(args[1])
    if not cucumber_path.is_file():
        print(f"ERROR: Missing Cucumber report: {cucumber_path}", file=sys.stderr)
        return 2
    if not pickleflow_path.is_file():
        print(f"ERROR: Missing PickleFlow report: {pickleflow_path}", file=sys.stderr)
        return 2

    cucumber = normalised(cucumber_path)
    pickleflow = normalised(pickleflow_path)
    differences: set[str] = set()
    compare("", cucumber, pickleflow, differences, erase_cucumber_location)

    if differences:
        print(f"cucumber.json differs between Cucumber and PickleFlow ({len(differences)} difference(s)):")
        for diff in sorted(differences):
            print(f"  - {diff}")
        return 1

    print(f"cucumber.json reports match ({len(cucumber)} feature(s)).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
