import { load } from "./wasm-gc-module-runtime.min.js";

const rawDocs = new WeakMap();

async function resolveWasmTarget(wasmSource) {
  let target = wasmSource ?? new URL("./pickleflow-gherkin.wasm", import.meta.url);
  const isNode = typeof process !== "undefined" && Boolean(process.versions?.node);
  if (target instanceof URL) {
    if (isNode && target.protocol === "file:") {
      const { fileURLToPath } = await import("node:url");
      return fileURLToPath(target);
    }
    return target.href;
  }
  if (typeof target === "string" && isNode && target.startsWith("file://")) {
    const { fileURLToPath } = await import("node:url");
    return fileURLToPath(target);
  }
  return target;
}

/**
 * An index or offset as Java takes it: a whole number in the range of a 32-bit int. WebAssembly would otherwise wrap
 * 2 ** 32 to 0 and truncate 1.7 to 1, and so edit another row than the one named.
 */
function requireIndex(value, label) {
  if (!Number.isInteger(value) || value < -(2 ** 31) || value >= 2 ** 31) {
    const shown = typeof value === "symbol" ? "a symbol" : String(value);
    throw new TypeError(`Expected an integer for '${label}', not ${shown}`);
  }
  return value;
}

/** A text argument, which WebAssembly would otherwise refuse with an opaque "illegal cast". */
function requireText(value, label) {
  if (typeof value !== "string") {
    throw new TypeError(`Expected a string for '${label}', not ${value === null ? "null" : typeof value}`);
  }
  return value;
}

function registerHandle(handle, wasmDoc) {
  rawDocs.set(handle, wasmDoc);
  return handle;
}

function unwrapHandle(result) {
  const wasmDoc = rawDocs.get(result);
  if (!wasmDoc) {
    throw new TypeError("Edit callback must return the updated edit handle");
  }
  return wasmDoc;
}

function invokeEdit(fn, handle) {
  if (typeof fn !== "function") {
    throw new TypeError("Expected edit callback function");
  }
  return unwrapHandle(fn(handle));
}

function wrapStepEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex, stepIndex) {
  const wrap = (next) => wrapStepEdit(next, featureIndex, ruleIndex, scenarioIndex, stepIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    setKeyword(keyword) {
      return wrap(wasmDoc.setStepKeyword(featureIndex, ruleIndex, scenarioIndex, stepIndex,
          requireText(keyword, "keyword")));
    },
    setText(text) {
      return wrap(wasmDoc.setStepText(featureIndex, ruleIndex, scenarioIndex, stepIndex, requireText(text, "text")));
    },
    setCell(row, column, value) {
      return wrap(wasmDoc.setStepCell(featureIndex, ruleIndex, scenarioIndex, stepIndex,
          requireIndex(row, "row"), requireIndex(column, "column"), requireText(value, "value")));
    },
    addRow(cells) {
      return wrap(wasmDoc.addStepRow(featureIndex, ruleIndex, scenarioIndex, stepIndex, cells));
    },
    removeRow(row) {
      return wrap(wasmDoc.removeStepRow(featureIndex, ruleIndex, scenarioIndex, stepIndex, requireIndex(row, "row")));
    }
  }, wasmDoc);
}

function wrapExamplesEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex, examplesIndex) {
  const wrap = (next) => wrapExamplesEdit(next, featureIndex, ruleIndex, scenarioIndex, examplesIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    rename(name) {
      return wrap(wasmDoc.renameExamples(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
          requireText(name, "name")));
    },
    addTag(tag) {
      return wrap(wasmDoc.addExamplesTag(featureIndex, ruleIndex, scenarioIndex, examplesIndex, tag));
    },
    putTag(tag) {
      return wrap(wasmDoc.putExamplesTag(featureIndex, ruleIndex, scenarioIndex, examplesIndex, tag));
    },
    removeTag(name) {
      return wrap(wasmDoc.removeExamplesTag(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
          requireText(name, "name")));
    },
    setCell(row, column, value) {
      return wrap(wasmDoc.setExamplesCell(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
          requireIndex(row, "row"), requireIndex(column, "column"), requireText(value, "value")));
    },
    addRow(cells) {
      return wrap(wasmDoc.addExamplesRow(featureIndex, ruleIndex, scenarioIndex, examplesIndex, cells));
    },
    removeRow(row) {
      return wrap(wasmDoc.removeExamplesRow(featureIndex, ruleIndex, scenarioIndex, examplesIndex,
          requireIndex(row, "row")));
    }
  }, wasmDoc);
}

function wrapBackgroundEdit(wasmDoc, featureIndex, ruleIndex) {
  const wrap = (next) => wrapBackgroundEdit(next, featureIndex, ruleIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    rename(name) {
      return wrap(wasmDoc.renameBackground(featureIndex, ruleIndex, requireText(name, "name")));
    },
    addStep(stepOrKeyword, text = null) {
      return wrap(wasmDoc.addBackgroundStep(featureIndex, ruleIndex, stepOrKeyword, text));
    },
    editStep(stepIndex, fn) {
      requireIndex(stepIndex, "step");
      wasmDoc.checkStep(featureIndex, ruleIndex, -1, stepIndex);
      return wrap(invokeEdit(fn, wrapStepEdit(wasmDoc, featureIndex, ruleIndex, -1, stepIndex)));
    },
    removeStep(stepIndex) {
      return wrap(wasmDoc.removeBackgroundStep(featureIndex, ruleIndex, requireIndex(stepIndex, "step")));
    }
  }, wasmDoc);
}

function wrapScenarioEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex) {
  const wrap = (next) => wrapScenarioEdit(next, featureIndex, ruleIndex, scenarioIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    rename(name) {
      return wrap(wasmDoc.renameScenario(featureIndex, ruleIndex, scenarioIndex, requireText(name, "name")));
    },
    addTag(tag) {
      return wrap(wasmDoc.addScenarioTag(featureIndex, ruleIndex, scenarioIndex, tag));
    },
    putTag(tag) {
      return wrap(wasmDoc.putScenarioTag(featureIndex, ruleIndex, scenarioIndex, tag));
    },
    removeTag(name) {
      return wrap(wasmDoc.removeScenarioTag(featureIndex, ruleIndex, scenarioIndex, requireText(name, "name")));
    },
    addStep(stepOrKeyword, text = null) {
      return wrap(wasmDoc.addScenarioStep(featureIndex, ruleIndex, scenarioIndex, stepOrKeyword, text));
    },
    editStep(stepIndex, fn) {
      requireIndex(stepIndex, "step");
      wasmDoc.checkStep(featureIndex, ruleIndex, scenarioIndex, stepIndex);
      return wrap(invokeEdit(fn, wrapStepEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex, stepIndex)));
    },
    removeStep(stepIndex) {
      return wrap(wasmDoc.removeScenarioStep(featureIndex, ruleIndex, scenarioIndex, requireIndex(stepIndex, "step")));
    },
    editExamples(selector, fn) {
      const examplesIndex = wasmDoc.resolveExamples(featureIndex, ruleIndex, scenarioIndex, selector);
      return wrap(invokeEdit(fn, wrapExamplesEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex, examplesIndex)));
    },
    removeExamples(selector) {
      return wrap(wasmDoc.removeExamples(featureIndex, ruleIndex, scenarioIndex, selector));
    }
  }, wasmDoc);
}

function wrapRuleEdit(wasmDoc, featureIndex, ruleIndex) {
  const wrap = (next) => wrapRuleEdit(next, featureIndex, ruleIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    rename(name) {
      return wrap(wasmDoc.renameRule(featureIndex, ruleIndex, requireText(name, "name")));
    },
    addTag(tag) {
      return wrap(wasmDoc.addRuleTag(featureIndex, ruleIndex, tag));
    },
    putTag(tag) {
      return wrap(wasmDoc.putRuleTag(featureIndex, ruleIndex, tag));
    },
    removeTag(name) {
      return wrap(wasmDoc.removeRuleTag(featureIndex, ruleIndex, requireText(name, "name")));
    },
    editBackground(fn) {
      wasmDoc.checkBackground(featureIndex, ruleIndex);
      return wrap(invokeEdit(fn, wrapBackgroundEdit(wasmDoc, featureIndex, ruleIndex)));
    },
    editScenario(selector, fn) {
      const scenarioIndex = wasmDoc.resolveScenario(featureIndex, ruleIndex, selector);
      return wrap(invokeEdit(fn, wrapScenarioEdit(wasmDoc, featureIndex, ruleIndex, scenarioIndex)));
    },
    removeScenario(selector) {
      return wrap(wasmDoc.removeScenario(featureIndex, ruleIndex, selector));
    }
  }, wasmDoc);
}

function wrapFeatureEdit(wasmDoc, featureIndex) {
  const wrap = (next) => wrapFeatureEdit(next, featureIndex);
  return registerHandle({
    document() {
      return wrapDocument(wasmDoc);
    },
    rename(name) {
      return wrap(wasmDoc.renameFeature(featureIndex, requireText(name, "name")));
    },
    addTag(tag) {
      return wrap(wasmDoc.addFeatureTag(featureIndex, tag));
    },
    putTag(tag) {
      return wrap(wasmDoc.putFeatureTag(featureIndex, tag));
    },
    removeTag(name) {
      return wrap(wasmDoc.removeFeatureTag(featureIndex, requireText(name, "name")));
    },
    editBackground(fn) {
      wasmDoc.checkBackground(featureIndex, -1);
      return wrap(invokeEdit(fn, wrapBackgroundEdit(wasmDoc, featureIndex, -1)));
    },
    editScenario(selector, fn) {
      const scenarioIndex = wasmDoc.resolveScenario(featureIndex, -1, selector);
      return wrap(invokeEdit(fn, wrapScenarioEdit(wasmDoc, featureIndex, -1, scenarioIndex)));
    },
    removeScenario(selector) {
      return wrap(wasmDoc.removeScenario(featureIndex, -1, selector));
    },
    editRule(selector, fn) {
      const ruleIndex = wasmDoc.resolveRule(featureIndex, selector);
      return wrap(invokeEdit(fn, wrapRuleEdit(wasmDoc, featureIndex, ruleIndex)));
    },
    removeRule(selector) {
      return wrap(wasmDoc.removeRule(featureIndex, selector));
    }
  }, wasmDoc);
}

function wrapDocument(wasmDoc) {
  return registerHandle({
    text() {
      return wasmDoc.text();
    },
    edits() {
      return wasmDoc.edits();
    },
    matchingScenarios(query) {
      return wasmDoc.matchingScenarios(requireText(query, "query"));
    },
    editFeature(selectorOrFn, maybeFn) {
      const selector = typeof selectorOrFn === "function" ? 0 : selectorOrFn;
      const fn = typeof selectorOrFn === "function" ? selectorOrFn : maybeFn;
      const featureIndex = wasmDoc.resolveFeature(selector);
      return wrapDocument(invokeEdit(fn, wrapFeatureEdit(wasmDoc, featureIndex)));
    },
    removeFeature(selector) {
      return wrapDocument(wasmDoc.removeFeature(selector));
    },
    editScenarios(query, fn) {
      if (typeof fn !== "function") {
        throw new TypeError("Expected scenario edit callback function");
      }
      const matches = wasmDoc.matchingScenarios(requireText(query, "query"));
      let current = wasmDoc;
      for (const match of matches) {
        const ruleIndex = match.rule === null ? -1 : match.rule;
        current = invokeEdit(fn, wrapScenarioEdit(current, match.feature, ruleIndex, match.scenario));
      }
      return current === wasmDoc ? this : wrapDocument(current);
    }
  }, wasmDoc);
}

function wrapSession(session) {
  return {
    vocabularyProblems() {
      return session.vocabularyProblems();
    },
    vocabulary() {
      return session.vocabulary();
    },
    tagType(name) {
      return session.tagType(requireText(name, "name"));
    },
    analyze(text) {
      return session.analyze(requireText(text, "text"));
    },
    diagnostics(text) {
      return session.diagnostics(requireText(text, "text"));
    },
    highlights(text) {
      return session.highlights(requireText(text, "text"));
    },
    outline(text) {
      return session.outline(requireText(text, "text"));
    },
    docStrings(text) {
      return session.docStrings(requireText(text, "text"));
    },
    values(text) {
      return session.values(requireText(text, "text"));
    },
    parameters(text) {
      return session.parameters(requireText(text, "text"));
    },
    indentOf(text, line) {
      return session.indentOf(requireText(text, "text"), requireIndex(line, "line"));
    },
    indentAfter(text, line) {
      return session.indentAfter(requireText(text, "text"), requireIndex(line, "line"));
    },
    tagContext(text, offset) {
      return session.tagContext(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    outlineContext(text, offset) {
      return session.outlineContext(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    complete(text, offset) {
      return session.complete(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    hover(text, offset) {
      return session.hover(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    quickFixes(text) {
      return session.quickFixes(requireText(text, "text"));
    },
    format(text, options = null) {
      return session.format(requireText(text, "text"), options);
    },
    parse(text) {
      return session.parse(requireText(text, "text"));
    },
    expand(text, variables = null) {
      return session.expand(requireText(text, "text"), variables);
    },
    query(text, expression) {
      return session.query(requireText(text, "text"), requireText(expression, "expression"));
    },
    applyEdits(text, edits) {
      return session.applyEdits(requireText(text, "text"), edits);
    },
    document(text) {
      return wrapDocument(session.document(requireText(text, "text")));
    },
    inlayHints(text) {
      return session.inlayHints(requireText(text, "text"));
    },
    proseRanges(text) {
      return session.proseRanges(requireText(text, "text"));
    },
    outlineReferences(text, offset) {
      return session.outlineReferences(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    renameOutlineColumn(text, offset, newName) {
      return session.renameOutlineColumn(requireText(text, "text"), requireIndex(offset, "offset"),
        requireText(newName, "newName"));
    },
    stepSnippet(text, offset) {
      return session.stepSnippet(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    formatTableAt(text, offset) {
      return session.formatTableAt(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    nextTableCell(text, offset) {
      return session.nextTableCell(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    previousTableCell(text, offset) {
      return session.previousTableCell(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    insertTableRow(text, offset) {
      return session.insertTableRow(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    insertTableColumn(text, offset, header) {
      return session.insertTableColumn(requireText(text, "text"), requireIndex(offset, "offset"),
        requireText(header, "header"));
    },
    convertToOutline(text, offset) {
      return session.convertToOutline(requireText(text, "text"), requireIndex(offset, "offset"));
    },
    analyzeStepExpression(pattern, patternKind = "EXPRESSION", methodParameterCount = -1) {
      const kind = patternKind === null ? "EXPRESSION" : requireText(patternKind, "patternKind");
      return session.analyzeStepExpression(requireText(pattern, "pattern"), kind,
        requireIndex(methodParameterCount, "methodParameterCount"));
    },
    completeStepExpression(pattern, offset) {
      return session.completeStepExpression(requireText(pattern, "pattern"), requireIndex(offset, "offset"));
    },
    analyzeQuery(query) {
      return session.analyzeQuery(requireText(query, "query"));
    },
    completeQuery(query, offset) {
      return session.completeQuery(requireText(query, "query"), requireIndex(offset, "offset"));
    },
    matchingScenarios(text, query) {
      return session.matchingScenarios(requireText(text, "text"), requireText(query, "query"));
    },
    renameTag(text, oldTagName, newTagName) {
      return session.renameTag(requireText(text, "text"), requireText(oldTagName, "oldTagName"),
        requireText(newTagName, "newTagName"));
    },
    renameTagAttribute(text, tagName, oldAttribute, newAttribute) {
      return session.renameTagAttribute(requireText(text, "text"), requireText(tagName, "tagName"),
        requireText(oldAttribute, "oldAttribute"), requireText(newAttribute, "newAttribute"));
    }
  };
}

/**
 * Loads the PickleFlow WebAssembly GC runtime and returns the runtime entry points.
 *
 * @param {string | URL | ArrayBuffer | ArrayBufferView} [wasmSource] Optional path, URL, or binary buffer for pickleflow-gherkin.wasm.
 */
export async function loadPickleFlow(wasmSource) {
  const target = await resolveWasmTarget(wasmSource);
  const teavm = await load(target);
  const exports = teavm.exports;
  return {
    standardVocabulary() {
      return exports.standardVocabulary();
    },
    readVocabulary(vocabularyData) {
      return exports.readVocabulary(vocabularyData);
    },
    create(vocabularyData = null, options = {}) {
      const strictTags = Boolean(options?.strictTags);
      const allowFlags = Boolean(options?.allowFlags);
      const strictTagsSeverity = options?.strictTagsSeverity ?? "ERROR";
      return wrapSession(exports.create(vocabularyData ?? null, strictTags, allowFlags, strictTagsSeverity));
    }
  };
}
