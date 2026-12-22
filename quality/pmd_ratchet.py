#!/usr/bin/env python3
"""Ratchet for the PMD findings in botai against quality/baseline.json.

Every rule's violation count may only go down. For the aggregate complexity
rules (CognitiveComplexity, CyclomaticComplexity, NPathComplexity, NcssCount)
the ratchet also tracks the summed metric value: a refactor that splits one
326-complexity method into two 50s raises the count (fine) while cutting the
sum (fine) - but any new net complexity above the baseline fails.

Usage:
  pmd_ratchet.py --csv pmd-botai.csv --baseline baseline.json [--update] [--commit sha]

Exit codes: 0 = within baseline (or baseline updated), 1 = regression, 2 = usage/input error.
"""

import argparse
import collections
import csv
import datetime
import json
import re
import sys

COMPLEXITY_RULES = {
	"CognitiveComplexity": re.compile(r"complexity of (\d+)"),
	"CyclomaticComplexity": re.compile(r"complexity of (\d+)"),
	"NPathComplexity": re.compile(r"complexity of (\d+)"),
	"NcssCount": re.compile(r"count of (\d+)"),
}


def aggregate(path):
	per_rule = {}
	with open(path, newline="", encoding="utf-8") as fh:
		for row in csv.DictReader(fh):
			rule = row["Rule"]
			entry = per_rule.setdefault(rule, {"count": 0, "sum": 0})
			entry["count"] += 1
			pattern = COMPLEXITY_RULES.get(rule)
			if pattern:
				m = pattern.search(row["Description"])
				if m:
					entry["sum"] += int(m.group(1))
	return per_rule


def main():
	ap = argparse.ArgumentParser()
	ap.add_argument("--csv", required=True)
	ap.add_argument("--baseline", required=True)
	ap.add_argument("--update", action="store_true")
	ap.add_argument("--commit", default=None)
	ap.add_argument("--pmd-version", default=None)
	args = ap.parse_args()

	current = aggregate(args.csv)
	total = sum(e["count"] for e in current.values())

	if args.update:
		baseline = {
			"generated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
			"commit": args.commit,
			"pmd_version": args.pmd_version,
			"total": total,
			"note": "Counts may only decrease. Regenerate ONLY downward: after a real cleanup, "
				"never to make a red build green (see quality/pmd-botai.xml).",
			"rules": {k: v for k, v in sorted(current.items())},
		}
		with open(args.baseline, "w", encoding="utf-8") as fh:
			json.dump(baseline, fh, indent="\t", sort_keys=False)
			fh.write("\n")
		print("baseline updated: %d findings across %d rules -> %s" % (total, len(current), args.baseline))
		return 0

	try:
		with open(args.baseline, encoding="utf-8") as fh:
			baseline = json.load(fh)
	except FileNotFoundError:
		print("::error::no baseline at %s - run scripts/quality-check.sh --update-baseline once" % args.baseline)
		return 2

	regressions = []
	improvements = []
	for rule, entry in sorted(current.items()):
		base = baseline.get("rules", {}).get(rule)
		if base is None:
			if entry["count"]:
				regressions.append("NEW rule fired: %s x%d" % (rule, entry["count"]))
			continue
		if rule in COMPLEXITY_RULES:
			# Splits raise the count while cutting the sum - the sum is the gate.
			if entry["sum"] > base.get("sum", 0):
				regressions.append("%s: summed metric %d -> %d" % (rule, base.get("sum", 0), entry["sum"]))
			elif entry["sum"] < base.get("sum", 0):
				improvements.append("%s: summed metric %d -> %d (count %d -> %d)" % (rule, base.get("sum", 0), entry["sum"], base["count"], entry["count"]))
			continue
		if entry["count"] > base["count"]:
			regressions.append("%s: %d -> %d findings" % (rule, base["count"], entry["count"]))
		elif entry["count"] < base["count"]:
			improvements.append("%s: %d -> %d" % (rule, base["count"], entry["count"]))

	for line in improvements:
		print("  improved  %s (consider re-baselining downward)" % line)
	for line in regressions:
		print("::error::REGRESSION %s" % line)
	print("pmd ratchet: %d findings (baseline %d), %d regression(s)" % (total, baseline.get("total", -1), len(regressions)))
	return 1 if regressions else 0


if __name__ == "__main__":
	sys.exit(main())
