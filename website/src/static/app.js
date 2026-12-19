// Mobile navigation
const navToggle = document.querySelector(".nav-toggle");
const primaryNav = document.getElementById("primary-nav");
if (navToggle && primaryNav) {
  const setOpen = (open) => {
    primaryNav.classList.toggle("is-open", open);
    navToggle.setAttribute("aria-expanded", String(open));
    navToggle.setAttribute("aria-label", open ? "Close menu" : "Open menu");
  };
  navToggle.addEventListener("click", () => setOpen(!primaryNav.classList.contains("is-open")));
  primaryNav.addEventListener("click", (event) => {
    if (event.target.closest("a")) setOpen(false);
  });
  document.addEventListener("keydown", (event) => {
    if (event.key === "Escape") setOpen(false);
  });
}

// Tabs, with arrow keys moving between them
for (const tabRoot of document.querySelectorAll("[data-tabs]")) {
  const buttons = [...tabRoot.querySelectorAll(":scope > .tab-bar [data-tab]")];
  const panels = [...tabRoot.querySelectorAll(":scope > [data-panel]")];
  const select = (btn, focus) => {
    for (const b of buttons) {
      const active = b === btn;
      b.classList.toggle("is-active", active);
      b.setAttribute("aria-selected", String(active));
      b.tabIndex = active ? 0 : -1;
    }
    for (const p of panels) {
      const active = p.dataset.panel === btn.dataset.tab;
      p.classList.toggle("is-active", active);
      p.hidden = !active;
    }
    if (focus) btn.focus();
  };
  buttons.forEach((btn, index) => {
    btn.addEventListener("click", () => select(btn, false));
    btn.addEventListener("keydown", (event) => {
      const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
      if (step) {
        event.preventDefault();
        select(buttons[(index + step + buttons.length) % buttons.length], true);
      }
    });
  });
}

// Copy buttons
for (const btn of document.querySelectorAll("[data-copy]")) {
  btn.addEventListener("click", async () => {
    const original = btn.textContent;
    try {
      await navigator.clipboard.writeText(btn.dataset.copy ?? "");
      btn.textContent = "Copied";
    } catch {
      btn.textContent = "Press ⌘C";
    }
    setTimeout(() => {
      btn.textContent = original;
    }, 1500);
  });
}

// Docs: mark the section being read in the sidebar
const toc = document.querySelector("[data-toc]");
if (toc && "IntersectionObserver" in window) {
  const links = new Map([...toc.querySelectorAll("a")].map((a) => [decodeURIComponent(a.hash.slice(1)), a]));
  const headings = [...links.keys()].map((id) => document.getElementById(id)).filter(Boolean);
  const visible = new Set();
  const update = () => {
    const current = headings.find((h) => visible.has(h)) ?? null;
    for (const [id, link] of links) {
      link.classList.toggle("is-current", current !== null && current.id === id);
    }
  };
  const observer = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting) visible.add(entry.target);
        else visible.delete(entry.target);
      }
      update();
    },
    { rootMargin: "-72px 0px -60% 0px" }
  );
  headings.forEach((h) => observer.observe(h));
}

// Playground: PickleFlow's Gherkin parser, compiled to WebAssembly GC
const pg = {
  status: document.getElementById("pgStatus"),
  source: document.getElementById("pgSourceInput"),
  highlight: document.getElementById("pgHighlightOutput"),
  problems: document.getElementById("pgDiagList"),
  problemCount: document.getElementById("pgProblemCount"),
  matches: document.getElementById("pgQueryList"),
  matchCount: document.getElementById("pgQueryCount"),
  strict: document.getElementById("pgStrictTags"),
  query: document.getElementById("pgQueryInput"),
  format: document.getElementById("pgFormatBtn")
};

if (Object.values(pg).every(Boolean)) {
  const tagType = (name, description, targets, attributes) => ({
    name, aliases: [], description, targets, repeatable: false, deprecatedReason: "", attributes
  });
  const attribute = (name, type, defaultValue) => ({ name, type, default: defaultValue, aliases: [] });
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

  let runtime;
  let session;

  const setStatus = (text, state) => {
    pg.status.textContent = text;
    pg.status.dataset.state = state;
  };

  const item = (className, ...children) => {
    const li = document.createElement("li");
    li.className = className;
    li.append(...children);
    return li;
  };

  const element = (tag, className, text) => {
    const node = document.createElement(tag);
    node.className = className;
    node.textContent = text;
    return node;
  };

  const renderHighlights = (text, highlights) => {
    const frag = document.createDocumentFragment();
    let cursor = 0;
    for (const h of highlights) {
      if (h.offset > cursor) frag.append(text.slice(cursor, h.offset));
      const token = document.createElement("span");
      token.className = "tok-" + h.kind;
      token.textContent = text.slice(h.offset, h.end);
      frag.append(token);
      cursor = h.end;
    }
    if (cursor < text.length) frag.append(text.slice(cursor));
    pg.highlight.replaceChildren(frag);
  };

  const renderProblems = (diagnostics) => {
    pg.problemCount.textContent = String(diagnostics.length);
    pg.problemCount.dataset.state = diagnostics.some((d) => d.severity === "ERROR") ? "error" : diagnostics.length ? "warning" : "ok";
    if (diagnostics.length === 0) {
      pg.problems.replaceChildren(item("pg-empty", "No problems found."));
      return;
    }
    pg.problems.replaceChildren(
      ...diagnostics.map((d) =>
        item(
          "pg-item severity-" + String(d.severity).toLowerCase(),
          element("span", "pg-where", `Line ${d.line}:${d.column}`),
          element("span", "pg-message", d.message),
          element("code", "pg-code", d.code)
        )
      )
    );
  };

  const renderMatches = (text) => {
    let names;
    try {
      names = session.query(text, pg.query.value).map((s) => s.name);
    } catch (err) {
      pg.matchCount.textContent = "!";
      pg.matchCount.dataset.state = "error";
      pg.matches.replaceChildren(item("pg-item severity-error", element("span", "pg-message", err.message)));
      return;
    }
    pg.matchCount.textContent = String(names.length);
    pg.matchCount.dataset.state = "ok";
    pg.matches.replaceChildren(
      ...(names.length === 0
        ? [item("pg-empty", "No scenario matches this query.")]
        : names.map((name) => item("pg-item", element("span", "pg-message", name))))
    );
  };

  const refresh = () => {
    if (!session) return;
    const text = pg.source.value;
    const analysis = session.analyze(text);
    renderHighlights(text, analysis.highlights);
    renderProblems(analysis.diagnostics);
    renderMatches(text);
  };

  const rebuildSession = () => {
    if (!runtime) return;
    session = runtime.create(VOCABULARY, { strictTags: pg.strict.checked, allowFlags: true });
    setStatus("Ready", "ready");
    refresh();
  };

  pg.source.addEventListener("input", refresh);
  pg.query.addEventListener("input", refresh);
  pg.strict.addEventListener("change", rebuildSession);
  pg.format.addEventListener("click", () => {
    if (!session) return;
    pg.source.value = session.format(pg.source.value, { preserveLineSeparator: true });
    refresh();
  });

  try {
    const { loadPickleFlow } = await import("./wasm/pickleflow-gherkin.mjs");
    runtime = await loadPickleFlow();
    rebuildSession();
  } catch (err) {
    setStatus("Unavailable", "error");
    pg.highlight.textContent = pg.source.value;
    pg.problems.replaceChildren(
      item("pg-empty", "The playground needs a browser with WebAssembly GC (Chrome 119+, Firefox 120+, Safari 18.2+), and the page served over HTTP.")
    );
    console.info("PickleFlow playground unavailable:", err);
  }
}
