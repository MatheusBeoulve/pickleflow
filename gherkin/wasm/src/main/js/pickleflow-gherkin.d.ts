export interface SessionOptions {
  strictTags?: boolean;
  allowFlags?: boolean;
  strictTagsSeverity?: "ERROR" | "WARNING";
}

export interface VocabularyProblem {
  code: "UNSUPPORTED_FORMAT" | "MISSING" | "WRONG_TYPE" | "INVALID" | "DUPLICATE" | "TOO_LARGE";
  path: string;
  message: string;
}

/**
 * A vocabulary as plain JSON data, as `readVocabulary` reads it and `vocabulary()` writes it. Only `format` is
 * required; a field left out keeps the standard vocabulary's (English, no tag or step types, the default parameter
 * types). Reading checks every field and reports what it leaves out as a `VocabularyProblem`.
 */
export interface VocabularyData {
  format: 1;
  origin?: VocabularyOrigin;
  dialects?: DialectData[];
  tagTypes?: TagTypeData[];
  stepTypes?: StepTypeData[];
  /** The whole set step expressions may use: when given, the default `{int}`, `{string}`, ... apply only if listed. */
  parameterTypes?: ParameterTypeData[];
  converters?: ConverterData[];
  docStringTypes?: string[];
}

export interface SourceData {
  uri: string;
  line?: number;
  column?: number;
  symbol?: string;
}

export interface ConverterData {
  kind: "DOC_STRING" | "DATA_TABLE" | "DEFAULT";
  contentType?: string;
  type: string;
  steps?: string[];
  source?: SourceData;
}

export interface VocabularyOrigin {
  producer: string;
  exportedAt: string;
  fingerprint: string;
  /**
   * The directories holding the feature files it was exported for, as URI references relative to the vocabulary file;
   * absent when it applies to any.
   */
  featureRoots?: string[];
}

export type KeywordKind =
  | "feature" | "rule" | "background" | "scenario" | "scenarioOutline" | "examples"
  | "given" | "when" | "then" | "and" | "but";

export interface DialectData {
  code: string;
  name: string;
  nativeName?: string;
  aliases?: string[];
  /** Keywords by kind, the first of each written by default; a kind left out has none. */
  keywords: Partial<Record<KeywordKind, string[]>>;
}

export type MetaTarget = "FEATURE" | "RULE" | "SCENARIO" | "EXAMPLES";

export interface TagTypeData {
  /** Defaults to `name`. */
  id?: string;
  name: string;
  aliases?: string[];
  description?: string;
  /** Defaults to every target. */
  targets?: MetaTarget[];
  repeatable?: boolean;
  deprecatedReason?: string;
  attributes?: TagAttributeData[];
  source?: SourceData;
}

export interface TagAttributeData {
  name: string;
  type: AttributeTypeData;
  /** The default value; left out or `null` when the attribute is required. */
  default?: unknown;
  required?: boolean;
  aliases?: string[];
}

export type AttributeKind =
  | "STRING" | "CHAR" | "BOOLEAN" | "BYTE" | "SHORT" | "INT" | "LONG" | "FLOAT" | "DOUBLE" | "ENUM" | "CLASS" | "TAG";

export interface AttributeTypeData {
  kind: AttributeKind;
  array?: boolean;
  /** The type as a schema writes it; required for `ENUM` and `TAG`. */
  name?: string;
  /** The constants of an `ENUM`. */
  constants?: string[];
  /** The tag type of a `TAG`. */
  tag?: TagTypeData;
}

export interface StepTypeData {
  id: string;
  /** Defaults to `ANY`. */
  kind?: "GIVEN" | "WHEN" | "THEN" | "ANY";
  /** A step expression, with the vocabulary's placeholders, or a regular expression. */
  pattern: string;
  /** Defaults to `EXPRESSION`. */
  patternKind?: "EXPRESSION" | "REGEX";
  parameters?: { name: string; type?: string }[];
  /** Defaults to `NONE`. */
  argument?: "NONE" | "DATA_TABLE" | "DOC_STRING" | "ANY";
  description?: string;
  deprecatedReason?: string;
  where?: string;
  table?: { names: string[]; transposed?: boolean };
  source?: SourceData;
  /** The directories, relative to a features root, whose feature files alone it applies to; absent for every one. */
  featureDirectories?: string[];
}

export interface ParameterTypeData {
  /** How step patterns write it, such as `{int}` or `$int`, and so what it is known by. */
  placeholder: string;
  /** The regular expressions its text matches, as alternatives; no backreference nor comments mode. */
  regexps: string[];
  /** Which capturing group holds the value; defaults to `0`, the whole match. */
  valueGroup?: number;
  /** The character that escapes the next one in the value; defaults to none. */
  escape?: string;
  /** The type the value should become; defaults to `"any"`. */
  type?: string;
  description?: string;
  example?: string;
  source?: SourceData;
  /**
   * The directories, relative to a features root, whose feature files alone it applies to; absent for every one. Two
   * parameter types share a placeholder only when at least one is limited, and no directory is listed by both.
   */
  featureDirectories?: string[];
}

export interface VocabularyReading {
  vocabulary: VocabularyData;
  problems: VocabularyProblem[];
}

export interface SpanRange {
  offset: number;
  end: number;
  line: number;
  column: number;
  endLine: number;
  endColumn: number;
}

export interface Diagnostic extends SpanRange {
  code: string;
  group: "SYNTAX" | "META_TAG" | "DOCSTRING" | "OUTLINE" | "STEP" | "LINT";
  severity: "ERROR" | "WARNING";
  message: string;
  /** What describes it, as its code documents: a text, or an array for a list argument. */
  arguments: Record<string, string | string[]>;
  related: SpanRange[];
}

export type HighlightKind =
  | "KEYWORD"
  | "NAME"
  | "DESCRIPTION"
  | "STEP_TEXT"
  | "PUNCTUATION"
  | "TAG"
  | "TAG_ATTRIBUTE"
  | "STRING"
  | "NUMBER"
  | "WORD"
  | "COMMENT"
  | "DIRECTIVE"
  | "CELL"
  | "DOCSTRING_FENCE"
  | "DOCSTRING_CONTENT_TYPE"
  | "DOCSTRING_TEXT"
  | "OUTLINE_PARAMETER"
  | "STEP_ARGUMENT";

export interface Highlight {
  kind: HighlightKind;
  offset: number;
  end: number;
}

export interface OutlineSymbol extends SpanRange {
  kind: "FEATURE" | "RULE" | "BACKGROUND" | "SCENARIO" | "EXAMPLES" | "TAG";
  keyword: string;
  name: string;
  nameOffset: number;
  nameEnd: number;
  children: OutlineSymbol[];
}

export interface OutlineFold {
  kind: string;
  offset: number;
  end: number;
  startLine: number;
  endLine: number;
}

export interface RunTarget {
  kind: "FEATURE" | "RULE" | "SCENARIO" | "EXAMPLES" | "ROW";
  name: string;
  line: number;
  offset: number;
  end: number;
}

export interface DocumentOutline {
  symbols: OutlineSymbol[];
  folds: OutlineFold[];
  runTargets: RunTarget[];
}

export interface DocStringRange {
  offset: number;
  end: number;
  contentOffset: number;
}

export interface DocStringInjection {
  fence: string;
  contentType: string | null;
  content: string;
  offset: number;
  end: number;
  ranges: DocStringRange[];
}

export interface OutlineParameter {
  name: string;
  offset: number;
  end: number;
}

export interface TagContext {
  name: string;
  place: "NAME" | "ATTRIBUTE_NAME" | "VALUE";
  attribute: string | null;
  prefix: string;
  given: string[];
  offset: number;
  end: number;
}

export interface OutlineColumn {
  name: string;
  offset: number;
  end: number;
}

export interface OutlineContext {
  offset: number;
  end: number;
  parameters: OutlineParameter[];
  columns: OutlineColumn[];
}

export type CompletionKind =
  | "TAG"
  | "ATTRIBUTE"
  | "VALUE"
  | "PARAMETER"
  | "DIRECTIVE"
  | "KEYWORD"
  | "DOCSTRING_TYPE"
  | "STEP";

/** A part of a completion's insertText the user fills in, offsets relative to insertText. */
export interface CompletionTabStop {
  offset: number;
  end: number;
  name: string;
  choices: string[];
}

export interface CompletionItem {
  kind: CompletionKind;
  label: string;
  insertText: string;
  detail: string;
  documentation: string;
  deprecated: boolean;
  offset: number;
  end: number;
  /** Parts of insertText to fill in after inserting it, such as step arguments; empty when it is final. */
  tabStops: CompletionTabStop[];
  /** A short hint shown right after the label, such as a tag's attributes or "default"; empty when there is none. */
  tail: string;
}

export type HoverKind = "TAG" | "ATTRIBUTE" | "PARAMETER" | "STEP";

export interface HoverInfo extends SpanRange {
  kind: HoverKind;
  title: string;
  signature: string;
  description: string;
  deprecatedReason: string;
  deprecated: boolean;
  markdown: string;
}

export type QuickFixKind =
  | "ADD_EXTENDED_HEADER"
  | "SEPARATE_TAGS"
  | "REMOVE_TAG"
  | "RENAME_TAG"
  | "ADD_MISSING_ATTRIBUTE"
  | "RENAME_ATTRIBUTE"
  | "REMOVE_ATTRIBUTE"
  | "ADD_OUTLINE_COLUMN"
  | "ADD_REQUIRED_TAG"
  | "REPLACE_STEP_VALUE"
  | "REPLACE_ATTRIBUTE_VALUE"
  | "ADD_EXAMPLES"
  | "CHANGE_TO_SCENARIO"
  | "ADD_ROW_CELLS"
  | "REMOVE_ROW_CELLS";

export interface QuickFix {
  kind: QuickFixKind;
  title: string;
  arguments: Record<string, string>;
  preferred: boolean;
  diagnostic: Diagnostic;
  edits: TextEdit[];
}

export interface AnalyzeResult {
  diagnostics: Diagnostic[];
  highlights: Highlight[];
  outline: DocumentOutline;
  docStrings: DocStringInjection[];
  parameters: OutlineParameter[];
}

export interface FormatOptions {
  indent?: string;
  tagWrapColumn?: number;
  /** The line separator to write; it wins over preserveLineSeparator. */
  lineSeparator?: "\n" | "\r\n";
  /** Keep the text's own line separator (the default); false writes "\n" unless lineSeparator says otherwise. */
  preserveLineSeparator?: boolean;
}

export interface TextEdit {
  offset: number;
  end: number;
  replacement: string;
}

export interface Tag {
  name: string;
  attributes: Record<string, unknown>;
  line: number;
  column: number;
}

export interface DocString {
  contentType: string | null;
  content: string;
  delimiter: string;
  line: number;
}

export interface StepNode {
  keyword: string;
  rawKeyword: string | null;
  text: string;
  line: number;
  column: number;
  dataTable: string[][] | null;
  docString: DocString | null;
}

export interface Background {
  name: string;
  description: string;
  line: number;
  column: number;
  steps: StepNode[];
}

export interface Examples {
  name: string;
  description: string;
  line: number;
  column: number;
  tags: Tag[];
  headers: string[];
  rows: string[][];
}

export interface ExampleRowOrigin {
  examplesName: string;
  index: number;
  number: number;
  values: Record<string, string>;
  line: number;
  column: number;
}

export interface Scenario {
  id: string;
  keyword: string;
  outline: boolean;
  name: string;
  description: string;
  line: number;
  column: number;
  tags: Tag[];
  steps: StepNode[];
  examples: Examples[];
  exampleRow: ExampleRowOrigin | null;
}

export interface Rule {
  id: string;
  name: string;
  description: string;
  line: number;
  column: number;
  tags: Tag[];
  background: Background | null;
  scenarios: Scenario[];
}

export interface Comment {
  text: string;
  line: number;
}

export interface Feature {
  id: string;
  language: string;
  extended: boolean;
  name: string;
  description: string;
  line: number;
  column: number;
  tags: Tag[];
  background: Background | null;
  scenarios: Scenario[];
  rules: Rule[];
  comments: Comment[];
}

export type Selector = number | string;

export type TagInput = string | { name: string; attributes?: Record<string, unknown> };

export interface StepInput {
  keyword?: string;
  rawKeyword?: string;
  text: string;
  dataTable?: string[][];
  docString?: { contentType?: string; content: string; delimiter?: "\"\"\"" | "```"; line?: number };
}

export interface ScenarioMatch {
  feature: number;
  rule: number | null;
  scenario: number;
}

export interface StepEdit {
  document(): GherkinDocument;
  setKeyword(keyword: string): StepEdit;
  setText(text: string): StepEdit;
  setCell(row: number, column: number, value: string): StepEdit;
  addRow(cells: string[]): StepEdit;
  removeRow(row: number): StepEdit;
}

export interface ExamplesEdit {
  document(): GherkinDocument;
  rename(name: string): ExamplesEdit;
  addTag(tag: TagInput): ExamplesEdit;
  putTag(tag: TagInput): ExamplesEdit;
  removeTag(name: string): ExamplesEdit;
  setCell(dataRow: number, column: number, value: string): ExamplesEdit;
  addRow(cells: string[]): ExamplesEdit;
  removeRow(dataRow: number): ExamplesEdit;
}

export interface BackgroundEdit {
  document(): GherkinDocument;
  rename(name: string): BackgroundEdit;
  addStep(stepOrKeyword: StepInput | string, text?: string): BackgroundEdit;
  editStep(index: number, fn: (step: StepEdit) => StepEdit): BackgroundEdit;
  removeStep(index: number): BackgroundEdit;
}

export interface ScenarioEdit {
  document(): GherkinDocument;
  rename(name: string): ScenarioEdit;
  addTag(tag: TagInput): ScenarioEdit;
  putTag(tag: TagInput): ScenarioEdit;
  removeTag(name: string): ScenarioEdit;
  addStep(stepOrKeyword: StepInput | string, text?: string): ScenarioEdit;
  editStep(index: number, fn: (step: StepEdit) => StepEdit): ScenarioEdit;
  removeStep(index: number): ScenarioEdit;
  editExamples(selector: Selector, fn: (examples: ExamplesEdit) => ExamplesEdit): ScenarioEdit;
  removeExamples(selector: Selector): ScenarioEdit;
}

export interface RuleEdit {
  document(): GherkinDocument;
  rename(name: string): RuleEdit;
  addTag(tag: TagInput): RuleEdit;
  putTag(tag: TagInput): RuleEdit;
  removeTag(name: string): RuleEdit;
  editBackground(fn: (background: BackgroundEdit) => BackgroundEdit): RuleEdit;
  editScenario(selector: Selector, fn: (scenario: ScenarioEdit) => ScenarioEdit): RuleEdit;
  removeScenario(selector: Selector): RuleEdit;
}

export interface FeatureEdit {
  document(): GherkinDocument;
  rename(name: string): FeatureEdit;
  addTag(tag: TagInput): FeatureEdit;
  putTag(tag: TagInput): FeatureEdit;
  removeTag(name: string): FeatureEdit;
  editBackground(fn: (background: BackgroundEdit) => BackgroundEdit): FeatureEdit;
  editScenario(selector: Selector, fn: (scenario: ScenarioEdit) => ScenarioEdit): FeatureEdit;
  removeScenario(selector: Selector): FeatureEdit;
  editRule(selector: Selector, fn: (rule: RuleEdit) => RuleEdit): FeatureEdit;
  removeRule(selector: Selector): FeatureEdit;
}

export interface GherkinDocument {
  text(): string;
  edits(): TextEdit[];
  matchingScenarios(query: string): ScenarioMatch[];
  editFeature(fn: (feature: FeatureEdit) => FeatureEdit): GherkinDocument;
  editFeature(selector: Selector, fn: (feature: FeatureEdit) => FeatureEdit): GherkinDocument;
  removeFeature(selector: Selector): GherkinDocument;
  editScenarios(query: string, fn: (scenario: ScenarioEdit) => ScenarioEdit): GherkinDocument;
}

export interface InlayHint {
  kind: "STEP_PARAMETER" | "INHERITED_TAG";
  offset: number;
  line: number;
  column: number;
  label: string;
  tooltip: string;
}

export interface OutlineDeclaration extends SpanRange {
  name: string;
}

export interface PlaceholderReferences {
  name: string;
  declarations: OutlineDeclaration[];
  usages: (OutlineParameter & SpanRange)[];
}

export interface StepSkeletonParameter {
  name: string;
  kind: "INT" | "DECIMAL" | "STRING" | "DATA_TABLE" | "DOC_STRING";
}

export interface StepSkeleton {
  kind: "GIVEN" | "WHEN" | "THEN" | "ANY";
  pattern: string;
  /** The step's words, lowercase, without captured values: name the definition from them as your language does. */
  words: string[];
  parameters: StepSkeletonParameter[];
}

export interface TableCellPosition {
  row: number;
  column: number;
  offset: number;
  end: number;
  line: number;
}

/** A parameter of a step pattern: a known placeholder in an expression, an outermost capturing group in a regex. */
export interface StepExpressionHighlight {
  kind: "PARAMETER";
  offset: number;
  end: number;
}

export interface TextIssue {
  severity: "ERROR" | "WARNING";
  code: string;
  message: string;
  offset: number;
  end: number;
}

export interface TextCompletion {
  label: string;
  insertText: string;
  detail: string;
  documentation: string;
  offset: number;
  end: number;
}

export interface StepExpressionAnalysisResult {
  highlights: StepExpressionHighlight[];
  issues: TextIssue[];
}

export interface QueryHighlight {
  kind: "TAG" | "ATTRIBUTE" | "OPERATOR" | "VALUE" | "KEYWORD" | "PUNCTUATION";
  offset: number;
  end: number;
}

export interface QueryAnalysisResult {
  highlights: QueryHighlight[];
  issues: TextIssue[];
}

/**
 * The language services for one vocabulary. A `text` that is not a string, and a `line` or `offset` that is not a whole
 * number in the range of a 32-bit int, throw `TypeError`; a line or offset outside the text finds nothing there: `0`
 * indentation, `null`, or no items.
 */
export interface GherkinSession {
  vocabularyProblems(): VocabularyProblem[];
  vocabulary(): VocabularyData;
  tagType(name: string): TagTypeData | null;
  analyze(text: string): AnalyzeResult;
  diagnostics(text: string): Diagnostic[];
  highlights(text: string): Highlight[];
  outline(text: string): DocumentOutline;
  docStrings(text: string): DocStringInjection[];
  parameters(text: string): OutlineParameter[];
  indentOf(text: string, line: number): number;
  indentAfter(text: string, line: number): number;
  tagContext(text: string, offset: number): TagContext | null;
  outlineContext(text: string, offset: number): OutlineContext | null;
  complete(text: string, offset: number): CompletionItem[];
  hover(text: string, offset: number): HoverInfo | null;
  quickFixes(text: string): QuickFix[];
  format(text: string, options?: FormatOptions | null): string;
  parse(text: string): Feature[];
  expand(text: string): Feature[];
  query(text: string, expression: string): Scenario[];
  applyEdits(text: string, edits: TextEdit[]): string;
  document(text: string): GherkinDocument;
  inlayHints(text: string): InlayHint[];
  proseRanges(text: string): SpanRange[];
  outlineReferences(text: string, offset: number): PlaceholderReferences | null;
  renameOutlineColumn(text: string, offset: number, newName: string): TextEdit[];
  stepSnippet(text: string, offset: number): StepSkeleton | null;
  formatTableAt(text: string, offset: number): TextEdit | null;
  nextTableCell(text: string, offset: number): TableCellPosition | null;
  previousTableCell(text: string, offset: number): TableCellPosition | null;
  insertTableRow(text: string, offset: number): TextEdit | null;
  insertTableColumn(text: string, offset: number, header: string): TextEdit | null;
  convertToOutline(text: string, offset: number): TextEdit | null;
  analyzeStepExpression(
    pattern: string,
    patternKind?: "EXPRESSION" | "REGEX" | null,
    methodParameterCount?: number
  ): StepExpressionAnalysisResult;
  completeStepExpression(pattern: string, offset: number): TextCompletion[];
  /**
   * Highlights and checks a tag query. A tag no `@Meta` declares is reported as strict tags report it in a file: not
   * without `strictTags`, and with `allowFlags` only when the query filters on its value or attributes.
   */
  analyzeQuery(query: string): QueryAnalysisResult;
  completeQuery(query: string, offset: number): TextCompletion[];
  matchingScenarios(text: string, query: string): RunTarget[];
  renameTag(text: string, oldTagName: string, newTagName: string): TextEdit[];
  renameTagAttribute(text: string, tagName: string, oldAttribute: string, newAttribute: string): TextEdit[];
}

export interface PickleFlowWasmRuntime {
  standardVocabulary(): VocabularyData;
  /** Reads untrusted data: anything is accepted, and what does not fit is reported, never thrown. */
  readVocabulary(vocabularyData: VocabularyData | unknown): VocabularyReading;
  create(vocabularyData?: VocabularyData | unknown, options?: SessionOptions): GherkinSession;
}

export function loadPickleFlow(
  wasmSource?: string | URL | ArrayBuffer | ArrayBufferView
): Promise<PickleFlowWasmRuntime>;
