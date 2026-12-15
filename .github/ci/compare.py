"""Compare individual Surefire outcomes against the reviewed Hospital baseline."""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def fingerprints(directory):
    outcomes = {}
    for path in sorted(directory.glob("TEST-*.xml")):
        cases = ET.parse(path).findall("testcase")
        context_causes = {}
        for case in cases:
            for node in case.findall("error"):
                message = node.get("message", "")
                context = re.search(r"ContextConfiguration@[0-9a-f]+", message)
                causes = re.findall(r"^Caused by: (.+)$", node.text or "", re.M)
                if context and causes:
                    context_causes[context[0]] = causes[-1]
        for case in cases:
            name = f"{case.attrib['classname']}.{case.attrib['name']}"
            status, cause = "pass", ""
            for status in ("failure", "error", "skipped"):
                node = case.find(status)
                if node is None:
                    continue
                cause = node.get("message", "")
                if cause.startswith(("Failed to load ApplicationContext", "ApplicationContext failure threshold")):
                    context = re.search(r"ContextConfiguration@[0-9a-f]+", cause)
                    cause = context_causes.get(context[0], "unresolved context failure") if context else cause
                if not cause and node.text:
                    cause = next((line.strip() for line in node.text.splitlines() if " at " in line or "\tat " in line), "")
                cause = " ".join(cause.split())
                cause = f"{node.get('type', '')} {cause}".strip()
                break
            else:
                status = "pass"
            if name in outcomes:
                raise SystemExit(f"Duplicate Surefire testcase: {name}")
            outcomes[name] = [status, cause]
    if not outcomes:
        raise SystemExit("No Surefire tests ran")
    return outcomes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("baseline", type=Path)
    parser.add_argument("maven_exit", type=int)
    args = parser.parse_args()
    observed = fingerprints(args.directory)
    print(dict(Counter(status for status, _ in observed.values())))
    expected = json.loads(args.baseline.read_text(encoding="utf-8"))["failures"]
    fail = False
    for name, result in observed.items():
        if result[0] in ("failure", "error"):
            matches = expected.get(name) == result
            print(f"{'KNOWN' if matches else 'NEW OR CHANGED'} {name}: {result[1]}")
            fail |= not matches
    for name in expected.keys() - observed.keys():
        print(f"MISSING {name}")
        fail = True
    for name in expected.keys() & observed.keys():
        if observed[name][0] == "skipped":
            print(f"NEW SKIP {name}")
            fail = True
        if observed[name][0] == "pass":
            print(f"FIXED {name}")
    errors = any(status in ("failure", "error") for status, _ in observed.values())
    if args.maven_exit != int(errors):
        print(f"Unexpected Maven exit {args.maven_exit}")
        fail = True
    return int(fail)


if __name__ == "__main__":
    raise SystemExit(main())
