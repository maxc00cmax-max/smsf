#!/usr/bin/env node
// Fails the build when unit-test line coverage drops below the floor.
//
// The floor is a ratchet, not a target: raise it as coverage improves, never lower
// it to make a red build green. It was set at 10% when the gate was introduced,
// against a measured 10.4% of app lines (695 of 6694), raised to 11% against a
// measured 11.16% (741 of 6640) after the dispatch and matcher tests landed, and raised
// to 11.5% against a measured 11.60% (783 of 6752) after the first audit round, and
// to 11.9% against a measured 12.02% (843 of 7016) after the second, and to 12.2%
// against a measured 12.34% (895 of 7251) during the third.
// Override for a one-off local check with
//   MIN_LINE_COVERAGE=0.4 node scripts/check-coverage.mjs path/to/jacocoTestReport.xml
import { readFileSync } from "node:fs";

const REPORT = process.argv[2] ?? "app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml";
const FLOOR = Number(process.env.MIN_LINE_COVERAGE ?? "0.122");

let xml;
try {
  xml = readFileSync(REPORT, "utf8");
} catch {
  console.error(`error: no coverage report at ${REPORT}. Run ./gradlew testDebugUnitTest jacocoTestReport first.`);
  process.exit(1);
}

// The report-level <counter type="LINE"> is the last one in the file and covers everything.
const counters = [...xml.matchAll(/<counter type="LINE" missed="(\d+)" covered="(\d+)"\/>/g)];
if (counters.length === 0) {
  console.error("error: the Jacoco report has no LINE counter.");
  process.exit(1);
}
const [, missedRaw, coveredRaw] = counters[counters.length - 1];
const missed = Number(missedRaw);
const covered = Number(coveredRaw);
const total = missed + covered;
const ratio = total === 0 ? 0 : covered / total;

const pct = (n) => `${(n * 100).toFixed(2)}%`;
console.log(`line coverage: ${pct(ratio)} (${covered}/${total} lines), floor ${pct(FLOOR)}`);

if (total === 0) {
  console.error("error: no lines were measured. Unit tests probably did not run.");
  process.exit(1);
}
if (ratio + 1e-9 < FLOOR) {
  console.error(`error: line coverage ${pct(ratio)} is below the ${pct(FLOOR)} floor.`);
  process.exit(1);
}
