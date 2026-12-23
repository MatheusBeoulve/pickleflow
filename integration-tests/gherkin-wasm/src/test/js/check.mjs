// The check both hosts run: a feature parsed by the WebAssembly build with the vocabulary read from
// vocabulary.json. Plain JavaScript, so Node and a browser run the very same code.

function expect(condition, what) {
  if (!condition) {
    throw new Error(what);
  }
}

function codes(diagnostics) {
  return diagnostics.map(diagnostic => diagnostic.code);
}

/**
 * @param runtime        what loadPickleFlow() returned
 * @param vocabularyData vocabulary.json, as JSON.parse returns it
 * @param featureText    checkout.feature
 * @returns {string[]} the checks that passed
 * @throws {Error} naming the first check that failed
 */
export function check(runtime, vocabularyData, featureText) {
  const passed = [];

  const reading = runtime.readVocabulary(vocabularyData);
  expect(reading.problems.length === 0, "vocabulary.json reads without problems: " + JSON.stringify(reading.problems));
  expect(reading.vocabulary.tagTypes.length === 2, "vocabulary.json declares two tag types");
  passed.push("reads vocabulary.json");

  const session = runtime.create(vocabularyData);
  const diagnostics = session.diagnostics(featureText);
  expect(diagnostics.length === 0, "the feature is clean under the vocabulary: " + JSON.stringify(diagnostics));
  passed.push("validates the feature with the vocabulary's dialect and tag types");

  const features = session.parse(featureText);
  expect(features.length === 1, "one feature");
  const feature = features[0];
  expect(feature.language === "fr" && feature.name === "Paiement", "the French feature 'Paiement'");
  expect(feature.tags[0].name === "@Owner" && feature.tags[0].attributes.team === "payments", "@Owner(team = payments)");
  const scenario = feature.scenarios[0];
  expect(scenario.name === "Payer par carte", "the scenario 'Payer par carte'");
  expect(scenario.tags[0].attributes.maxAttempts === 3, "@Réessayer, the @Retry alias, with an int maxAttempts");
  expect(scenario.steps.map(step => step.keyword).join() === "GIVEN,WHEN,THEN", "Soit, Quand, Alors read as steps");
  passed.push("parses the feature into the model");

  const invalid = session.diagnostics(featureText.replace("maxAttempts = 3", "maxAttempts = \"lots\""));
  expect(codes(invalid).includes("META_TAG_ATTRIBUTE_INVALID"), "a text maxAttempts is refused by the int attribute");
  passed.push("applies the vocabulary's attribute types");

  const standard = runtime.create(null).diagnostics(featureText);
  expect(codes(standard).includes("UNKNOWN_LANGUAGE"), "without the vocabulary, French is unknown");
  passed.push("needs the vocabulary for French");

  const full = new Array(10_000).fill("x");
  const tooMany = runtime.readVocabulary({ format: 1, unknown: new Array(101).fill(full) });
  expect(tooMany.problems.length === 1 && tooMany.problems[0].code === "TOO_LARGE"
      && tooMany.problems[0].message === "the data holds too many values",
      "a vocabulary of too many values is refused as too large: " + JSON.stringify(tooMany.problems));
  passed.push("refuses a vocabulary of too many values");

  const deep = "# extended: true\n@T(" + "a={".repeat(20_000) + "b=1" + "}".repeat(20_000) + ")\nFeature: F\n";
  expect(codes(session.diagnostics(deep)).join() === "TAG_TOO_DEEP", "a tag value nested 20,000 deep is refused");
  expect(session.format(deep).length > 0, "and formats without overflowing");
  passed.push("refuses tag values nested too deep");

  const table = "Feature: F\n  Scenario: S\n    Given x\n      | a |\n      | b |\n    And y\n";
  const plain = runtime.create(null);
  const doc = plain.document(table);
  for (const [what, edit] of [
    ["removeRow(2 ** 32)", step => step.removeRow(2 ** 32)],
    ["setCell(1.7, 0)", step => step.setCell(1.7, 0, "z")],
    ["setCell(0, NaN)", step => step.setCell(0, NaN, "z")],
    ["setText(42)", step => step.setText(42)]]) {
    expect(throwsTypeError(() => doc.editFeature(f => f.editScenario(0, s => s.editStep(0, edit)))),
        what + " is refused rather than edit another row");
  }
  expect(throwsTypeError(() => doc.editFeature(f => f.editScenario(0, s => s.removeStep(NaN)))),
      "removeStep(NaN) is refused rather than remove the first step");
  expect(doc.text() === table, "the refused edits leave the document as it was");
  const detachedEditScenarios = doc.editScenarios;
  expect(detachedEditScenarios.call(undefined, "zzzzzz", scenario => scenario).text() === table,
      "a detached editScenarios call with no matches still returns a document wrapper");
  expect(throwsTypeError(() => plain.diagnostics(42)) && throwsTypeError(() => plain.complete(table, 2 ** 32)),
      "a number for text, or an offset out of int range, is a TypeError");
  passed.push("refuses indices and texts that are none");

  expect(plain.indentOf(table, 999) === 0 && plain.indentAfter(table, 0) === 0
      && plain.outlineContext(table, -1) === null && plain.tagContext(table, table.length + 1) === null
      && plain.complete(table, -1).length === 0 && plain.hover(table, 999) === null,
      "a line or offset outside the text finds nothing there");
  passed.push("finds nothing outside the text");

  expect(session.inlayHints(featureText).length >= 0
      && session.proseRanges(featureText).length > 0
      && session.analyzeQuery("@Owner").issues.length === 0
      && session.matchingScenarios(featureText, "@Owner(team = payments)").length === 1
      && session.stepSnippet(featureText, featureText.indexOf("carte")) === null,
      "new editor/query WASM exports work in both hosts");
  passed.push("exposes editor and query helpers");

  return passed;
}

function throwsTypeError(call) {
  try {
    call();
  } catch (e) {
    return e instanceof TypeError;
  }
  return false;
}
