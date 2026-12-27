import { escapeHtml } from "./markdown.mjs";

const GITHUB_ICON = `<svg viewBox="0 0 16 16" width="18" height="18" aria-hidden="true" fill="currentColor"><path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0016 8c0-4.42-3.58-8-8-8z"/></svg>`;

const SUN_ICON = `<svg class="icon-sun" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/></svg>`;
const MOON_ICON = `<svg class="icon-moon" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg>`;

// Sets the saved theme before the page paints, so a reload does not flash the other one
const THEME_BOOT = `<script>try{const t=localStorage.getItem("pickleflow-theme");if(t==="light"||t==="dark")document.documentElement.dataset.theme=t}catch{}</script>`;

// ------------------------------------------------------------------------------------------------
// Static code highlighting, for the snippets the page is built with
// ------------------------------------------------------------------------------------------------

/** Escapes {@code text}, turning `backticks` into inline code. */
function inline(text) {
  return escapeHtml(text).replace(/`([^`]+)`/g, "<code>$1</code>");
}

function unescapeHtml(html) {
  return html
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, "&");
}

/** Colours the Gherkin and Java code blocks a document's Markdown rendered. */
function highlightBlocks(html) {
  return html.replace(/<code class="language-(gherkin|java)">([\s\S]*?)<\/code>/g,
    (_, language, code) => `<code class="language-${language}">${highlightCode(unescapeHtml(code), language)}</code>`);
}

function span(kind, text) {
  return `<span class="tok-${kind}">${escapeHtml(text)}</span>`;
}

/** Highlights {@code text} with {@code rules}, each a sticky regular expression and the token kind it marks. */
function tokenize(text, rules) {
  let out = "";
  let plain = "";
  let i = 0;
  outer: while (i < text.length) {
    for (const [regex, kind] of rules) {
      regex.lastIndex = i;
      const match = regex.exec(text);
      if (match && match[0].length > 0) {
        out += escapeHtml(plain) + (kind ? span(kind, match[0]) : escapeHtml(match[0]));
        plain = "";
        i += match[0].length;
        continue outer;
      }
    }
    plain += text[i];
    i += 1;
  }
  return out + escapeHtml(plain);
}

const GHERKIN_STEP = /^(\s*)(Given|When|Then|And|But|\*)(\s)(.*)$/;
const GHERKIN_HEADER = /^(\s*)(Feature|Rule|Background|Scenario Outline|Scenario Template|Scenario|Example|Examples|Scenarios)(:)(.*)$/;
const GHERKIN_INLINE = [
  [/"[^"]*"/y, "STRING"],
  [/<[^>\s]+>/y, "OUTLINE_PARAMETER"],
  [/\b\d+(?:\.\d+)?\b/y, "NUMBER"]
];
const GHERKIN_TAGS = [
  [/@[\w.]+/y, "TAG"],
  [/"[^"]*"/y, "STRING"],
  [/\b\d+(?:\.\d+)?\b/y, "NUMBER"],
  [/\b[A-Za-z_]\w*(?=\s*=)/y, "TAG_ATTRIBUTE"]
];

function highlightGherkin(code) {
  return code
    .split("\n")
    .map((line) => {
      if (/^\s*#/.test(line)) {
        return span(/^\s*#\s*(extended|language)\s*:/.test(line) ? "DIRECTIVE" : "COMMENT", line);
      }
      if (/^\s*@/.test(line)) {
        return tokenize(line, GHERKIN_TAGS);
      }
      const header = GHERKIN_HEADER.exec(line);
      if (header) {
        return escapeHtml(header[1]) + span("KEYWORD", header[2] + header[3]) + span("NAME", header[4]);
      }
      const step = GHERKIN_STEP.exec(line);
      if (step) {
        return escapeHtml(step[1]) + span("KEYWORD", step[2]) + escapeHtml(step[3]) + tokenize(step[4], GHERKIN_INLINE);
      }
      return tokenize(line, GHERKIN_INLINE);
    })
    .join("\n");
}

const JAVA_RULES = [
  [/\/\*[\s\S]*?\*\//y, "COMMENT"],
  [/\/\/[^\n]*/y, "COMMENT"],
  [/"(?:[^"\\\n]|\\.)*"/y, "STRING"],
  [/@interface\b/y, "KEYWORD"],
  [/@[A-Za-z_][\w.]*/y, "TAG"],
  [/\b(?:public|private|protected|class|interface|enum|void|int|long|boolean|default|return|new|static|final|import|package|implements|extends)\b/y, "KEYWORD"],
  [/\b[A-Z][A-Za-z0-9_]*\b/y, "TYPE"],
  [/\b\d+\b/y, "NUMBER"],
  [/[A-Za-z_]\w*/y, null]
];

const KOTLIN_RULES = [
  [/\/\*[\s\S]*?\*\//y, "COMMENT"],
  [/\/\/[^\n]*/y, "COMMENT"],
  [/"(?:[^"\\\n]|\\.)*"/y, "STRING"],
  [/@[A-Za-z_][\w.]*/y, "TAG"],
  [/\b(?:package|import|class|data|object|annotation|enum|fun|val|var|override|private|public|internal|return|if|else|when|true|false|null|Int|String|Boolean|List|Map)\b/y, "KEYWORD"],
  [/\b[A-Z][A-Za-z0-9_]*\b/y, "TYPE"],
  [/\b\d+\b/y, "NUMBER"],
  [/[A-Za-z_]\w*/y, null]
];

const GROOVY_RULES = [
  [/\/\*[\s\S]*?\*\//y, "COMMENT"],
  [/\/\/[^\n]*/y, "COMMENT"],
  [/"(?:[^"\\\n]|\\.)*"/y, "STRING"],
  [/'(?:[^'\\\n]|\\.)*'/y, "STRING"],
  [/@[A-Za-z_][\w.]*/y, "TAG"],
  [/\b(?:package|import|class|interface|enum|def|void|int|long|boolean|return|new|static|final|assert|true|false|null|implements|extends)\b/y, "KEYWORD"],
  [/\b[A-Z][A-Za-z0-9_]*\b/y, "TYPE"],
  [/\b\d+\b/y, "NUMBER"],
  [/[A-Za-z_]\w*/y, null]
];

const XML_RULES = [
  [/<!--[\s\S]*?-->/y, "COMMENT"],
  [/<\/?[A-Za-z_][\w.:-]*/y, "TAG"],
  [/\/?>/y, "TAG"],
  [/"[^"]*"/y, "STRING"],
  [/[A-Za-z_][\w.:-]*(?=\s*=)/y, "TAG_ATTRIBUTE"]
];

export function highlightCode(code, language) {
  if (language === "gherkin") return highlightGherkin(code);
  if (language === "java") return tokenize(code, JAVA_RULES);
  if (language === "kotlin") return tokenize(code, KOTLIN_RULES);
  if (language === "groovy") return tokenize(code, GROOVY_RULES);
  if (language === "xml") return tokenize(code, XML_RULES);
  return escapeHtml(code);
}

// ------------------------------------------------------------------------------------------------
// Layout
// ------------------------------------------------------------------------------------------------

function navLink(href, label, active) {
  return `<a href="${href}"${active ? ' aria-current="page"' : ""}>${label}</a>`;
}

function renderNav(project, activePage) {
  return `<header class="site-header">
  <div class="container nav-inner">
    <a class="brand" href="index.html" aria-label="${escapeHtml(project.name)} home">
      <img src="assets/logo-icon.svg" alt="" width="30" height="30" />
      <span class="brand-text">Pickle<span>Flow</span></span>
    </a>
    <nav id="primary-nav" class="nav-links" aria-label="Primary">
      ${navLink("index.html#get-started", "Get started", false)}
      ${navLink("index.html#playground", "Playground", false)}
      ${navLink("extended-gherkin.html", "Extended Gherkin", activePage === "extended-gherkin")}
      ${navLink("cucumber-migration.html", "From Cucumber", activePage === "cucumber-migration")}
    </nav>
    <div class="nav-actions">
      <a class="icon-btn" href="${escapeHtml(project.repoUrl)}" target="_blank" rel="noopener noreferrer" aria-label="GitHub">${GITHUB_ICON}</a>
      <button class="icon-btn theme-toggle" type="button" aria-label="Switch theme" title="Switch theme">${SUN_ICON}${MOON_ICON}</button>
      <button class="icon-btn nav-toggle" type="button" aria-expanded="false" aria-controls="primary-nav" aria-label="Open menu">
        <span></span><span></span><span></span>
      </button>
    </div>
  </div>
</header>`;
}

function renderFooter(project) {
  return `<footer class="site-footer">
  <div class="container footer-inner">
    <div class="footer-brand">
      <img src="assets/logo-icon.svg" alt="" width="22" height="22" />
      <span>${escapeHtml(project.name)} ${escapeHtml(project.version)} · ${escapeHtml(project.license)}</span>
    </div>
    <nav class="footer-links" aria-label="Footer">
      <a href="extended-gherkin.html">Extended Gherkin</a>
      <a href="cucumber-migration.html">From Cucumber</a>
      <a href="${escapeHtml(project.repoUrl)}" target="_blank" rel="noopener noreferrer">GitHub</a>
    </nav>
  </div>
</footer>`;
}

function renderLayout({ title, description, activePage, project, bodyHtml }) {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>${escapeHtml(title)}</title>
  <meta name="description" content="${escapeHtml(description)}" />
  <meta name="theme-color" content="#FAFAFA" media="(prefers-color-scheme: light)" />
  <meta name="theme-color" content="#0A0A0B" media="(prefers-color-scheme: dark)" />
  <meta name="color-scheme" content="light dark" />
  ${THEME_BOOT}
  <link rel="icon" type="image/svg+xml" href="assets/favicon.svg" />
  <link rel="stylesheet" href="styles.css" />
</head>
<body class="page-${escapeHtml(activePage)}">
  <a class="skip-link" href="#main">Skip to content</a>
  ${renderNav(project, activePage)}
  <main id="main">
    ${bodyHtml}
  </main>
  ${renderFooter(project)}
  <script type="module" src="app.js"></script>
</body>
</html>
`;
}

// ------------------------------------------------------------------------------------------------
// Pieces
// ------------------------------------------------------------------------------------------------

function copyButton(text) {
  return `<button class="copy-btn" type="button" data-copy="${escapeHtml(text)}" aria-label="Copy to clipboard">Copy</button>`;
}

function codeBlock(code, language) {
  return `<div class="code-with-copy">
              <pre class="code-block"><code>${highlightCode(code, language)}</code></pre>
              ${copyButton(code)}
            </div>`;
}

/** Tabs over code: each tab a label and a panel's code. */
function codeTabs({ label, tabs, className = "" }) {
  const buttons = tabs
    .map(
      (tab, index) =>
        `<button class="tab-btn${index === 0 ? " is-active" : ""}" type="button" role="tab" id="tab-${tab.id}" aria-controls="panel-${tab.id}" aria-selected="${index === 0}" tabindex="${index === 0 ? 0 : -1}" data-tab="${tab.id}">${escapeHtml(tab.label)}</button>`
    )
    .join("\n            ");
  const panels = tabs
    .map(
      (tab, index) =>
        `<div class="tab-panel${index === 0 ? " is-active" : ""}" role="tabpanel" id="panel-${tab.id}" aria-labelledby="tab-${tab.id}" data-panel="${tab.id}"${index === 0 ? "" : " hidden"}>
            ${codeBlock(tab.code, tab.language)}
          </div>`
    )
    .join("\n          ");
  return `<div class="code-tabs ${className}" data-tabs>
          <div class="tab-bar" role="tablist" aria-label="${escapeHtml(label)}">
            ${buttons}
          </div>
          ${panels}
        </div>`;
}

/** The glue behind the playground's feature, in each language a project may write it in. */
function playgroundSources(project) {
  const steps = project.example.steps;
  return [
    { id: "pg-src-java", label: "Java", language: "java", code: steps.java },
    { id: "pg-src-kotlin", label: "Kotlin", language: "kotlin", code: steps.kotlin },
    { id: "pg-src-groovy", label: "Groovy", language: "groovy", code: steps.groovy },
    { id: "pg-src-cucumber", label: "Cucumber", language: "java", code: steps.cucumber },
    { id: "pg-src-tags", label: "Owner & Retry", language: "java", code: `${project.example.owner}\n\n${project.example.retry}` },
    { id: "pg-src-gradle", label: "build.gradle.kts", language: "kotlin", code: project.quickStart.gradleStandalone }
  ];
}

function renderPlaygroundSources(project) {
  const sources = playgroundSources(project);
  const buttons = sources.map(
    (src, index) =>
      `<button class="tab-btn${index === 0 ? " is-active" : ""}" type="button" role="tab" id="tab-${src.id}" aria-controls="panel-${src.id}" aria-selected="${index === 0}" tabindex="${index === 0 ? 0 : -1}" data-tab="${src.id}">${escapeHtml(src.label)}</button>`
  ).join("\n              ");
  const panels = sources.map(
    (src, index) =>
      `<div class="tab-panel${index === 0 ? " is-active" : ""}" role="tabpanel" id="panel-${src.id}" aria-labelledby="tab-${src.id}" data-panel="${src.id}"${index === 0 ? "" : " hidden"}>
              ${codeBlock(src.code, src.language)}
            </div>`
  ).join("\n            ");
  return `<details class="pg-sources">
          <summary>The glue behind this feature</summary>
          <div data-tabs>
            <div class="tab-bar pg-source-tabs" role="tablist" aria-label="Glue source language">
              ${buttons}
            </div>
            ${panels}
          </div>
        </details>`;
}

// ------------------------------------------------------------------------------------------------
// Pages
// ------------------------------------------------------------------------------------------------

export function renderHomePage(project) {
  const site = project.site;

  const pitch = project.pitch;
  const pillars = pitch.pillars
    .map(
      (p) => `<article class="card highlight">
            <h3>${escapeHtml(p.title)}</h3>
            <p>${inline(p.text)}</p>
          </article>`
    )
    .join("\n          ");
  const worksWith = pitch.worksWith.map((item) => `<li>${escapeHtml(item)}</li>`).join("");

  const docs = project.docs
    .filter((doc) => !doc.repoPath.includes("agent-instructions"))
    .map((doc) => {
      const external = doc.siteHref.startsWith("http");
      return `<a class="card doc-card" href="${escapeHtml(doc.siteHref)}"${external ? ' target="_blank" rel="noopener noreferrer"' : ""}>
            <h3>${escapeHtml(doc.title)}${external ? ' <span class="external" aria-label="(opens GitHub)">↗</span>' : ""}</h3>
            <p>${escapeHtml(doc.summary)}</p>
          </a>`;
    })
    .join("\n          ");

  const example = codeTabs({
    label: "Example files",
    className: "code-window",
    tabs: site.example.map((file) => ({ id: `example-${file.id}`, label: file.file, code: file.code, language: file.language }))
  });

  const gradleSetup = (buildFile) => `${project.quickStart.gradleMavenLocal}\n\n// build.gradle.kts\n${buildFile}`;
  const install = codeTabs({
    label: "Build tool",
    tabs: [
      { id: "install-gradle", label: "Gradle", code: gradleSetup(project.quickStart.gradleStandalone), language: "kotlin" },
      { id: "install-maven", label: "Maven", code: project.quickStart.mavenStandalone, language: "xml" },
      { id: "install-spring", label: "Spring Boot", code: gradleSetup(project.quickStart.gradleSpringBoot), language: "kotlin" },
      { id: "install-micronaut", label: "Micronaut", code: gradleSetup(project.quickStart.gradleMicronaut), language: "kotlin" }
    ]
  });

  const bodyHtml = `
    <section class="hero">
      <div class="container hero-grid">
        <div class="hero-copy">
          <p class="status-banner" role="note"><strong>${escapeHtml(project.status.title)}.</strong> ${escapeHtml(project.status.text)}</p>
          <h1>${escapeHtml(site.headline)}</h1>
          <p class="lead">${escapeHtml(site.lead)}</p>
          <div class="actions">
            <a class="btn btn-primary" href="#get-started">Get started</a>
            <a class="btn btn-secondary" href="#playground">Try it in your browser</a>
          </div>
          <ul class="works-with" aria-label="Works with">${worksWith}</ul>
        </div>
        <div class="hero-example" id="example">
          ${example}
        </div>
      </div>
    </section>

    <section id="why" class="section">
      <div class="container">
        <div class="pitch">
          <h2 class="section-title">Specs that can't quietly go stale</h2>
          <p class="section-lead">${escapeHtml(pitch.problem)}</p>
          <p class="section-lead">${escapeHtml(pitch.answer)}</p>
        </div>
        <div class="highlight-grid pillar-grid">
          ${pillars}
        </div>
        <p class="closing">${escapeHtml(pitch.closing)}</p>
      </div>
    </section>

    <section id="get-started" class="section section-alt">
      <div class="container">
        <h2 class="section-title">Get started</h2>
        <p class="section-lead">Seven steps from source to a governed spec that runs, with your AI assistant in the loop. Java ${escapeHtml(project.javaVersion)}+. Coming from Cucumber? <a href="cucumber-migration.html">Your glue runs as is</a>.</p>
        <ol class="steps">
          <li>
            <h3>Build and publish locally</h3>
            <p>PickleFlow isn't published to Maven Central or the Gradle Plugin Portal yet. Until the first alpha, clone the repo and publish <code>${escapeHtml(project.version)}</code> to your local Maven repository (<code>~/.m2/repository</code>). No Node.js or GPG keys needed:</p>
            ${codeBlock(project.quickStart.publishLocal, "text")}
          </li>
          <li>
            <h3>Add PickleFlow</h3>
            <p>Pick your build tool. Gradle tabs include <code>mavenLocal()</code> until the first release; Maven reads <code>~/.m2/repository</code> automatically.</p>
            ${install}
          </li>
          <li>
            <h3>Write the spec</h3>
            <p>Save <a href="#example" data-open-tab="example-feature">checking-out.feature</a> in <code>src/test/resources/features</code>. It's plain sentences in the words your team already uses, so product people, engineers and testers can all review it.</p>
          </li>
          <li>
            <h3>Wire the steps to your code</h3>
            <p>Each step is an annotated method, like <a href="#example" data-open-tab="example-steps">CheckoutSteps.java</a>: <code>{int}</code>, <code>{string}</code> and <code>{bigdecimal}</code> turn the matching words into arguments. The <a href="#playground">playground</a> shows the same steps in Kotlin, Groovy and unchanged Cucumber glue.</p>
          </li>
          <li>
            <h3>Govern with typed tags</h3>
            <p>Tags are annotations your platform team defines once. <a href="#example" data-open-tab="example-owner">Owner.java</a> makes <code>@Owner(team)</code> required on every feature: leave it out, or misspell an attribute, and the IntelliJ plugin and <code>pickleflow validate</code> report it. <a href="#example" data-open-tab="example-tag">Retry.java</a> shows a tag that changes how a scenario runs.</p>
          </li>
          <li>
            <h3>Run</h3>
            ${codeTabs({
              label: "Run with",
              tabs: [
                { id: "run-gradle", label: "Gradle", code: site.run, language: "text" },
                { id: "run-maven", label: "Maven", code: "mvn test", language: "text" }
              ]
            })}
            <p>Each scenario is a JUnit test. To run only some of them, put a query in <code>src/test/resources/junit-platform.properties</code>:</p>
            ${codeBlock(`pickleflow.query=${project.example.query}`, "text")}
          </li>
          <li>
            <h3>Connect your AI assistant</h3>
            <p>The <code>pickleflow</code> command line serves your project to AI assistants as an MCP server. It needs Java ${escapeHtml(project.javaVersion)}+. Each GitHub release will carry it as a zip to unzip and put on your <code>PATH</code>; until the first release, build it from the clone you made in step 1:</p>
            ${codeBlock(project.quickStart.cliBuild, "text")}
            <p>Add <code>tools/cli/build/install/pickleflow-cli/bin</code> to your <code>PATH</code> (or pass the full path to <code>pickleflow</code>), then register it pointing <code>-C</code> at your project:</p>
            ${codeTabs({
              label: "MCP client",
              tabs: [
                { id: "mcp-claude-code", label: "Claude Code", code: project.quickStart.mcpClaudeCode, language: "text" },
                { id: "mcp-json", label: "JSON config", code: project.quickStart.mcpConfig, language: "text" }
              ]
            })}
            <p>It sees your feature files, and the steps and tags of your last build.</p>
          </li>
        </ol>
      </div>
    </section>

    <section id="playground" class="section">
      <div class="container">
        <h2 class="section-title">Try it in your browser</h2>
        <p class="section-lead">The real parser, in WebAssembly. Type <code>@</code> to complete a tag, or hover one.</p>
        <div class="card playground">
          <div class="pg-toolbar">
            <button id="pgFormatBtn" class="btn btn-secondary btn-sm" type="button" title="Format (Shift+Alt+F)" data-mac-title="Format (Shift+Option+F)">Format</button>
            <label class="switch"><input type="checkbox" id="pgStrictTags" /> <span>Strict tags</span></label>
            <label class="pg-query"><span>Query</span><input id="pgQueryInput" type="text" value="${escapeHtml(project.example.query)}" spellcheck="false" autocomplete="off" /></label>
            <span id="pgStatus" class="pg-status" role="status">Loading…</span>
          </div>
          <div class="pg-grid">
            <div class="pg-pane pg-main">
              <div class="pg-file">
                <label class="pg-file-name" for="pgSourceInput">checking-out.feature</label>
                <span id="pgPosition" class="pg-position" aria-live="off"></span>
              </div>
              <textarea id="pgSourceInput" class="pg-fallback" spellcheck="false" autocomplete="off">${escapeHtml(project.example.feature)}</textarea>
              <p class="pg-keys"><span><kbd>Ctrl</kbd>+<kbd>Space</kbd> complete</span> · <span><kbd>Tab</kbd> next table cell</span> · <span><kbd>Shift</kbd>+<kbd data-mac="Option">Alt</kbd>+<kbd>F</kbd> format</span> · <span><kbd data-mac="Cmd">Ctrl</kbd>+<kbd>.</kbd> quick fix</span> · <span><kbd>F8</kbd> next problem</span></p>
            </div>
            <div class="pg-pane pg-side" data-tabs>
              <div class="tab-bar pg-tabs" role="tablist" aria-label="Analysis">
                <button class="tab-btn is-active" type="button" role="tab" id="tab-pg-problems" aria-controls="panel-pg-problems" aria-selected="true" tabindex="0" data-tab="pg-problems">Problems <span id="pgProblemCount" class="count">0</span></button>
                <button class="tab-btn" type="button" role="tab" id="tab-pg-query" aria-controls="panel-pg-query" aria-selected="false" tabindex="-1" data-tab="pg-query">Query matches <span id="pgQueryCount" class="count">0</span></button>
                <button class="tab-btn" type="button" role="tab" id="tab-pg-reports" aria-controls="panel-pg-reports" aria-selected="false" tabindex="-1" data-tab="pg-reports">Reports</button>
              </div>
              <div class="tab-panel is-active" role="tabpanel" id="panel-pg-problems" aria-labelledby="tab-pg-problems" data-panel="pg-problems">
                <ul id="pgDiagList" class="pg-list"><li class="pg-empty">Loading the parser…</li></ul>
              </div>
              <div class="tab-panel" role="tabpanel" id="panel-pg-query" aria-labelledby="tab-pg-query" data-panel="pg-query" hidden>
                <ul id="pgQueryList" class="pg-list"></ul>
              </div>
              <div class="tab-panel" role="tabpanel" id="panel-pg-reports" aria-labelledby="tab-pg-reports" data-panel="pg-reports" hidden>
                <div class="pg-report-controls">
                  <label><span>Report</span>
                    <select id="pgReportKind">
                      <option value="console">Console</option>
                      <option value="junit-xml">JUnit XML</option>
                      <option value="results">Results (JSON)</option>
                      <option value="events">Events (JSON)</option>
                      <option value="teamcity">TeamCity</option>
                      <option value="teamcity-tree">TeamCity, IDE tree</option>
                      <option value="cucumber-json">Cucumber JSON</option>
                    </select>
                  </label>
                  <label><span>Run</span>
                    <select id="pgReportOutcome">
                      <option value="pass">Every step passes</option>
                      <option value="flaky">First attempts fail</option>
                      <option value="fail" selected>Last steps fail</option>
                    </select>
                  </label>
                </div>
                <pre id="pgReportOutput" class="pg-report" tabindex="0" aria-label="Report">Open this tab to load the reports.</pre>
                <p class="pg-report-note">A simulated run of this feature, written by the reports PickleFlow's runner writes, in WebAssembly. A <code>@Retry</code> scenario runs again after a failed attempt.</p>
              </div>
            </div>
          </div>
          ${renderPlaygroundSources(project)}
        </div>
      </div>
    </section>

    <section id="docs" class="section section-alt">
      <div class="container">
        <h2 class="section-title">Documentation</h2>
        <div class="doc-grid">
          ${docs}
        </div>
      </div>
    </section>
  `;

  return renderLayout({
    title: `${project.name}: ${project.tagline.replace(/\.$/, "")}`,
    description: project.description,
    activePage: "home",
    project,
    bodyHtml
  });
}

/** Drops a contents list written at the top of a document: the page's sidebar lists the sections. */
function withoutLeadingContents(html) {
  const firstHeading = html.search(/<h2[\s>]/);
  if (firstHeading < 0) return html;
  const head = html.slice(0, firstHeading).replace(/<ul>(?:\s*<li><a href="#[^"]+">[\s\S]*?<\/a><\/li>)+\s*<\/ul>/, "");
  return head + html.slice(firstHeading);
}

export function renderDocsPage(project, { title, html, toc, eyebrow = "Documentation", activePage = "docs" }) {
  const tocItems = toc
    .filter((item) => item.level === 2)
    .map((item) => `<a href="#${escapeHtml(item.id)}">${escapeHtml(item.text)}</a>`)
    .join("\n            ");

  const bodyHtml = `
    <div class="container docs-layout">
      <aside class="docs-sidebar" aria-label="On this page">
        <p class="docs-eyebrow">${escapeHtml(eyebrow)}</p>
        <nav class="docs-toc" data-toc>
          ${tocItems}
        </nav>
      </aside>
      <article class="docs-article markdown-body">
        ${highlightBlocks(withoutLeadingContents(html))}
      </article>
    </div>
  `;

  return renderLayout({
    title: `${title}: ${project.name}`,
    description: `${title} documentation for ${project.name}.`,
    activePage,
    project,
    bodyHtml
  });
}
