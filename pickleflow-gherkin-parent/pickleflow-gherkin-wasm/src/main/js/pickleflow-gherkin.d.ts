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

export interface VocabularyReading {
  vocabulary: Record<string, unknown>;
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
  arguments: Record<string, string>;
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
  | "PLACEHOLDER"
  | "EXPRESSION"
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

export interface ValueSpan {
  kind: "PLACEHOLDER" | "EXPRESSION";
  key: string;
  body: string;
  offset: number;
  end: number;
  closed: boolean;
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
  | "VARIABLE"
  | "DIRECTIVE"
  | "KEYWORD"
  | "DOCSTRING_TYPE"
  | "STEP";

export interface CompletionItem {
  kind: CompletionKind;
  label: string;
  insertText: string;
  detail: string;
  documentation: string;
  deprecated: boolean;
  offset: number;
  end: number;
}

export type HoverKind = "TAG" | "ATTRIBUTE" | "PARAMETER" | "VARIABLE" | "STEP";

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
  | "ADD_OUTLINE_COLUMN";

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
  values: ValueSpan[];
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
  docString?: { contentType?: string; content: string; delimiter?: "\"\"\"" | "```" };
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

export interface GherkinSession {
  vocabularyProblems(): VocabularyProblem[];
  vocabulary(): Record<string, unknown>;
  tagType(name: string): Record<string, unknown> | null;
  analyze(text: string): AnalyzeResult;
  diagnostics(text: string): Diagnostic[];
  highlights(text: string): Highlight[];
  outline(text: string): DocumentOutline;
  docStrings(text: string): DocStringInjection[];
  values(text: string): ValueSpan[];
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
  expand(text: string, variables?: Record<string, unknown> | null): Feature[];
  query(text: string, expression: string): Scenario[];
  applyEdits(text: string, edits: TextEdit[]): string;
  document(text: string): GherkinDocument;
}

export interface PickleFlowWasmRuntime {
  standardVocabulary(): Record<string, unknown>;
  readVocabulary(vocabularyData: unknown): VocabularyReading;
  create(vocabularyData?: unknown, options?: SessionOptions): GherkinSession;
}

export function loadPickleFlow(
  wasmSource?: string | URL | ArrayBuffer | ArrayBufferView
): Promise<PickleFlowWasmRuntime>;
