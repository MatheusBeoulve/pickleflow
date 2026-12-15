import { escapeHtml } from "./markdown.mjs";

function renderNav(activePage) {
  return `<header class="site-header">
  <div class="container nav-inner">
    <a class="brand" href="index.html" aria-label="PickleFlow home">
      <img src="assets/logo-icon.svg" alt="" width="34" height="34" />
      <span class="brand-text"><strong>Pickle</strong><span>Flow</span></span>
    </a>
    <button class="nav-toggle" type="button" aria-expanded="false" aria-controls="primary-nav" aria-label="Toggle navigation">
      <span></span><span></span><span></span>
    </button>
    <nav id="primary-nav" class="nav-links" aria-label="Primary">
      <a href="index.html#features"${activePage === "home" ? ' aria-current="page"' : ""}>Features</a>
      <a href="index.html#playground">Playground</a>
      <a href="index.html#quickstart">Quick Start</a>
      <a href="index.html#modules">Modules</a>
      <a href="index.html#ci">CI &amp; Quality</a>
      <a href="extended-gherkin.html"${activePage === "extended-gherkin" ? ' class="is-active" aria-current="page"' : ""}>Extended Gherkin</a>
      <a class="nav-cta" href="https://github.com/MatheusBeoulve/pickleflow" target="_blank" rel="noopener noreferrer">GitHub</a>
    </nav>
  </div>
</header>`;
}

function renderFooter(project) {
  return `<footer class="site-footer">
  <div class="container footer-inner">
    <div class="footer-brand">
      <img src="assets/logo-icon.svg" alt="" width="28" height="28" />
      <div>
        <strong>${escapeHtml(project.name)}</strong>
        <p>${escapeHtml(project.licenseName)} · Java ${escapeHtml(project.javaVersion)}+ · Version ${escapeHtml(project.version)}</p>
      </div>
    </div>
    <div class="footer-links">
      <a href="extended-gherkin.html">Extended Gherkin Spec</a>
      <a href="cucumber-migration.html">Cucumber-JVM Migration</a>
      <a href="${escapeHtml(project.repoUrl)}" target="_blank" rel="noopener noreferrer">Repository</a>
      <a href="${escapeHtml(project.ciWorkflowUrl)}" target="_blank" rel="noopener noreferrer">CI Pipeline</a>
      <a href="${escapeHtml(project.palette.source)}" target="_blank" rel="noopener noreferrer">Frosted Aura Palette</a>
    </div>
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
  <meta name="theme-color" content="#5C7E8F" />
  <link rel="icon" type="image/svg+xml" href="assets/favicon.svg" />
  <link rel="stylesheet" href="styles.css" />
</head>
<body>
  <div class="aura-backdrop" aria-hidden="true">
    <div class="aura-orb aura-orb-1"></div>
    <div class="aura-orb aura-orb-2"></div>
    <div class="aura-orb aura-orb-3"></div>
  </div>
  ${renderNav(activePage)}
  <main>
    ${bodyHtml}
  </main>
  ${renderFooter(project)}
  <script type="module" src="app.js"></script>
</body>
</html>
`;
}

export function renderHomePage(project) {
  const heroBadges = project.badges
    .map((b) => {
      const href = b.siteUrl ?? b.linkUrl;
      return `<a class="pill-badge" href="${escapeHtml(href)}"${
        href.startsWith("http") ? ' target="_blank" rel="noopener noreferrer"' : ""
      }>${escapeHtml(b.label)}</a>`;
    })
    .join("\n          ");

  const featureCards = project.features
    .map(
      (f) => `<article class="glass-card feature-card">
          <span class="chip">${escapeHtml(f.badge)}</span>
          <h3>${escapeHtml(f.title)}</h3>
          <p>${escapeHtml(f.summary)}</p>
        </article>`
    )
    .join("\n        ");

  const moduleGroupCards = project.moduleGroups
    .map((group) => {
      const rows = group.modules
        .map(
          (m) => `<tr>
                <td><code>${escapeHtml(m.artifact)}</code></td>
                <td><code>${escapeHtml(m.path)}/</code></td>
                <td>${escapeHtml(m.role)}</td>
              </tr>`
        )
        .join("\n              ");
      return `<article class="glass-card module-group">
          <div class="module-group-header">
            <h3>${escapeHtml(group.name)}</h3>
            <p>${escapeHtml(group.description)}</p>
          </div>
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Artifact</th>
                  <th>Path</th>
                  <th>Responsibility</th>
                </tr>
              </thead>
              <tbody>
                ${rows}
              </tbody>
            </table>
          </div>
        </article>`;
    })
    .join("\n        ");

  const ciCards = project.ci.jobs
    .map(
      (job) => `<article class="glass-card ci-card">
          <div class="ci-card-top">
            <span class="status-dot" aria-hidden="true"></span>
            <span class="ci-env">${escapeHtml(job.environment)}</span>
          </div>
          <h3>${escapeHtml(job.name)}</h3>
          <p>${escapeHtml(job.summary)}</p>
        </article>`
    )
    .join("\n        ");

  const qualityList = project.ci.qualityStandards
    .map((q) => `<li>${escapeHtml(q)}</li>`)
    .join("\n            ");

  const compatList = project.ci.compatMatrix
    .map((c) => `<li><code>${escapeHtml(c)}</code></li>`)
    .join("\n            ");

  const commandRows = project.commands
    .map(
      (c) => `<div class="command-row">
            <span class="command-label">${escapeHtml(c.title)}</span>
            <div class="code-with-copy">
              <pre class="code-block"><code>${escapeHtml(c.command)}</code></pre>
              <button class="copy-btn" type="button" data-copy="${escapeHtml(c.command)}">Copy</button>
            </div>
          </div>`
    )
    .join("\n          ");

  const bodyHtml = `
    <section class="hero">
      <div class="container hero-grid">
        <div class="hero-copy">
          <div class="badge-row">
            ${heroBadges}
          </div>
          <h1>${escapeHtml(project.name)} <span>for Java</span></h1>
          <p class="hero-lead">${escapeHtml(project.tagline)}</p>
          <p class="hero-desc">${escapeHtml(project.description)}</p>
          <div class="hero-actions">
            <a class="btn btn-primary" href="#quickstart">Get Started</a>
            <a class="btn btn-glass" href="#playground">Try Wasm Playground</a>
            <a class="btn btn-glass" href="extended-gherkin.html">Read Extended Gherkin</a>
          </div>
        </div>
        <div class="hero-visual">
          <div class="glass-card hero-showcase">
            <div class="showcase-logo">
              <img src="assets/logo-horizontal.svg" alt="${escapeHtml(project.name)} for Java" width="380" />
            </div>
            <pre class="code-block hero-snippet"><code>${escapeHtml(project.quickStart.featureExample)}</code></pre>
          </div>
        </div>
      </div>
    </section>

    <section id="features" class="section">
      <div class="container">
        <div class="section-head">
          <span class="eyebrow">Capabilities</span>
          <h2>Readable specifications backed by compile-time precision</h2>
          <p>Keep every existing <code>.feature</code> file intact while unlocking typed schemas, static analysis, and zero-reflection execution.</p>
        </div>
        <div class="feature-grid">
          ${featureCards}
        </div>
      </div>
    </section>

    <section id="playground" class="section">
      <div class="container">
        <div class="section-head">
          <span class="eyebrow">Live WebAssembly GC</span>
          <h2>Extended Gherkin Browser Playground</h2>
          <p>Powered directly by <code>:pickleflow-gherkin-wasm</code> compiled to WebAssembly GC—validate tags, inspect diagnostics, format tables, and run tag queries locally in your browser.</p>
        </div>
        <div class="glass-card playground-card">
          <div class="playground-toolbar">
            <div class="toolbar-actions">
              <button id="pgFormatBtn" class="btn btn-primary btn-sm" type="button">Format Gherkin</button>
              <label class="toggle-check"><input type="checkbox" id="pgStrictTags" /> Strict tags</label>
              <label class="toggle-check"><input type="checkbox" id="pgAllowFlags" checked /> Allow marker flags</label>
            </div>
            <div class="toolbar-query">
              <label for="pgQueryInput">Query</label>
              <input id="pgQueryInput" type="text" value="@smoke and @Retry(maxAttempts &gt;= 2)" spellcheck="false" />
            </div>
            <span id="pgStatus" class="pg-status">Loading pickleflow-gherkin.wasm…</span>
          </div>

          <div class="playground-grid">
            <div class="pg-pane">
              <div class="pg-pane-head">Feature Source</div>
              <textarea id="pgSourceInput" spellcheck="false"># extended: true
@Owner("payments-team")
Feature: Checkout \${flow:card}

  @smoke @Retry(maxAttempts = 3)
  @Severity(HIGH)
  Scenario Outline: Pay with &lt;method&gt;
    Given a cart for "\${user:guest}" using &lt;method&gt;
      | sku | qty |
      | A|1|
    When submitting payload:
      """json
      {"env": "\${env:sandbox}"}
      """
    Then order #{#result} succeeds

    Examples:
      | method |
      | card |</textarea>
            </div>
            <div class="pg-pane">
              <div class="pg-pane-head">Highlighted Tokens</div>
              <pre id="pgHighlightOutput" class="highlight-view"></pre>
            </div>
            <div class="pg-pane">
              <div class="pg-pane-head">Diagnostics &amp; Tag Validation</div>
              <div id="pgDiagList" class="diag-list"></div>
            </div>
            <div class="pg-pane">
              <div class="pg-pane-head">Query Matches &amp; Outline</div>
              <pre id="pgModelOutput" class="model-view"></pre>
            </div>
          </div>
        </div>
      </div>
    </section>

    <section id="quickstart" class="section">
      <div class="container">
        <div class="section-head">
          <span class="eyebrow">Quick Start</span>
          <h2>Start standalone or drop into Spring Boot</h2>
          <p>Align every artifact with <code>${escapeHtml(project.group)}:pickleflow-bom:${escapeHtml(project.version)}</code> on Java ${escapeHtml(project.javaVersion)}+.</p>
        </div>

        <div class="glass-card tabs-card" data-tabs>
          <div class="tab-bar" role="tablist" aria-label="Quick Start setup">
            <button class="tab-btn is-active" type="button" role="tab" aria-selected="true" data-tab="gradle-standalone">Gradle (Standalone)</button>
            <button class="tab-btn" type="button" role="tab" aria-selected="false" data-tab="maven-standalone">Maven (Standalone)</button>
            <button class="tab-btn" type="button" role="tab" aria-selected="false" data-tab="gradle-spring">Gradle (Spring Boot)</button>
            <button class="tab-btn" type="button" role="tab" aria-selected="false" data-tab="java-glue">Java Glue &amp; @Meta</button>
          </div>

          <div class="tab-panel is-active" data-panel="gradle-standalone">
            <div class="code-with-copy">
              <pre class="code-block"><code>${escapeHtml(project.quickStart.gradleStandalone)}</code></pre>
              <button class="copy-btn" type="button" data-copy="${escapeHtml(project.quickStart.gradleStandalone)}">Copy</button>
            </div>
          </div>
          <div class="tab-panel" data-panel="maven-standalone">
            <div class="code-with-copy">
              <pre class="code-block"><code>${escapeHtml(project.quickStart.mavenStandalone)}</code></pre>
              <button class="copy-btn" type="button" data-copy="${escapeHtml(project.quickStart.mavenStandalone)}">Copy</button>
            </div>
          </div>
          <div class="tab-panel" data-panel="gradle-spring">
            <div class="code-with-copy">
              <pre class="code-block"><code>${escapeHtml(project.quickStart.gradleSpringBoot)}</code></pre>
              <button class="copy-btn" type="button" data-copy="${escapeHtml(project.quickStart.gradleSpringBoot)}">Copy</button>
            </div>
          </div>
          <div class="tab-panel" data-panel="java-glue">
            <div class="code-with-copy">
              <pre class="code-block"><code>${escapeHtml(project.quickStart.javaExample)}</code></pre>
              <button class="copy-btn" type="button" data-copy="${escapeHtml(project.quickStart.javaExample)}">Copy</button>
            </div>
          </div>
        </div>
      </div>
    </section>

    <section id="modules" class="section">
      <div class="container">
        <div class="section-head">
          <span class="eyebrow">Modular Architecture</span>
          <h2>Clean SPIs with focused adapters</h2>
          <p>API modules depend only on JSpecify, with JPMS descriptors and compile-time boundary enforcement.</p>
        </div>
        <div class="module-groups">
          ${moduleGroupCards}
        </div>
      </div>
    </section>

    <section id="ci" class="section">
      <div class="container">
        <div class="section-head">
          <span class="eyebrow">Continuous Integration</span>
          <h2>Automated verification across JVM, IDE, and WasmGC</h2>
          <p>Defined in <code>${escapeHtml(project.ci.workflowFile)}</code> for ${escapeHtml(project.ci.triggers.join(", "))}.</p>
        </div>

        <div class="ci-grid">
          ${ciCards}
        </div>

        <div class="ci-details-grid">
          <article class="glass-card">
            <h3>Quality &amp; Architecture Gates</h3>
            <ul class="clean-list">
              ${qualityList}
            </ul>
          </article>
          <article class="glass-card">
            <h3>Cucumber Compatibility Matrix</h3>
            <p class="muted-note">Artifacts are published to Maven Local and verified against upstream <code>cucumber/cucumber-jvm</code> <code>v7.20.1</code> suites:</p>
            <ul class="clean-list">
              ${compatList}
            </ul>
          </article>
        </div>

        <article class="glass-card commands-card">
          <h3>Local Build &amp; Verification Commands</h3>
          <div class="command-list">
            ${commandRows}
          </div>
        </article>
      </div>
    </section>
  `;

  return renderLayout({
    title: `${project.name} — Extended Gherkin & Modular BDD for Java`,
    description: project.tagline,
    activePage: "home",
    project,
    bodyHtml
  });
}

export function renderDocsPage(project, { title, html, toc, eyebrow = "Documentation", activePage = "docs" }) {
  const tocItems = toc
    .filter((item) => item.level === 2)
    .map((item) => `<a href="#${escapeHtml(item.id)}">${escapeHtml(item.text)}</a>`)
    .join("\n            ");

  const bodyHtml = `
    <section class="docs-section">
      <div class="container docs-layout">
        <aside class="docs-sidebar glass-card" aria-label="Table of Contents">
          <div class="docs-sidebar-head">
            <span class="eyebrow">${escapeHtml(eyebrow)}</span>
            <h2>${escapeHtml(title)}</h2>
          </div>
          <nav class="docs-toc">
            ${tocItems}
          </nav>
          <a class="btn btn-glass btn-sm docs-back" href="index.html">Back to Overview</a>
        </aside>
        <article class="docs-article glass-card markdown-body">
          ${html}
        </article>
      </div>
    </section>
  `;

  return renderLayout({
    title: `${title} — ${project.name}`,
    description: `${title} documentation for ${project.name}.`,
    activePage,
    project,
    bodyHtml
  });
}
