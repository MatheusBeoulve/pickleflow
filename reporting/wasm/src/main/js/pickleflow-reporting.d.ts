/** The reports there are; cucumber-json writes feature files as the run gives them. */
export type ReportKind = "console" | "junit-xml" | "results" | "events" | "teamcity" | "cucumber-json";

/** An event of a run, in the interchange events format (urn:pickleflow:schema:events:1), parsed or as one JSON line. */
export type RunEvent = Record<string, unknown> | string;

/** How much of the tree TeamCity messages show. */
export type TeamCityDetail = "scenarios" | "steps" | "arounds";

export interface ReportOptions {
  /**
   * How much of the tree TeamCity messages show: "scenarios", the default, as TeamCity's tests; "steps", the Gherkin
   * tree, for an IDE; or "arounds", that tree and the arounds and configurers wrapping its nodes.
   */
  detail?: TeamCityDetail;
  /** The file the results or events are written to, as an absolute file: URI, for feature files to be written relative to it. */
  file?: string | URL | null;
}

/** One report of one run. */
export interface Report {
  /** Tells it of the run's next event; returns what it wrote of it. Throws if it is not an event. */
  on(event: RunEvent): string;
  /** Finishes it; returns what it wrote finishing, such as a whole summary, and nothing once closed. */
  close(): string;
}

export interface PickleFlowReporting {
  /** The reports there are. */
  readonly kinds: readonly ReportKind[];
  /** Opens a report of one run, to tell of its events one at a time, in the order they happened. */
  open(kind: ReportKind, options?: ReportOptions): Report;
  /** Writes a whole report of a run from its events: newline-delimited JSON, or an iterable of events. */
  render(kind: ReportKind, events: string | Iterable<RunEvent>, options?: ReportOptions): string;
}

/** Loads PickleFlow's reports as WebAssembly. */
export function loadReporting(wasmSource?: string | URL | ArrayBuffer | ArrayBufferView): Promise<PickleFlowReporting>;
