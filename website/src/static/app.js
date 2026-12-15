// Mobile navigation toggle
const navToggle = document.querySelector(".nav-toggle");
const primaryNav = document.getElementById("primary-nav");
if (navToggle && primaryNav) {
  navToggle.addEventListener("click", () => {
    const open = primaryNav.classList.toggle("is-open");
    navToggle.setAttribute("aria-expanded", String(open));
  });
}

// Tabs
for (const tabRoot of document.querySelectorAll("[data-tabs]")) {
  const buttons = [...tabRoot.querySelectorAll("[data-tab]")];
  const panels = [...tabRoot.querySelectorAll("[data-panel]")];
  for (const btn of buttons) {
    btn.addEventListener("click", () => {
      const target = btn.dataset.tab;
      for (const b of buttons) {
        const active = b === btn;
        b.classList.toggle("is-active", active);
        b.setAttribute("aria-selected", String(active));
      }
      for (const p of panels) {
        p.classList.toggle("is-active", p.dataset.panel === target);
      }
    });
  }
}

// Copy-to-clipboard buttons
for (const btn of document.querySelectorAll("[data-copy]")) {
  btn.addEventListener("click", async () => {
    const text = btn.dataset.copy ?? "";
    const original = btn.textContent;
    try {
      await navigator.clipboard.writeText(text);
      btn.textContent = "Copied";
    } catch {
      btn.textContent = "Copy manually";
    }
    setTimeout(() => {
      btn.textContent = original;
    }, 1600);
  });
}

// Live Extended Gherkin WasmGC Playground
const pgStatus = document.getElementById("pgStatus");
const pgSource = document.getElementById("pgSourceInput");
const pgHighlight = document.getElementById("pgHighlightOutput");
const pgDiags = document.getElementById("pgDiagList");
const pgModel = document.getElementById("pgModelOutput");
const pgStrict = document.getElementById("pgStrictTags");
const pgAllowFlags = document.getElementById("pgAllowFlags");
const pgQuery = document.getElementById("pgQueryInput");
const pgFormatBtn = document.getElementById("pgFormatBtn");

if (pgStatus && pgSource && pgHighlight && pgDiags && pgModel) {
  const PLAYGROUND_VOCABULARY = {
    format: 1,
    dialects: [
      {
        code: "en",
        name: "English",
        nativeName: "English",
        aliases: [],
        keywords: {
          feature: ["Feature", "Business Need", "Ability"],
          rule: ["Rule"],
          background: ["Background"],
          scenario: ["Scenario", "Example"],
          scenarioOutline: ["Scenario Outline", "Scenario Template"],
          examples: ["Examples", "Scenarios"],
          given: ["Given"],
          when: ["When"],
          then: ["Then"],
          and: ["And"],
          but: ["But"]
        }
      }
    ],
    tagTypes: [
      {
        name: "Owner",
        aliases: [],
        description: "Team or individual owning this specification",
        targets: ["FEATURE", "RULE", "SCENARIO", "EXAMPLES"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          { name: "value", type: { kind: "STRING", array: false, name: "String", constants: [] }, default: null, aliases: [] }
        ]
      },
      {
        name: "Retry",
        aliases: [],
        description: "Retries a flaky scenario up to maxAttempts times",
        targets: ["SCENARIO"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          { name: "maxAttempts", type: { kind: "INT", array: false, name: "int", constants: [] }, default: 2, aliases: [] }
        ]
      },
      {
        name: "Severity",
        aliases: [],
        description: "Importance level",
        targets: ["FEATURE", "RULE", "SCENARIO"],
        repeatable: false,
        deprecatedReason: "",
        attributes: [
          {
            name: "value",
            type: { kind: "ENUM", array: false, name: "SeverityLevel", constants: ["LOW", "MEDIUM", "HIGH", "CRITICAL"] },
            default: "MEDIUM",
            aliases: []
          }
        ]
      }
    ],
    docStringTypes: ["json", "sql", "xml"],
    valueSyntax: {
      placeholder: { open: "${", close: "}" },
      placeholderDefault: ":",
      expression: { open: "#{", close: "}" }
    },
    variables: [
      { name: "flow", description: "Checkout flow variant" },
      { name: "user", description: "Signed-in user name" },
      { name: "env", description: "Target environment" }
    ]
  };

  let runtime;
  let session;

  const renderPlainFallback = () => {
    pgHighlight.textContent = pgSource.value;
    pgDiags.replaceChildren();
    const note = document.createElement("div");
    note.className = "diag WARNING";
    note.textContent = "Live WasmGC analysis requires serving the bundle over HTTP(S) in a WasmGC-capable browser (Chrome 119+, Firefox 120+, Safari 18.2+).";
    pgDiags.append(note);
    pgModel.textContent = JSON.stringify({ note: "Serve dist/ over HTTP to enable live WasmGC execution." }, null, 2);
  };

  const renderHighlights = (text, highlights) => {
    const frag = document.createDocumentFragment();
    let cursor = 0;
    for (const h of highlights) {
      if (h.offset > cursor) {
        frag.append(text.slice(cursor, h.offset));
      }
      const span = document.createElement("span");
      span.className = "tok-" + h.kind;
      span.textContent = text.slice(h.offset, h.end);
      frag.append(span);
      cursor = h.end;
    }
    if (cursor < text.length) {
      frag.append(text.slice(cursor));
    }
    pgHighlight.replaceChildren(frag);
  };

  const refresh = () => {
    if (!session) return;
    const text = pgSource.value;
    const t0 = performance.now();
    const analysis = session.analyze(text);
    const elapsed = (performance.now() - t0).toFixed(2);
    renderHighlights(text, analysis.highlights);

    pgDiags.replaceChildren();
    if (analysis.diagnostics.length === 0) {
      const ok = document.createElement("div");
      ok.className = "diag OK";
      ok.textContent = `No issues found (${elapsed} ms)`;
      pgDiags.append(ok);
    } else {
      for (const d of analysis.diagnostics) {
        const item = document.createElement("div");
        item.className = "diag " + d.severity;
        item.textContent = `[${d.severity} ${d.group}:${d.code}] ${d.line}:${d.column} — ${d.message}`;
        pgDiags.append(item);
      }
    }

    const info = {
      analyzeMs: Number(elapsed),
      outline: analysis.outline,
      docStrings: analysis.docStrings
    };
    try {
      info.queryMatches = session.query(text, pgQuery.value).map((s) => s.name);
    } catch (err) {
      info.queryError = err.message;
    }
    pgModel.textContent = JSON.stringify(info, null, 2);
  };

  const rebuildSession = () => {
    if (!runtime) return;
    session = runtime.create(PLAYGROUND_VOCABULARY, {
      strictTags: Boolean(pgStrict?.checked),
      allowFlags: Boolean(pgAllowFlags?.checked)
    });
    const probs = session.vocabularyProblems();
    pgStatus.textContent =
      probs.length === 0
        ? "Ready (WebAssembly GC active)"
        : `Ready with ${probs.length} vocabulary warning(s)`;
    refresh();
  };

  pgSource.addEventListener("input", refresh);
  pgQuery?.addEventListener("input", refresh);
  pgStrict?.addEventListener("change", rebuildSession);
  pgAllowFlags?.addEventListener("change", rebuildSession);
  pgFormatBtn?.addEventListener("click", () => {
    if (!session) return;
    pgSource.value = session.format(pgSource.value, { preserveLineSeparator: true });
    refresh();
  });

  try {
    const { loadPickleFlow } = await import("./wasm/pickleflow-gherkin.mjs");
    runtime = await loadPickleFlow();
    rebuildSession();
  } catch (err) {
    pgStatus.textContent = "WasmGC unavailable in current context";
    renderPlainFallback();
    console.info("PickleFlow Wasm playground fallback:", err);
  }
}
