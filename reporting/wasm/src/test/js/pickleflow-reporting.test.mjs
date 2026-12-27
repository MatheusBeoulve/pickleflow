import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import path from "node:path";
import test from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const wasmDir = process.env.PICKLEFLOW_WASM_DIR || path.join(here, "../../../build/wasm");
const expectedDir = process.env.PICKLEFLOW_EXPECTED_REPORTS
  || path.join(here, "../resources/io/github/pickleflow/reporting/wasm");
const { loadReporting } = await import(pathToFileURL(path.join(wasmDir, "pickleflow-reporting.mjs")).href);

const reporting = await loadReporting();
const run = await readFile(path.join(expectedDir, "run.ndjson"), "utf8");
const expected = (name) => readFile(path.join(expectedDir, name), "utf8");

test("offers every report", () => {
  assert.deepEqual([...reporting.kinds], ["console", "junit-xml", "results", "events", "teamcity", "cucumber-json"]);
  assert.ok(Object.isFrozen(reporting.kinds));
});

// The same expected reports the JVM's PlainReportTest holds the JVM to: every host writes the same.
for (const [kind, options, file] of [
  ["console", {}, "console.txt"],
  ["junit-xml", {}, "junit.xml"],
  ["results", { file: "file:///work/build/results.ndjson" }, "results.ndjson"],
  ["events", { file: new URL("file:///work/build/events.ndjson") }, "events.ndjson"],
  ["teamcity", {}, "teamcity.txt"],
  ["teamcity", { detail: "steps" }, "teamcity-steps.txt"],
  ["teamcity", { detail: "arounds" }, "teamcity-tree.txt"],
  ["cucumber-json", {}, "cucumber.json"]
]) {
  test(`writes the ${kind} report the JVM writes${options.detail ? ` to its ${options.detail}` : ""}`, async () => {
    assert.equal(reporting.render(kind, run, options), await expected(file));
  });
}

test("takes events as newline-delimited JSON, lines, or parsed", () => {
  const lines = run.split("\n").filter((line) => line !== "");
  const summary = reporting.render("console", run);
  assert.equal(reporting.render("console", lines), summary);
  assert.equal(reporting.render("console", lines.map((line) => JSON.parse(line))), summary);
  assert.equal(reporting.render("console", new Set(lines)), summary);
});

test("answers each event with what it wrote of it, and a summary when closed", () => {
  const events = run.split("\n").filter((line) => line !== "");
  const stream = reporting.open("events");
  assert.match(stream.on(events[0]), /^\{"event":"plan".*\}\n$/s);
  assert.equal(stream.on(JSON.parse(events[1])),
    '{"event":"nodeStarted","node":"run","at":"2026-12-24T10:00:00Z"}\n');

  const summary = reporting.open("console");
  for (const event of events) {
    assert.equal(summary.on(event), "");
  }
  assert.match(summary.close(), /^\nPickleFlow Run: PickleFlow \[FAILED\]/);
  assert.equal(summary.close(), "", "closed once");
  assert.throws(() => summary.on(events[0]), /the report was closed/);
});

test("refuses what is no report, no option or no event", () => {
  assert.throws(() => reporting.open("html"), TypeError);
  assert.throws(() => reporting.open(undefined), TypeError);
  assert.throws(() => reporting.open("teamcity", { detail: "yes" }), TypeError);
  assert.throws(() => reporting.open("results", { file: 42 }), TypeError);
  assert.throws(() => reporting.open("console", null), TypeError);
  assert.throws(() => reporting.render("console", 42), TypeError);
  assert.throws(() => reporting.open("results", { file: "not a uri" }));

  const report = reporting.open("console");
  assert.throws(() => report.on("{not json"), SyntaxError);
  assert.throws(() => report.on({ event: "nodeStarted", at: "2026-12-24T10:00:00Z" }), /node is a non-blank text/);
  assert.throws(() => report.on([1, 2]), /an event is a JSON object/);
  assert.equal(report.on({ event: "later", at: "2026-12-24T10:00:00Z" }), "", "an event of a later version");

  const cyclic = { event: "plan", format: 1, producer: "x", at: "2026-12-24T10:00:00Z" };
  cyclic.root = cyclic;
  assert.throws(() => report.on(cyclic), /nests too deeply/);
});
