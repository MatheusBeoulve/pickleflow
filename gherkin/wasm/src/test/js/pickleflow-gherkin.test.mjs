import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import path from "node:path";
import test from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";

const wasmDir = process.env.PICKLEFLOW_WASM_DIR
  || fileURLToPath(new URL("../../../build/wasm", import.meta.url));
const moduleUrl = pathToFileURL(path.join(wasmDir, "pickleflow-gherkin.mjs")).href;
const { loadPickleFlow } = await import(moduleUrl);

const runtime = await loadPickleFlow();

function makeVocabulary() {
  const std = runtime.standardVocabulary();
  return {
    format: 1,
    dialects: [
      ...std.dialects,
      {
        code: "fr",
        name: "French",
        nativeName: "français",
        aliases: [],
        keywords: {
          feature: ["Fonctionnalité"],
          rule: ["Règle"],
          background: ["Contexte"],
          scenario: ["Scénario"],
          scenarioOutline: ["Plan du scénario"],
          examples: ["Exemples"],
          given: ["Soit"],
          when: ["Quand"],
          then: ["Alors"],
          and: ["Et"],
          but: ["Mais"]
        }
      }
    ],
    tagTypes: [
      {
        name: "Retry",
        aliases: ["Retentar"],
        description: "Retries a scenario",
        targets: ["SCENARIO"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          {
            name: "maxAttempts",
            type: { kind: "INT", array: false, name: "int", constants: [] },
            default: 2,
            aliases: []
          }
        ]
      },
      {
        name: "Severity",
        aliases: [],
        description: "Priority level",
        targets: ["FEATURE", "SCENARIO"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          {
            name: "level",
            type: {
              kind: "ENUM",
              array: false,
              name: "SeverityLevel",
              constants: ["LOW", "MEDIUM", "HIGH", "CRITICAL"]
            },
            default: null,
            aliases: []
          }
        ]
      },
      {
        name: "Legacy",
        aliases: [],
        description: "Legacy feature marker",
        targets: ["FEATURE", "SCENARIO"],
        repeatable: false,
        deprecatedReason: "Use @Modern instead",
        attributes: []
      }
    ],
    docStringTypes: ["json"]
  };
}

test("loads from raw Uint8Array bytes as well as default location", async () => {
  const bytes = await readFile(path.join(wasmDir, "pickleflow-gherkin.wasm"));
  const fromBytes = await loadPickleFlow(new Uint8Array(bytes));
  const session = fromBytes.create();
  assert.equal(session.format("Feature:  Quick\nScenario: S\nGiven x\n"),
    "Feature: Quick\n\n  Scenario: S\n    Given x\n");
});

test("reads, normalizes, and rejects invalid/deeply nested/circular vocabularies", () => {
  const valid = makeVocabulary();
  const read = runtime.readVocabulary(valid);
  assert.deepEqual(read.problems, []);
  assert.equal(read.vocabulary.format, 1);

  const wrongFormat = runtime.readVocabulary({ format: 99 });
  assert.equal(wrongFormat.problems[0].code, "UNSUPPORTED_FORMAT");

  const badType = runtime.readVocabulary({
    format: 1,
    tagTypes: [{ name: 42 }]
  });
  assert.equal(badType.problems[0].code, "WRONG_TYPE");

  const circular = { format: 1, extra: {} };
  circular.extra.self = circular;
  const tooDeep = runtime.readVocabulary(circular);
  assert.ok(tooDeep.problems.some(p => p.code === "TOO_LARGE"));
});

test("create validates strictTagsSeverity type and d.ts includes source/where/required/converters", async () => {
  assert.throws(() => runtime.create(undefined, { strictTagsSeverity: 123 }), TypeError);
  const dts = await readFile(new URL("../../main/js/pickleflow-gherkin.d.ts", import.meta.url), "utf8");
  assert.match(dts, /\bconverters\b/);
  assert.match(dts, /\brequired\b/);
  assert.match(dts, /\bwhere\b/);
  assert.match(dts, /\bsource\b/);
});

test("supports multiple independent sessions concurrently on separate files", () => {
  const englishSession = runtime.create(null);
  const frenchSession = runtime.create(makeVocabulary());

  const frSource = "# language: fr\nFonctionnalité: Commandes\n  Scénario: Payer\n    Soit un article\n";
  const enSource = "Feature: Orders\n  Scenario: Pay\n    Given an item\n";

  assert.equal(frenchSession.diagnostics(frSource).length, 0);
  const unknownLanguage = englishSession.diagnostics(frSource).find(d => d.code === "UNKNOWN_LANGUAGE");
  assert.ok(unknownLanguage);
  // a list argument is an array, never a packed text
  assert.ok(Array.isArray(unknownLanguage.arguments.known));
  assert.ok(unknownLanguage.arguments.known.includes("en"));
  assert.equal(englishSession.parse(enSource)[0].name, "Orders");
  assert.equal(frenchSession.parse(frSource)[0].language, "fr");
});

test("analyze performs single-pass diagnostics, meta-tag checks, highlights, outline, docStrings, parameters", () => {
  const session = runtime.create(makeVocabulary());
  const source = [
    "# extended: true",
    "@Legacy",
    "Feature: Checkout",
    "",
    "  @Retry(maxAttempts = \"bad\")",
    "  @Severity(level = HIGH, extra = 1)",
    "  Scenario Outline: Pay <method> # comment",
    "    Given a cart with <unknown>",
    "      ```json",
    "      {\"mode\": \"local\"}",
    "      ```",
    "",
    "    Examples: Cards",
    "      | method |",
    "      | card   |"
  ].join("\n") + "\n";

  const analysis = session.analyze(source);
  const codes = analysis.diagnostics.map(d => d.code);

  assert.ok(codes.includes("META_TAG_DEPRECATED"));
  assert.ok(codes.includes("META_TAG_ATTRIBUTE_INVALID"));
  assert.ok(codes.includes("META_TAG_UNKNOWN_ATTRIBUTE"));
  assert.ok(codes.includes("OUTLINE_UNKNOWN_PARAMETER"));

  const attrDiag = analysis.diagnostics.find(d => d.code === "META_TAG_ATTRIBUTE_INVALID");
  assert.equal(attrDiag.group, "META_TAG");
  assert.equal(attrDiag.severity, "ERROR");
  assert.equal(attrDiag.line, 5);
  assert.ok(attrDiag.column > 0);
  assert.ok(attrDiag.endLine >= attrDiag.line);

  // Strict tags mode flags unknown marker tags and supports configurable WARNING severity
  const strictSession = runtime.create(makeVocabulary(), { strictTags: true, allowFlags: false });
  const strictDiags = strictSession.diagnostics("Feature: F\n  @unknownFlag\n  Scenario: S\n    Given x\n");
  assert.ok(strictDiags.some(d => d.code === "META_TAG_UNKNOWN" && d.severity === "ERROR"));

  const warnSession = runtime.create(makeVocabulary(), {
    strictTags: true,
    allowFlags: false,
    strictTagsSeverity: "WARNING"
  });
  const warnDiags = warnSession.diagnostics(
    "# extended: true\n@unknownFlag\nFeature: F\n  @Retry(maxAttempts = 2, extra = 1)\n  Scenario: S\n    Given x\n"
  );
  const warnCodes = warnDiags.filter(d => d.group === "META_TAG");
  assert.equal(warnCodes.length, 2);
  assert.ok(warnCodes.every(d => d.severity === "WARNING"));

  // Implicit { ... } objects and []-only arrays
  const objSession = runtime.create({
    format: 1,
    tagTypes: [
      {
        name: "Owners",
        aliases: [],
        description: "Owners",
        targets: ["FEATURE"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          {
            name: "value",
            type: {
              kind: "TAG",
              array: true,
              name: "Owner",
              constants: [],
              tag: {
                name: "Owner",
                aliases: [],
                description: "Owner",
                targets: ["FEATURE"],
                repeatable: false,
                deprecatedReason: "",
                attributes: [
                  { name: "access", type: { kind: "ENUM", array: false, name: "Access", constants: ["FULL", "LIMITED"] }, default: "LIMITED", aliases: [] },
                  { name: "name", type: { kind: "STRING", array: false, name: "String", constants: [] }, default: null, aliases: [] }
                ]
              }
            },
            default: null,
            aliases: []
          }
        ]
      }
    ]
  }, { strictTags: true, allowFlags: false });
  assert.deepEqual(
    objSession.diagnostics("# extended: true\n@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = \"LIMITED\" }])\nFeature: Access\n"),
    []
  );
  assert.ok(
    objSession.diagnostics("# extended: true\n@Owners({ { name = 'A' }, { name = 'B' } })\nFeature: Bad\n")
      .some(d => d.code === "UNEXPECTED_TOKEN")
  );
  assert.ok(
    objSession.diagnostics("# extended: true\n@Owners([@Owner(name = 'A')])\nFeature: BadNested\n")
      .some(d => d.code === "UNEXPECTED_TOKEN")
  );

  // Highlights are ordered and non-overlapping
  assert.ok(analysis.highlights.length > 0);
  for (let i = 1; i < analysis.highlights.length; i++) {
    assert.ok(analysis.highlights[i].offset >= analysis.highlights[i - 1].end);
  }
  assert.ok(analysis.highlights.some(h => h.kind === "OUTLINE_PARAMETER"));

  // Outline, DocStrings, OutlineParameters
  assert.equal(analysis.outline.symbols[0].name, "Checkout");
  assert.ok(analysis.outline.folds.length >= 2);
  assert.ok(analysis.outline.runTargets.length >= 2);
  assert.equal(analysis.docStrings.length, 1);
  assert.equal(analysis.docStrings[0].contentType, "json");
  assert.equal(analysis.parameters.length, 2);

  // Folds keep header keywords in sight, separate multi-line tag blocks, and exclude trailing newlines
  const taggedFeature = [
    "# extended: true",
    "@Owner(team = 'payments')",
    "Feature: Checkout",
    "",
    "  @smoke @Retry(maxAttempts = 3)",
    "  @Lock",
    "  Scenario Outline: Pay with <method>",
    "    Given <method>",
    "      | sku |",
    "      | A   |",
    "    Examples:",
    "      | method |",
    "      | card   |",
    ""
  ].join("\n");
  assert.deepEqual(
    session.outline(taggedFeature).folds.map(f => [f.kind, f.startLine, f.endLine]),
    [
      ["FEATURE", 3, 13],
      ["TAGS", 5, 6],
      ["SCENARIO", 7, 13],
      ["DATA_TABLE", 9, 10],
      ["EXAMPLES", 11, 13],
      ["DATA_TABLE", 12, 13]
    ]
  );
  assert.deepEqual(session.outline("# extended: true\n@Owner(\"unclosed\n").folds, []);
  assert.deepEqual(
    session.outline("# extended: true\n@Owner(\"line1\nline2\n").folds.map(f => [f.kind, f.startLine, f.endLine]),
    [["TAGS", 2, 3]]
  );
});

test("exposes indent, tagContext, outlineContext, tagType, and broken formatting helpers", () => {
  const session = runtime.create(makeVocabulary());

  const retryType = session.tagType("Retentar");
  assert.equal(retryType.name, "Retry");
  assert.equal(session.tagType("@Missing"), null);

  const partialName = "Feature: F\n  @Ret\n";
  const nameCtx = session.tagContext(partialName, partialName.indexOf("@Ret") + 4);
  assert.equal(nameCtx.place, "NAME");
  assert.equal(nameCtx.prefix, "Ret");

  const partialAttr = "# extended: true\nFeature: F\n  @Retry(max\n  Scenario: S\n    Given x\n";
  const attrCtx = session.tagContext(partialAttr, partialAttr.indexOf("max") + 3);
  assert.equal(attrCtx.name, "Retry");
  assert.equal(attrCtx.place, "ATTRIBUTE_NAME");
  assert.equal(attrCtx.prefix, "max");

  const partialVal = "# extended: true\nFeature: F\n  @Severity(level = HI\n  Scenario: S\n    Given x\n";
  const valCtx = session.tagContext(partialVal, partialVal.indexOf("HI") + 2);
  assert.equal(valCtx.place, "VALUE");
  assert.equal(valCtx.attribute, "level");
  assert.equal(valCtx.prefix, "HI");

  const outlineSrc = [
    "Feature: F",
    "  Scenario Outline: S",
    "    Given <k>",
    "    Examples:",
    "      | k |",
    "      | 1 |"
  ].join("\n") + "\n";
  assert.equal(session.indentOf(outlineSrc, 3), 2);
  assert.equal(session.indentAfter(outlineSrc, 2), 2);
  const outlineCtx = session.outlineContext(outlineSrc, outlineSrc.indexOf("<k>") + 1);
  assert.equal(outlineCtx.parameters[0].name, "k");
  assert.equal(outlineCtx.columns[0].name, "k");

  const broken = "Feature: Broken\n  @Owner(\n  Scenario: S\n    | a\n";
  const formattedBroken = session.format(broken);
  assert.ok(formattedBroken.includes("Feature: Broken"));
  assert.ok(formattedBroken.includes("@Owner("));

  const messyCrlf = "Feature:   Styled\r\nScenario: S\r\nGiven a\r\n";
  assert.equal(
    session.format(messyCrlf, { indent: "    ", preserveLineSeparator: true }),
    "Feature: Styled\r\n\r\n    Scenario: S\r\n        Given a\r\n"
  );
  assert.equal(session.format(messyCrlf), "Feature: Styled\r\n\r\n  Scenario: S\r\n    Given a\r\n",
    "the text's line separator is kept by default");
  assert.equal(session.format(messyCrlf, { indent: "  " }), "Feature: Styled\r\n\r\n  Scenario: S\r\n    Given a\r\n",
    "options that do not name a line separator keep the text's");
  assert.equal(session.format(messyCrlf, { preserveLineSeparator: false }), "Feature: Styled\n\n  Scenario: S\n    Given a\n");
});

test("parses model, expands outlines, and filters scenarios by query", () => {
  const session = runtime.create(makeVocabulary());
  const source = [
    "# extended: true",
    "Feature: Billing",
    "  Background:",
    "    Given account ready",
    "",
    "  @smoke",
    "  Scenario Outline: Pay <kind> in prod",
    "    When paying <kind>",
    "",
    "    Examples:",
    "      | kind |",
    "      | card |",
    "",
    "  @smoke @wip",
    "  Scenario: Skip me",
    "    Given pending"
  ].join("\n") + "\n";

  const features = session.parse(source);
  assert.equal(features.length, 1);
  assert.equal(features[0].id, "billing");
  assert.equal(features[0].background.steps.length, 1);

  const expanded = session.expand(source);
  assert.equal(expanded[0].scenarios.length, 2);
  assert.equal(expanded[0].scenarios[0].name, "Pay card in prod");
  assert.equal(expanded[0].scenarios[0].exampleRow.values.kind, "card");

  const matched = session.query(source, "@smoke and not @wip");
  assert.equal(matched.length, 1);
  assert.equal(matched[0].name, "Pay <kind> in prod");

  const protoSource = [
    "Feature: Pollution",
    "  Scenario Outline: Row <__proto__>",
    "    Given <__proto__>",
    "",
    "    Examples:",
    "      | __proto__ |",
    "      | card      |"
  ].join("\n") + "\n";
  const values = session.expand(protoSource)[0].scenarios[0].exampleRow.values;
  assert.ok(Object.hasOwn(values, "__proto__"), "a column named __proto__ is a property of the row");
  assert.equal(values["__proto__"], "card");
  assert.equal(Object.getPrototypeOf(values), Object.prototype);
  assert.deepEqual(Object.keys(values), ["__proto__"]);

  assert.throws(() => session.parse("Scenario: No feature keyword\n  Given bad\n"));
  assert.throws(() => session.query(source, "(@unclosed"));

  const nestedSource = [
    "# extended: true",
    "Feature: Access",
    "  @Owners([{ name = 'Roberto', access = FULL }, { name = Julia, access = LIMITED }])",
    "  @Audit(by = { id = U100, meta = { region = EU, role = 'admin' } })",
    "  @Retry(maxAttempts = 2, critical = true)",
    "  Scenario: Guarded",
    "    Given an owner"
  ].join("\n") + "\n";

  assert.equal(session.query(nestedSource, "@Owners({ name = Julia AND (access = FULL OR access = LIMITED) })").length, 1);
  assert.equal(session.query(nestedSource, "@Owners({ name = Julia AND access = FULL })").length, 0);
  assert.equal(session.query(nestedSource, "@Owners({ NOT access = FULL })").length, 1);
  assert.equal(session.query(nestedSource, "NOT @Owners({ access = FULL })").length, 0);
  assert.equal(session.query(nestedSource, "@Audit(by.meta.role = admin) AND @Audit(by = { id = U100 AND meta = { region = EU OR tier <= 2 } })").length, 1);
  assert.equal(session.query(nestedSource, "@Retry(maxAttempts >= 4 OR critical = true)").length, 1);
  assert.throws(() => session.query(nestedSource, "@Owners({ a = 1, b = 2 OR c = 3 })"));
});

test("applies raw TextEdits and fluent GherkinDocument edits returning minimal TextEdits", () => {
  const session = runtime.create(makeVocabulary());

  const editedRaw = session.applyEdits("Feature: Hello\n", [
    { offset: 9, end: 14, replacement: "World" }
  ]);
  assert.equal(editedRaw, "Feature: World\n");

  const messyCrlf = [
    "Ability: Old   Name",
    "",
    "    Example: Untouched messy",
    "        Given items",
    "            |a|  bb|",
    "",
    "    @wip @fast @Retentar",
    "    Scenario Outline: Flow <n>",
    "        # note inside scenario",
    "        Given initial",
    "            | key | val |",
    "            | a   | 1   |",
    "        When running",
    "",
    "        Examples: Cases",
    "            | n | mode |",
    "            | 1 | a    |",
    "            | 2 | b    |"
  ].join("\r\n") + "\r\n";

  const doc = session.document(messyCrlf)
    .editFeature(0, f => f
      .rename("New Name")
      .editScenario("Flow <n>", s => s
        .putTag("@Retry(maxAttempts = 4)")
        .putTag("@smoke")
        .removeTag("WIP")
        .editStep(0, st => st
          .setKeyword("*")
          .setText("updated initial")
          .setCell(1, 1, "updated"))
        .addStep("Then", "done")
        .removeStep(1)
        .editExamples("Cases", ex => ex
          .addRow(["3", "c"])
          .removeRow(0))))
    .editScenarios("@fast and not @wip", s => s.addTag("@Jira(\"PAY-402\")"));

  const edited = doc.text();
  const edits = doc.edits();

  assert.equal(session.applyEdits(messyCrlf, edits), edited);
  for (let i = 1; i < edits.length; i++) {
    assert.ok(edits[i].offset >= edits[i - 1].end);
  }
  assert.ok(edited.startsWith("# extended: true\r\nAbility: New Name\r\n"));
  assert.ok(edited.includes("    Example: Untouched messy\r\n        Given items\r\n            |a|  bb|\r\n"));
  assert.ok(edited.includes("@Retry(maxAttempts = 4)"));
  assert.ok(!edited.includes("@Retentar"));
  assert.ok(edited.includes("@smoke"));
  assert.ok(edited.includes("@Jira(\"PAY-402\")"));
  assert.ok(!edited.includes("@wip"));
  assert.ok(edited.includes("        * updated initial\r\n"));
  assert.ok(edited.includes("| a   | updated |"));
  assert.ok(!edited.includes("When running"));
  assert.ok(edited.includes("Then done"));
  assert.ok(!edited.includes("| 1 | a"));
  assert.ok(edited.includes("| 3 | c    |"));

  const ruledSource = [
    "# extended: true",
    "Feature: Rules and Aliases",
    "",
    "  Background: Setup",
    "    Given db ready",
    "",
    "  Rule: Payments",
    "    Background: Rule setup",
    "      Given gateway ready",
    "",
    "    @Retentar(2)",
    "    Scenario: Card",
    "      When paying"
  ].join("\n") + "\n";

  const ruledDoc = session.document(ruledSource)
    .editFeature(f => f
      .editBackground(bg => bg.rename("Init").addStep({ keyword: "And", text: "seeded" }))
      .editRule("Payments", r => r
        .addTag("@payments")
        .editScenario("Card", s => s.putTag("@Retry(maxAttempts = 5)"))));

  assert.equal(session.applyEdits(ruledSource, ruledDoc.edits()), ruledDoc.text());
  assert.ok(ruledDoc.text().includes("Background: Init\n    Given db ready\n    And seeded\n"));
  assert.ok(ruledDoc.text().includes("  @payments\n  Rule: Payments\n"));
  assert.ok(ruledDoc.text().includes("    @Retry(maxAttempts = 5)\n    Scenario: Card\n"));
  assert.ok(!ruledDoc.text().includes("@Retentar"));

  assert.throws(() => session.document(messyCrlf).editFeature(0, f => f.editRule(0, r => r)));
  assert.throws(() => session.document(messyCrlf).editScenarios("(@unclosed", s => s));
});

test("computes shared completions and hovers across tags, outlines, directives, and dialects", () => {
  const session = runtime.create(makeVocabulary());

  const tagDraft = "# extended: true\nFeature: F\n  @Reten|\n  Scenario: S\n";
  const tagItems = session.complete(tagDraft.replace("|", ""), tagDraft.indexOf("|"));
  assert.equal(tagItems[0].kind, "TAG");
  assert.equal(tagItems[0].label, "@Retentar");
  assert.equal(tagItems[0].insertText, "@Retentar");

  const canonicalDraft = "# extended: true\nFeature: F\n  @Ret|\n  Scenario: S\n";
  const canonicalItems = session.complete(canonicalDraft.replace("|", ""), canonicalDraft.indexOf("|"));
  assert.equal(canonicalItems[0].label, "@Retry");

  const attrDraft = "# extended: true\nFeature: F\n  @Severity(|)\n  Scenario: S\n";
  const attrItems = session.complete(attrDraft.replace("|", ""), attrDraft.indexOf("|"));
  const level = attrItems.find(i => i.kind === "ATTRIBUTE" && i.label === "level");
  assert.equal(level.insertText, "level = LOW");
  assert.equal(level.tail, ": SeverityLevel");
  assert.deepEqual(level.tabStops, [
    { offset: 8, end: 11, name: "level", choices: ["LOW", "MEDIUM", "HIGH", "CRITICAL"] }
  ]);

  const enumDraft = "# extended: true\nFeature: F\n  @Severity(level = HI|)\n  Scenario: S\n";
  const enumItems = session.complete(enumDraft.replace("|", ""), enumDraft.indexOf("|"));
  assert.deepEqual(enumItems.map(i => i.label), ["HIGH"]);

  const outlineDraft = [
    "# extended: true",
    "Feature: Checkout",
    "  Scenario Outline: Pay <me|>",
    "    Given ok",
    "",
    "    Examples:",
    "      | method |",
    "      | card   |",
    "      | cash   |"
  ].join("\n") + "\n";
  const outlineItems = session.complete(outlineDraft.replace("|", ""), outlineDraft.indexOf("|"));
  assert.equal(outlineItems[0].kind, "PARAMETER");
  assert.equal(outlineItems[0].label, "<method>");
  assert.match(outlineItems[0].documentation, /card, cash/);

  const richDoc = [
    "# extended: true",
    "@Legacy",
    "Feature: Checkout",
    "",
    "  @Retry(maxAttempts = 3)",
    "  Scenario Outline: Pay <method>",
    "    Given endpoint \"local\"",
    "      ```js",
    "      ```",
    "",
    "    Examples:",
    "      | method |",
    "      | card   |",
    "      | cash   |"
  ].join("\n") + "\n";

  const docTypeItems = session.complete(richDoc, richDoc.indexOf("```js") + 5);
  assert.deepEqual(docTypeItems.map(i => i.label), ["json"]);

  const dirDraft = "# la";
  const dirItems = session.complete(dirDraft, dirDraft.length);
  assert.ok(dirItems.some(i => i.kind === "DIRECTIVE" && i.insertText === "# language: fr"));

  const frKwDraft = "# language: fr\nFonc";
  const frKwItems = session.complete(frKwDraft, frKwDraft.length);
  assert.equal(frKwItems[0].kind, "KEYWORD");
  assert.equal(frKwItems[0].insertText, "Fonctionnalité: ");

  const deprecatedHover = session.hover(richDoc, richDoc.indexOf("@Legacy") + 2);
  assert.equal(deprecatedHover.kind, "TAG");
  assert.equal(deprecatedHover.deprecated, true);
  assert.equal(deprecatedHover.deprecatedReason, "Use @Modern instead");

  const attrHover = session.hover(richDoc, richDoc.indexOf("maxAttempts") + 2);
  assert.equal(attrHover.kind, "ATTRIBUTE");
  assert.equal(attrHover.title, "@Retry.maxAttempts");

  const paramHover = session.hover(richDoc, richDoc.indexOf("<method>") + 2);
  assert.equal(paramHover.kind, "PARAMETER");
  assert.equal(paramHover.description, "Values from Examples: card, cash");

  assert.equal(session.hover(richDoc, richDoc.indexOf("Checkout")), null);
});

test("computes portable quick fixes and applies their TextEdits cleanly", () => {
  const std = makeVocabulary();
  std.tagTypes.push({
    name: "Owner",
    aliases: [],
    description: "Owning team",
    targets: ["FEATURE"],
    repeatable: false,
    deprecatedReason: "",
    attributes: [
      {
        name: "team",
        type: { kind: "STRING", array: false, name: "String", constants: [] },
        default: null,
        aliases: []
      }
    ]
  });
  const session = runtime.create(std, { strictTags: true, allowFlags: false });

  // 1. ADD_EXTENDED_HEADER + RENAME_TAG + REMOVE_TAG + ADD_OUTLINE_COLUMN + SEPARATE_TAGS
  const dirty = [
    "@Ownr(team = \"core\")",
    "Feature: Billing",
    "  @Retry(2)@Retry(3)",
    "  Scenario Outline: Pay <method>",
    "    Given <method> in <currency>",
    "",
    "    Examples:",
    "      | method |",
    "      | card   |"
  ].join("\n") + "\n";

  const fixes = session.quickFixes(dirty);
  const headerFix = fixes.find(f => f.kind === "ADD_EXTENDED_HEADER");
  assert.equal(headerFix.preferred, true);
  assert.equal(headerFix.title, "Add '# extended: true' header");
  assert.equal(headerFix.diagnostic.code, "EXTENDED_SYNTAX_WITHOUT_HEADER");
  const withHeader = session.applyEdits(dirty, headerFix.edits);
  assert.ok(withHeader.startsWith("# extended: true\n"));

  const sepFix = session.quickFixes(withHeader).find(f => f.kind === "SEPARATE_TAGS");
  assert.equal(sepFix.preferred, true);
  const separated = session.applyEdits(withHeader, sepFix.edits);
  assert.ok(separated.includes("@Retry(2) @Retry(3)"));

  const repeatedFix = session.quickFixes(separated).find(f =>
    f.kind === "REMOVE_TAG" && f.diagnostic.code === "META_TAG_REPEATED");
  assert.equal(repeatedFix.preferred, false);
  assert.deepEqual(repeatedFix.arguments, { tag: "Retry" });
  const deduped = session.applyEdits(separated, repeatedFix.edits);

  const renameTagFix = session.quickFixes(deduped).find(f => f.kind === "RENAME_TAG");
  assert.equal(renameTagFix.preferred, true);
  assert.deepEqual(renameTagFix.arguments, { from: "Ownr", to: "Owner" });
  assert.equal(renameTagFix.title, "Rename @Ownr to @Owner");
  const renamedTag = session.applyEdits(deduped, renameTagFix.edits);
  assert.ok(renamedTag.includes("@Owner(team = \"core\")"));

  const colFix = session.quickFixes(renamedTag).find(f => f.kind === "ADD_OUTLINE_COLUMN");
  assert.equal(colFix.preferred, true);
  assert.deepEqual(colFix.arguments, { column: "currency" });
  assert.equal(colFix.title, "Add column 'currency' to Examples");
  const clean = session.applyEdits(renamedTag, colFix.edits);
  assert.ok(clean.includes("| method | currency |"));
  assert.deepEqual(session.diagnostics(clean), []);

  // 2. ADD_MISSING_ATTRIBUTE, RENAME_ATTRIBUTE, REMOVE_ATTRIBUTE
  const missingAttrDoc = "# extended: true\n@Owner\nFeature: F\n  Scenario: S\n    Given x\n";
  const missingAttrFix = session.quickFixes(missingAttrDoc).find(f => f.kind === "ADD_MISSING_ATTRIBUTE");
  assert.equal(missingAttrFix.preferred, true);
  assert.deepEqual(missingAttrFix.arguments, { tag: "Owner", attribute: "team" });
  assert.deepEqual(session.diagnostics(session.applyEdits(missingAttrDoc, missingAttrFix.edits)), []);

  const unknownAttrDoc = "# extended: true\n@Owner(tem = \"core\", extra = 1)\nFeature: F\n  Scenario: S\n    Given x\n";
  const attrFixes = session.quickFixes(unknownAttrDoc);
  const renameAttrFix = attrFixes.find(f => f.kind === "RENAME_ATTRIBUTE" && f.arguments.from === "tem");
  assert.equal(renameAttrFix.preferred, true);
  assert.deepEqual(renameAttrFix.arguments, { tag: "Owner", from: "tem", to: "team" });
  const removeAttrFix = attrFixes.find(f => f.kind === "REMOVE_ATTRIBUTE" && f.arguments.attribute === "extra");
  assert.equal(removeAttrFix.preferred, false);
  const afterRemove = session.applyEdits(unknownAttrDoc, removeAttrFix.edits);
  assert.ok(afterRemove.includes("@Owner(tem = \"core\")"));
  const finalAttrFix = session.quickFixes(afterRemove).find(f => f.kind === "RENAME_ATTRIBUTE");
  assert.deepEqual(session.diagnostics(session.applyEdits(afterRemove, finalAttrFix.edits)), []);
});

test("supports stepTypes and parameterTypes as plain data for diagnostics, highlights, completions, and hovers", () => {
  const vocab = makeVocabulary();
  // the whole set step patterns may use, written its own way: no {int} unless listed
  vocab.parameterTypes = [
    {
      placeholder: "$int",
      regexps: ["-?\\d+"],
      type: "int"
    },
    {
      placeholder: "$color",
      regexps: ["red", "green|blue"],
      type: "Color",
      description: "Supported color"
    }
  ];
  vocab.stepTypes = [
    {
      id: "steps#cukes",
      kind: "GIVEN",
      pattern: "I have $int $color items",
      patternKind: "EXPRESSION",
      parameters: [
        { name: "count", type: "int" },
        { name: "color", type: "Color" }
      ],
      argument: "NONE",
      description: "Seeds items",
      deprecatedReason: ""
    },
    {
      id: "steps#pay",
      kind: "WHEN",
      pattern: "^I pay (\\d+)$",
      patternKind: "REGEX",
      parameters: [{ name: "amount", type: "int" }],
      argument: "DATA_TABLE",
      description: "Executes payment",
      deprecatedReason: ""
    },
    {
      id: "steps#old",
      kind: "THEN",
      pattern: "legacy confirmation",
      patternKind: "EXPRESSION",
      parameters: [],
      argument: "NONE",
      description: "Deprecated check",
      deprecatedReason: "Use 'order confirmed'"
    },
    {
      id: "steps#dup1",
      kind: "THEN",
      pattern: "ambiguous outcome",
      patternKind: "EXPRESSION",
      parameters: [],
      argument: "NONE",
      description: "",
      deprecatedReason: ""
    },
    {
      id: "steps#dup2",
      kind: "ANY",
      pattern: "ambiguous outcome",
      patternKind: "EXPRESSION",
      parameters: [],
      argument: "NONE",
      description: "",
      deprecatedReason: ""
    }
  ];

  const read = runtime.readVocabulary(vocab);
  assert.deepEqual(read.problems, []);
  assert.equal(read.vocabulary.stepTypes.length, 5);
  assert.deepEqual(read.vocabulary.parameterTypes.map(p => p.placeholder), ["$int", "$color"]);

  const typo = structuredClone(vocab);
  typo.stepTypes[0].pattern = "I have $int $colour items";
  const typoRead = runtime.readVocabulary(typo);
  assert.deepEqual(typoRead.problems.map(p => [p.path, p.message]), [
    ["stepTypes[0].pattern", "Unknown parameter type '$colour' in step expression 'I have $int $colour items'"]
  ]);
  assert.equal(typoRead.vocabulary.stepTypes.length, 4);
  assert.equal(read.vocabulary.parameterTypes[0].description, "");

  const session = runtime.create(vocab);
  assert.equal(session.vocabulary().stepTypes.length, 5);

  const source = [
    "Feature: Glue",
    "  Scenario: Buy",
    "    Given I have 3 green items",
    "    When I pay 50",
    "    Then legacy confirmation",
    "    And ambiguous outcome",
    "    * unknown step"
  ].join("\n") + "\n";

  const analysis = session.analyze(source);
  const stepDiags = analysis.diagnostics.filter(d => d.group === "STEP");
  assert.deepEqual(
    stepDiags.map(d => d.code),
    ["STEP_ARGUMENT_MISMATCH", "STEP_DEPRECATED", "STEP_AMBIGUOUS", "STEP_UNIMPLEMENTED"]
  );
  assert.equal(stepDiags[0].arguments.expected, "table");
  assert.equal(stepDiags[0].arguments.found, "none");

  const stepArgHighlights = analysis.highlights
    .filter(h => h.kind === "STEP_ARGUMENT")
    .map(h => source.slice(h.offset, h.end));
  assert.deepEqual(stepArgHighlights, ["3", "green", "50"]);

  const draft = "Feature: F\n  Scenario: S\n    Given I have\n";
  const completions = session.complete(draft, draft.indexOf("I have") + 6);
  const seeds = completions.find(c => c.kind === "STEP" && c.label === "I have $int $color items");
  assert.ok(seeds);
  // each parameter gets a value its type matches, as a tab stop; an enumeration offers its constants
  assert.equal(seeds.insertText, "I have 1 red items");
  assert.deepEqual(seeds.tabStops, [
    { offset: 7, end: 8, name: "count", choices: [] },
    { offset: 9, end: 12, name: "color", choices: ["red", "green", "blue"] }
  ]);

  const hover = session.hover(source, source.indexOf("I have 3") + 2);
  assert.equal(hover.kind, "STEP");
  assert.equal(hover.signature, "GIVEN: I have $int $color items");
  assert.match(hover.description, /count: int = 3/);
  assert.match(hover.description, /color: Color = green/);
});

test("exposes inlayHints, proseRanges, outlineReferences/rename, tables, snippets, expression/query analysis, and tag renames", () => {
  const vocab = makeVocabulary();
  vocab.stepTypes = [
    {
      id: "steps#add",
      kind: "GIVEN",
      pattern: "I add {int} items",
      patternKind: "EXPRESSION",
      parameters: [{ name: "qty", type: "int" }],
      argument: "NONE",
      description: "",
      deprecatedReason: ""
    }
  ];
  const session = runtime.create(vocab);
  const feature = [
    "# extended: true",
    "@Owner(team = \"core\")",
    "Feature: Bag",
    "  @Retry(maxAttempts = 2)",
    "  Scenario Outline: Put <sku>",
    "    Given I add 4 items",
    "    When selecting <sku> and 2 extras",
    "      | key | val |",
    "      | x | 100 |",
    "",
    "    Examples:",
    "      | sku |",
    "      | A1  |"
  ].join("\n") + "\n";

  const hints = session.inlayHints(feature);
  assert.ok(hints.some(h => h.kind === "INHERITED_TAG" && h.label === "@Owner"));
  assert.ok(hints.some(h => h.kind === "STEP_PARAMETER" && h.label === "qty:"));

  const prose = session.proseRanges(feature).map(r => feature.slice(r.offset, r.end));
  assert.ok(prose.includes("Bag"));
  assert.ok(!prose.some(s => s.includes("<sku>")));

  const refs = session.outlineReferences(feature, feature.indexOf("<sku>") + 1);
  assert.equal(refs.name, "sku");
  assert.equal(refs.declarations.length, 1);
  assert.equal(refs.usages.length, 2);
  const renamed = session.applyEdits(feature, session.renameOutlineColumn(feature, feature.indexOf("<sku>") + 1, "code"));
  assert.ok(renamed.includes("<code"));
  assert.ok(renamed.includes("| code |"));

  const snippet = session.stepSnippet(feature, feature.indexOf("selecting"));
  assert.equal(snippet.kind, "WHEN");
  assert.equal(snippet.parameters[0].kind, "INT");
  assert.equal(snippet.parameters[1].kind, "DATA_TABLE");

  const next = session.nextTableCell(feature, feature.indexOf("key"));
  assert.equal(next.row, 0);
  assert.equal(next.column, 1);
  const formatted = session.applyEdits(feature, [session.formatTableAt(feature, feature.indexOf("100"))]);
  assert.ok(formatted.includes("| key | val |\n      | x   | 100 |"));

  const rowInserted = session.applyEdits(feature, [session.insertTableRow(feature, feature.indexOf("key"))]);
  assert.ok(rowInserted.includes("| key | val |\n      |  |  |"));

  const colInserted = session.applyEdits(feature, [session.insertTableColumn(feature, feature.indexOf("key"), "note")]);
  assert.ok(colInserted.includes("| key | note | val |"));

  const plain = "Feature: Simple\n  Scenario: Pay\n    Given ready\n";
  const outlined = session.applyEdits(plain, [session.convertToOutline(plain, plain.indexOf("Pay"))]);
  assert.ok(outlined.includes("Scenario Outline: Pay") && outlined.includes("Examples:"));

  const exprCheck = session.analyzeStepExpression("I have {int} {missing}", "EXPRESSION", 2);
  // only placeholders the vocabulary knows are parameters; "(s)" and "/" are plain text, as the matcher reads them
  assert.deepEqual(exprCheck.highlights.map(h => [h.kind, h.offset, h.end]), [["PARAMETER", 7, 12]]);
  assert.deepEqual(session.analyzeStepExpression("{int} book(s)/item(s)", "EXPRESSION", 1).highlights
    .map(h => [h.offset, h.end]), [[0, 5]]);
  assert.deepEqual(session.analyzeStepExpression("^I pay (\\d+(?:\\.\\d+)?) in (\\w+)$", "REGEX", 2).highlights
    .map(h => [h.offset, h.end]), [[7, 22], [26, 31]]);
  assert.equal(exprCheck.issues[0].code, "STEP_EXPRESSION_INVALID");
  const exprComp = session.completeStepExpression("I have {in", 10);
  assert.ok(exprComp.some(c => c.label === "{int}"));

  const queryCheck = session.analyzeQuery("@Retry(unknownAttr = 1)");
  assert.ok(queryCheck.highlights.some(h => h.kind === "TAG"));
  assert.equal(queryCheck.issues[0].code, "QUERY_UNKNOWN_ATTRIBUTE");
  assert.ok(session.completeQuery("@Re", 3).some(c => c.label === "@Retry"));
  assert.equal(session.matchingScenarios(feature, "@Owner(team = core)").length, 1);

  const tagRenamed = session.applyEdits(feature, session.renameTag(feature, "Owner", "Team"));
  assert.ok(tagRenamed.includes("@Team(team = \"core\")"));
  const attrRenamed = session.applyEdits(feature, session.renameTagAttribute(feature, "Retry", "maxAttempts", "tries"));
  assert.ok(attrRenamed.includes("@Retry(tries = 2)"));
});
