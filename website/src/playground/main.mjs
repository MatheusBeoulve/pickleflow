// Mounts the playground: loaded by app.js when the playground comes near the screen.
import { EditorView } from "@codemirror/view";
import { Language, featureEditor, formatCommand, queryEditor, refresh } from "./playground.mjs";
import { simulateRun } from "./run.mjs";

/** Where the simulated run reads its feature and writes its results and events, as a project would. */
const FEATURE_PATH = "features/checkout.feature";
const PROJECT = "file:///project/";

const tagType = (name, description, targets, attributes) => ({
  name, aliases: [], description, targets, repeatable: false, deprecatedReason: "", attributes
});
const attribute = (name, type, defaultValue) => ({ name, type, default: defaultValue, aliases: [] });

/** The tags the playground knows, as a project's @Meta annotations would declare them. */
const VOCABULARY = {
  format: 1,
  dialects: [
    {
      code: "en", name: "English", nativeName: "English", aliases: [],
      keywords: {
        feature: ["Feature", "Business Need", "Ability"], rule: ["Rule"], background: ["Background"],
        scenario: ["Scenario", "Example"], scenarioOutline: ["Scenario Outline", "Scenario Template"],
        examples: ["Examples", "Scenarios"], given: ["Given"], when: ["When"], then: ["Then"], and: ["And"], but: ["But"]
      }
    }
  ],
  tagTypes: [
    tagType("Owner", "Team or person owning this specification", ["FEATURE", "RULE", "SCENARIO", "EXAMPLES"], [
      attribute("value", { kind: "STRING", array: false, name: "String", constants: [] }, null)
    ]),
    tagType("Retry", "Runs a failing scenario again, up to maxAttempts times", ["SCENARIO"], [
      attribute("maxAttempts", { kind: "INT", array: false, name: "int", constants: [] }, 2)
    ]),
    tagType("Severity", "How important the specification is", ["FEATURE", "RULE", "SCENARIO"], [
      attribute("value", { kind: "ENUM", array: false, name: "SeverityLevel", constants: ["LOW", "MEDIUM", "HIGH", "CRITICAL"] }, "MEDIUM")
    ])
  ],
  docStringTypes: ["json", "sql", "xml"]
};

function item(className, ...children) {
  const li = document.createElement("li");
  li.className = className;
  li.append(...children);
  return li;
}

function text(tag, className, content) {
  const node = document.createElement(tag);
  node.className = className;
  node.textContent = content;
  return node;
}

/** A list entry that moves the feature editor's cursor to {@code offset} when chosen. */
function jumpItem(className, editor, offset, ...children) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = "pg-jump";
  button.append(...children);
  button.addEventListener("click", () => {
    const at = Math.max(0, Math.min(offset, editor.state.doc.length));
    editor.dispatch({ selection: { anchor: at }, effects: EditorView.scrollIntoView(at, { y: "center" }) });
    editor.focus();
  });
  return item(className, button);
}

export async function mount(root) {
  const el = (id) => root.querySelector("#" + id);
  const ui = {
    status: el("pgStatus"),
    source: el("pgSourceInput"),
    query: el("pgQueryInput"),
    strict: el("pgStrictTags"),
    format: el("pgFormatBtn"),
    problems: el("pgDiagList"),
    problemCount: el("pgProblemCount"),
    matches: el("pgQueryList"),
    matchCount: el("pgQueryCount"),
    position: el("pgPosition"),
    reportTab: el("tab-pg-reports"),
    reportKind: el("pgReportKind"),
    reportOutcome: el("pgReportOutcome"),
    report: el("pgReportOutput")
  };
  const setStatus = (message, state) => {
    ui.status.textContent = message;
    ui.status.dataset.state = state;
  };

  const language = new Language();
  let feature;
  let query;

  const showProblems = (diagnostics) => {
    ui.problemCount.textContent = String(diagnostics.length);
    ui.problemCount.dataset.state = diagnostics.some((d) => d.severity === "ERROR") ? "error" : diagnostics.length ? "warning" : "ok";
    if (diagnostics.length === 0) {
      ui.problems.replaceChildren(item("pg-empty", "No problems found."));
      return;
    }
    ui.problems.replaceChildren(
      ...diagnostics.map((d) =>
        jumpItem(
          "pg-item severity-" + d.severity.toLowerCase(),
          feature,
          d.offset,
          text("span", "pg-where", `Line ${d.line}:${d.column}`),
          text("span", "pg-message", d.message),
          text("code", "pg-code", d.code)
        )
      )
    );
  };

  const showMatches = () => {
    if (!language.session || !feature || !query) return;
    let targets;
    try {
      targets = language.session.matchingScenarios(feature.state.doc.toString(), query.state.doc.toString());
    } catch (err) {
      ui.matchCount.textContent = "!";
      ui.matchCount.dataset.state = "error";
      ui.matches.replaceChildren(item("pg-item severity-error", text("span", "pg-message", err.message)));
      return;
    }
    ui.matchCount.textContent = String(targets.length);
    ui.matchCount.dataset.state = "ok";
    ui.matches.replaceChildren(
      ...(targets.length === 0
        ? [item("pg-empty", "No scenario matches this query.")]
        : targets.map((t) =>
            jumpItem("pg-item", feature, t.offset, text("span", "pg-where", `Line ${t.line}`), text("span", "pg-message", t.name))
          ))
    );
  };

  // The reports load when their tab is first opened: the parser alone serves the other tabs.
  let reporting = null;
  let reportsLoading = false;
  let reportTimer = 0;
  const writeReport = () => {
    if (!reporting || !language.session || !feature) return;
    const choice = ui.reportKind.value;
    const kind = choice === "teamcity-tree" ? "teamcity" : choice;
    try {
      const events = simulateRun(language.session, feature.state.doc.toString(), {
        outcome: ui.reportOutcome.value,
        path: FEATURE_PATH,
        uri: PROJECT + "src/test/resources/" + FEATURE_PATH
      });
      const file = kind === "results" || kind === "events" ? `${PROJECT}build/pickleflow/${kind}.ndjson` : null;
      ui.report.textContent = reporting.render(kind, events, { tree: choice === "teamcity-tree", file }).trim();
    } catch (err) {
      ui.report.textContent = "The report could not be written: " + err.message;
    }
  };
  const showReport = () => {
    clearTimeout(reportTimer);
    reportTimer = setTimeout(writeReport, 120);
  };
  const openReports = async () => {
    if (reportsLoading) return;
    reportsLoading = true;
    try {
      reporting = await loadReports();
      writeReport();
    } catch (err) {
      ui.report.textContent = "The reports need a browser with WebAssembly GC (Chrome 119+, Firefox 120+, Safari 18.2+), and the page served over HTTP.";
      console.info("PickleFlow reports unavailable:", err);
    }
  };
  const loadReports = async () => {
    ui.report.textContent = "Loading the reports…";
    // left to the browser, like the parser: served next to this bundle, not bundled into it
    const { loadReporting } = await import(["./wasm", "pickleflow-reporting.mjs"].join("/"));
    return loadReporting();
  };
  ui.reportTab.addEventListener("click", openReports);
  ui.reportTab.addEventListener("focus", openReports);
  ui.reportKind.addEventListener("change", writeReport);
  ui.reportOutcome.addEventListener("change", writeReport);

  const showPosition = (view) => {
    const head = view.state.selection.main.head;
    const line = view.state.doc.lineAt(head);
    ui.position.textContent = `Ln ${line.number}, Col ${head - line.from + 1}`;
  };

  // The editors replace the plain fields, which keep working if this module never loads.
  const featureHost = document.createElement("div");
  featureHost.className = "pg-editor";
  ui.source.replaceWith(featureHost);
  feature = featureEditor({
    parent: featureHost,
    doc: ui.source.value,
    language,
    onProblems: showProblems,
    onChange: (view) => {
      showPosition(view);
      showMatches();
      showReport();
    }
  });
  showPosition(feature);

  const queryHost = document.createElement("div");
  queryHost.className = "pg-query-editor";
  ui.query.replaceWith(queryHost);
  query = queryEditor({ parent: queryHost, doc: ui.query.value, language, onChange: showMatches });

  ui.format.addEventListener("click", () => {
    formatCommand(language)(feature);
    feature.focus();
  });

  const useSession = (runtime) => {
    language.use(runtime.create(VOCABULARY, { strictTags: ui.strict.checked, allowFlags: false }));
    refresh(feature);
    refresh(query);
    showMatches();
    showReport();
  };

  try {
    // left to the browser: the parser is served next to this bundle, not bundled into it
    const parser = ["./wasm", "pickleflow-gherkin.mjs"].join("/");
    const { loadPickleFlow } = await import(parser);
    const runtime = await loadPickleFlow();
    ui.strict.addEventListener("change", () => useSession(runtime));
    useSession(runtime);
    setStatus("Ready", "ready");
  } catch (err) {
    setStatus("Unavailable", "error");
    ui.problems.replaceChildren(
      item("pg-empty", "The playground needs a browser with WebAssembly GC (Chrome 119+, Firefox 120+, Safari 18.2+), and the page served over HTTP.")
    );
    console.info("PickleFlow playground unavailable:", err);
  }
}
