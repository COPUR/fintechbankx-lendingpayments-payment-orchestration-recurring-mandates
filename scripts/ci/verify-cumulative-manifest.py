#!/usr/bin/env python3
"""Verify cumulative regression manifest against executed Cucumber, scorecard, and JUnit test sources."""
import argparse
import json
import os
import re
import sys


def parse_manifest(path: str):
    section = None
    cucumber = []
    junit = []
    with open(path, encoding="utf-8") as fh:
        for raw in fh:
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            if line.startswith("[") and line.endswith("]"):
                section = line[1:-1]
                continue
            if section == "cucumber_scenarios":
                parts = [p.strip() for p in line.split("|")]
                if len(parts) < 4:
                    raise ValueError(f"Malformed cucumber manifest line: {line}")
                cucumber.append((parts[0], parts[1], parts[2], parts[3]))
            elif section == "junit_unit_integration_contract_tests":
                parts = [p.strip() for p in line.split("|")]
                if len(parts) < 3:
                    raise ValueError(f"Malformed junit manifest line: {line}")
                junit.append((parts[0], parts[1], parts[2]))
    return cucumber, junit


def verify_cucumber(cucumber_entries, cucumber_json_path: str):
    with open(cucumber_json_path, encoding="utf-8") as fh:
        data = json.load(fh)
    actual = {}
    failed_or_skipped = []
    for feat in data:
        uri = feat.get("uri", "")
        for el in feat.get("elements", []):
            if el.get("type", "").lower() == "background":
                continue
            line = el.get("line", 0)
            name = el.get("name", "").replace("|", "/")
            sts = [s.get("result", {}).get("status", "untested") for s in el.get("steps", [])]
            ok = bool(sts) and all(s == "passed" for s in sts)
            actual[f"{uri}:{line} | {name}"] = ok
            if not ok:
                failed_or_skipped.append((f"{uri}:{line}", name, sts))
    if failed_or_skipped:
        raise SystemExit(f"Cucumber scenarios failed/skipped: {failed_or_skipped}")
    missing = []
    for loc, name, _tags, expected in cucumber_entries:
        if expected != "PASS":
            raise SystemExit(f"Manifest entry is not PASS: {loc} | {name} -> {expected}")
        key = f"{loc} | {name}"
        if not actual.get(key):
            missing.append(key)
    if missing:
        raise SystemExit(f"Inherited Cucumber scenarios missing or not passed: {missing}")
    print(f"Verified {len(cucumber_entries)}/{len(cucumber_entries)} cumulative Cucumber scenarios passed.")


def verify_scorecard(score_json_path: str):
    with open(score_json_path, encoding="utf-8") as fh:
        score = json.load(fh)
    opf = {row["version"]: row for row in score.get("opf", [])}
    for ver, min_scenarios in [("v0.1", 19), ("v0.2", 31), ("v0.3", 39), ("v0.4", 44)]:
        row = opf.get(ver)
        if not row:
            raise SystemExit(f"Missing OPF {ver} in scorecard: {opf}")
        if row["scenarios"] < min_scenarios or row["executed"] < min_scenarios:
            raise SystemExit(f"OPF {ver} scenario count below baseline: {row}")
        if row["p0_pass_pct"] != 100.0 or not row["shippable"]:
            raise SystemExit(f"OPF {ver} not 100% P0 / shippable: {row}")
    print("Verified OPF scorecard v0.1..v0.4 shippable (100% P0).")


def verify_junit_sources(junit_entries, repo_root: str):
    checked_files = set()
    for mod, test_id, expected in junit_entries:
        if expected != "PASS":
            raise SystemExit(f"Manifest JUnit entry is not PASS: {test_id} -> {expected}")
        cls_name, method_part = test_id.split("#", 1)
        method_name = method_part.split("(", 1)[0]
        src_path = os.path.join(repo_root, mod, "src", "test", "java", *cls_name.split(".")) + ".java"
        if not os.path.isfile(src_path):
            raise SystemExit(f"Inherited JUnit test class deleted/missing: {src_path}")
        content = open(src_path, encoding="utf-8").read()
        if src_path not in checked_files:
            if re.search(r"@(?:Disabled|Ignore)\b", content):
                raise SystemExit(f"Disabled/Ignored test annotation detected in {src_path}")
            checked_files.add(src_path)
        if not re.search(rf"\b{re.escape(method_name)}\s*\(", content):
            raise SystemExit(f"Inherited JUnit test method missing: {method_name} in {src_path}")
    print(f"Verified {len(junit_entries)} inherited JUnit test cases across {len(checked_files)} files (0 disabled/deleted).")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", required=True)
    ap.add_argument("--cucumber", required=True)
    ap.add_argument("--score", required=True)
    ap.add_argument("--repo-root", default=".")
    args = ap.parse_args()

    cucumber_entries, junit_entries = parse_manifest(args.manifest)
    if not cucumber_entries or not junit_entries:
        raise SystemExit("Manifest missing cucumber or junit entries")
    verify_cucumber(cucumber_entries, args.cucumber)
    verify_scorecard(args.score)
    verify_junit_sources(junit_entries, args.repo_root)


if __name__ == "__main__":
    main()
