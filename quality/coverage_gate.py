#!/usr/bin/env python3
"""JaCoCo coverage gate for the botai packages.

Reads the XML report produced by tests/run_all.sh (agent-attached harness run),
totals LINE and BRANCH coverage over com/livingworlds.botai.* and compares with
quality/coverage-floor.json. Exit 1 when either metric drops below its floor.

Usage: coverage_gate.py <jacoco.xml> <coverage-floor.json>
"""

import json
import sys
import xml.etree.ElementTree as ET

PREFIX = "com/livingworlds/botai"


def main():
	if len(sys.argv) != 3:
		print("usage: coverage_gate.py <jacoco.xml> <coverage-floor.json>")
		return 2
	totals = {"LINE": [0, 0], "BRANCH": [0, 0]}  # missed, covered
	for pkg in ET.parse(sys.argv[1]).getroot().iter("package"):
		if not pkg.get("name", "").startswith(PREFIX):
			continue
		for counter in pkg.findall("counter"):
			if counter.get("type") in totals:
				totals[counter.get("type")][0] += int(counter.get("missed"))
				totals[counter.get("type")][1] += int(counter.get("covered"))

	with open(sys.argv[2], encoding="utf-8") as fh:
		floor = json.load(fh)

	failed = False
	for kind in ("LINE", "BRANCH"):
		missed, covered = totals[kind]
		pct = 100.0 * covered / (missed + covered) if missed + covered else 0.0
		target = floor[kind.lower()]
		status = "ok" if pct >= target else "BELOW FLOOR"
		print("coverage %-6s %5.1f%% (floor %.1f%%) - %s  [%d covered of %d total]" % (kind, pct, target, status, covered, missed + covered))
		failed = failed or pct < target
	if failed:
		print("::error::botai coverage fell below the floor - add harness coverage or lower the floor consciously (quality/coverage-floor.json)")
	return 1 if failed else 0


if __name__ == "__main__":
	sys.exit(main())
