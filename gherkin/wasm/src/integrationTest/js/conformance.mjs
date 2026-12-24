// The conformance kit's validation cases, checked against the WebAssembly build: each case's feature file, read with
// its vocabulary and strict tags, must give exactly the diagnostics it expects (conformance/README.md).
import { readFile } from "node:fs/promises";
import path from "node:path";

function describe(diagnostic) {
  const args = Object.keys(diagnostic.arguments ?? {}).length ? " " + JSON.stringify(diagnostic.arguments) : "";
  return `${diagnostic.severity} ${diagnostic.code} at ${diagnostic.file}:${diagnostic.line}:${diagnostic.column}${args}`;
}

function sameArgument(want, seen) {
  return JSON.stringify(want) === JSON.stringify(seen);
}

function matches(want, seen) {
  return want.file === seen.file && want.code === seen.code && want.severity === seen.severity && want.line === seen.line
    && want.column === seen.column
    && Object.entries(want.arguments ?? {}).every(([name, value]) => sameArgument(value, seen.arguments[name]));
}

/**
 * @param runtime what loadPickleFlow() returned
 * @param cases   the kit's cases folder
 * @returns {Promise<string[]>} the validation cases checked
 * @throws {Error} telling how the first case that does not conform differs
 */
export async function checkConformance(runtime, cases) {
  const names = JSON.parse(await readFile(path.join(cases, "index.json"), "utf8"));
  const checked = [];
  for (const name of names) {
    const folder = path.join(cases, name);
    const kase = JSON.parse(await readFile(path.join(folder, "case.json"), "utf8"));
    if (!kase.diagnostics) {
      continue;
    }
    const vocabulary = JSON.parse(await readFile(path.join(folder, kase.vocabulary), "utf8"));
    // A session reads its text as one with no file, so it cannot be told what applies to a file's directory
    if (!kase.noFile && [...(vocabulary.stepTypes ?? []), ...(vocabulary.parameterTypes ?? [])]
      .some(entry => entry.featureDirectories !== undefined)) {
      continue;
    }
    const reading = runtime.readVocabulary(vocabulary);
    const problems = reading.problems.map(problem => `${problem.code} at ${problem.path}`).sort();
    const expectedProblems = (kase.vocabularyProblems ?? []).map(problem => `${problem.code} at ${problem.path}`).sort();
    if (JSON.stringify(problems) !== JSON.stringify(expectedProblems)) {
      throw new Error(`${name}: expected the vocabulary's problems ${JSON.stringify(expectedProblems)} but they were `
        + JSON.stringify(problems));
    }
    const options = kase.strictTags
      ? { strictTags: true, allowFlags: kase.strictTags.allowFlags === true, strictTagsSeverity: kase.strictTags.severity }
      : {};
    const session = runtime.create(vocabulary, options);
    const found = [];
    for (const feature of kase.features) {
      const text = await readFile(path.join(folder, feature), "utf8");
      found.push(...session.diagnostics(text)
        .map(diagnostic => ({ ...diagnostic, file: feature, code: "gherkin/" + diagnostic.code })));
    }
    const expected = kase.diagnostics.map(want => ({ ...want, file: want.file ?? kase.features[0] }));
    const unmatched = [...found];
    const differences = [];
    for (const want of expected) {
      const at = unmatched.findIndex(seen => matches(want, seen));
      if (at < 0) {
        differences.push(`expected ${describe(want)}, which the host did not find`);
      } else {
        unmatched.splice(at, 1);
      }
    }
    for (const extra of unmatched) {
      differences.push(`did not expect ${describe(extra)}`);
    }
    if (differences.length) {
      throw new Error(`${name} does not conform:\n  ${differences.join("\n  ")}`);
    }
    checked.push(name);
  }
  return checked;
}
