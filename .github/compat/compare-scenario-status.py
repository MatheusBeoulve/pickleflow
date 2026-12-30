#!/usr/bin/env python3
"""Compare each scenario's status in two cucumber.json reports, per module: Cucumber's and PickleFlow's.

For a target's own build, whose cucumber.json may come from its own formatter: a scenario is keyed by its feature's
URI (without classpath: or file: and the folders before the resources root) and its line, and its status is
failed if a step or hook failed, else passed if one passed and the rest passed or were skipped (a step skipped
alone, such as by a guard), else the statuses it has (skipped, pending, undefined).

Usage: compare-scenario-status.py [--known <file>] <module> <cucumber.json> <pickleflow.json> [<module> ...]

Known differences, one per line as printed (# comments), are allowed and must still occur: one that no longer does
fails the comparison, so the list shrinks as PickleFlow catches up.
"""

import json
import sys
from pathlib import Path


def uri_of(feature) -> str:
    uri = feature.get("uri", "")
    for prefix in ("classpath:", "file:"):
        if uri.startswith(prefix):
            uri = uri[len(prefix):]
    for root in ("src/test/resources/", "target/test-classes/"):
        if root in uri:
            uri = uri.split(root, 1)[1]
    return uri.lstrip("/")


def status_of(element) -> str:
    statuses = [part.get("result", {}).get("status", "unknown")
                for key in ("before", "steps", "after")
                for part in element.get(key, [])]
    if "failed" in statuses:
        return "failed"
    if "passed" in statuses and all(status in ("passed", "skipped") for status in statuses):
        return "passed"
    return ",".join(sorted(set(statuses))) or "empty"


def scenarios(path: Path) -> dict:
    if not path.is_file():
        return {}
    with path.open(encoding="utf-8") as handle:
        features = json.load(handle)
    result = {}
    for feature in features:
        for element in feature.get("elements", []):
            if element.get("type") == "background":
                continue
            key = f"{uri_of(feature)}:{element.get('line')}"
            result[key] = (element.get("name", ""), status_of(element))
    return result


def main() -> int:
    args = sys.argv[1:]
    known = set()
    if args[:1] == ["--known"]:
        for line in Path(args[1]).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                known.add(line)
        args = args[2:]
    if not args or len(args) % 3:
        print(__doc__, file=sys.stderr)
        return 2

    differences = []
    compared = 0
    for at in range(0, len(args), 3):
        module, cucumber_path, pickleflow_path = args[at], Path(args[at + 1]), Path(args[at + 2])
        cucumber = scenarios(cucumber_path)
        pickleflow = scenarios(pickleflow_path)
        if not cucumber:
            differences.append(f"{module}: Cucumber reported no scenarios ({cucumber_path})")
        if not pickleflow:
            differences.append(f"{module}: PickleFlow reported no scenarios ({pickleflow_path})")
        passed = sum(1 for _, status in cucumber.values() if status == "passed")
        print(f"{module}: Cucumber {len(cucumber)} scenarios ({passed} passed), PickleFlow {len(pickleflow)}")
        for key in sorted(set(cucumber) | set(pickleflow)):
            compared += 1
            if key not in pickleflow:
                differences.append(f"{module} {key}: only Cucumber runs \"{cucumber[key][0]}\"")
            elif key not in cucumber:
                differences.append(f"{module} {key}: only PickleFlow runs \"{pickleflow[key][0]}\"")
            elif cucumber[key][1] != pickleflow[key][1]:
                differences.append(f"{module} {key}: Cucumber {cucumber[key][1]}, PickleFlow {pickleflow[key][1]}"
                                   f" \"{cucumber[key][0]}\"")

    unexpected = [difference for difference in differences if difference not in known]
    gone = sorted(known - set(differences))
    for difference in unexpected:
        print(f"  - {difference}")
    for difference in gone:
        print(f"  - no longer differs, remove from the known differences: {difference}")
    if unexpected or gone:
        print(f"Scenario statuses differ: {len(unexpected)} unexpected, {len(gone)} known no longer differing,"
              f" of {compared} scenarios")
        return 1
    print(f"Scenario statuses match: {compared} scenarios, {len(known)} known differences")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
