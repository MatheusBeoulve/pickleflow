import { escapeHtml } from "./markdown.mjs";

const GITHUB_ICON = `<svg viewBox="0 0 16 16" width="18" height="18" aria-hidden="true" fill="currentColor"><path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0016 8c0-4.42-3.58-8-8-8z"/></svg>`;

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

export function highlightCode(code, language) {
  if (language === "gherkin") return highlightGherkin(code);
  if (language === "java") return tokenize(code, JAVA_RULES);
  if (language === "kotlin") return tokenize(code, KOTLIN_RULES);
  if (language === "groovy") return tokenize(code, GROOVY_RULES);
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
    <button class="nav-toggle" type="button" aria-expanded="false" aria-controls="primary-nav" aria-label="Open menu">
      <span></span><span></span><span></span>
    </button>
    <nav id="primary-nav" class="nav-links" aria-label="Primary">
      ${navLink("index.html#get-started", "Get started", false)}
      ${navLink("index.html#frameworks", "Frameworks", false)}
      ${navLink("index.html#playground", "Playground", false)}
      ${navLink("extended-gherkin.html", "Extended Gherkin", activePage === "extended-gherkin")}
      ${navLink("cucumber-migration.html", "From Cucumber", activePage === "cucumber-migration")}
      <a class="nav-github" href="${escapeHtml(project.repoUrl)}" target="_blank" rel="noopener noreferrer">${GITHUB_ICON}<span>GitHub</span></a>
    </nav>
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
  <meta name="theme-color" content="#4B0096" />
  <meta name="color-scheme" content="light dark" />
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

const PLAYGROUND_SOURCE = `# extended: true
@Owner("payments-team")
Feature: Checkout by card

  @smoke @Retry(maxAttempts = 3)
  @Severity(HIGH)
  Scenario Outline: Pay with <method>
    Given a cart for "guest" using <method>
      | sku | qty |
      | A|1|
    When the order is submitted
    Then the order succeeds

    Examples:
      | method |
      | card |`;

const PLAYGROUND_SOURCES = [
  {
    id: "pg-src-java",
    label: "Java",
    file: "CheckoutSteps.java",
    language: "java",
    sourceLocation: "checkout/CheckoutSteps.java:18:1",
    context: "Package-private methods and @Meta tag annotations work with zero reflection. Jandex reads compiled .class files directly and ASM emits CheckoutSteps__PickleFlow.class.",
    code: `package checkout;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.glue.annotation.api.*;
import io.pickleflow.indexer.api.PolicyBy;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Meta(targets = {MetaTarget.SCENARIO})
@PolicyBy(RetryPolicy.class)
@Retention(RetentionPolicy.RUNTIME)
@interface Retry {
    int maxAttempts() default 2;
}

class CheckoutSteps {
    @Given("a cart for {string} using {word}")
    void cart(String customer, String method, DataTable items) {
        // items is aligned and validated alongside the feature file
    }

    @When("the order is submitted")
    void submit() { /* ... */ }

    @Then("the order succeeds")
    void succeeds() { /* ... */ }
}`
  },
  {
    id: "pg-src-kotlin",
    label: "Kotlin",
    file: "CheckoutSteps.kt",
    language: "kotlin",
    sourceLocation: "checkout/CheckoutSteps.kt:13:1",
    context: "No kapt required. PickleFlow indexes Kotlin bytecode directly via Jandex, ignores synthetic $default methods automatically, and emits exact .kt file/line locations via ASM.",
    code: `package checkout

import io.pickleflow.gherkin.model.DataTable
import io.pickleflow.gherkin.model.tag.Meta
import io.pickleflow.gherkin.model.tag.MetaTarget
import io.pickleflow.glue.annotation.api.*

enum class SeverityLevel { LOW, MEDIUM, HIGH, CRITICAL }

@Meta(targets = [MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO])
annotation class Severity(val value: SeverityLevel = SeverityLevel.MEDIUM)

class CheckoutSteps {
    @Given("a cart for {string} using {word}")
    fun cart(customer: String, method: String, items: DataTable) {
        val rows = items.asMaps()
    }

    @When("the order is submitted")
    fun submit() = Unit

    @Then("the order succeeds")
    fun succeeds() = Unit
}`
  },
  {
    id: "pg-src-groovy",
    label: "Groovy",
    file: "CheckoutSteps.groovy",
    language: "groovy",
    sourceLocation: "checkout/CheckoutSteps.groovy:11:1",
    context: "Works out of the box on Groovy 4 bytecode. GroovyObject and metaclass synthetic methods are filtered automatically while typed or def steps and closures run cleanly.",
    code: `package checkout

import io.pickleflow.gherkin.model.DataTable
import io.pickleflow.glue.annotation.api.*

class CheckoutSteps {
    @DataTableType
    List<Map<String, String>> toItems(DataTable table) {
        table.asMaps().collect { row -> [sku: row['sku'], qty: row['qty']] }
    }

    @Given('a cart for {string} using {word}')
    void cart(String customer, String method, List<Map<String, String>> items) {
        assert customer && method && items.size() > 0
    }

    @When('the order is submitted')
    void submit() { /* ... */ }

    @Then('the order succeeds')
    void succeeds() { /* ... */ }
}`
  },
  {
    id: "pg-src-cucumber",
    label: "Cucumber SPI",
    file: "CucumberCheckoutSteps.java",
    language: "java",
    sourceLocation: "checkout/CucumberCheckoutSteps.java:10:1",
    context: "Existing io.cucumber.java annotations are discovered via the BytecodeGlueSource ServiceLoader SPI across Java, Kotlin, and Groovy—reusing CucumberAdapters with zero APT.",
    code: `package checkout;

import io.cucumber.datatable.DataTable;
import io.cucumber.java.Before;
import io.cucumber.java.Scenario;
import io.cucumber.java.en.*;

public class CucumberCheckoutSteps {
    @Before("@smoke")
    public void setup(Scenario scenario) { /* ... */ }

    @Given("a cart for {string} using {word}")
    public void cart(String customer, String method, DataTable items) {
        // Adapted automatically via CucumberAdapters
    }

    @When("the order is submitted")
    public void submit() { /* ... */ }

    @Then("the order succeeds")
    public void succeeds() { /* ... */ }
}`
  },
  {
    id: "pg-src-gradle",
    label: "build.gradle.kts",
    file: "build.gradle.kts",
    language: "kotlin",
    sourceLocation: "META-INF/jandex.idx + META-INF/pickleflow/*.json",
    context: "Same single Gradle setup for Java, Kotlin, Groovy, or mixed modules: zero annotationProcessor, zero kapt, cacheable indexing, and 4x–7x lower overhead than javac APT.",
    code: `plugins {
    kotlin("jvm") version "2.4.0"
    groovy
    id("pickleflow.index")
}

dependencies {
    testImplementation(platform("io.github.matheusbeoulve.pickleflow:pickleflow-bom:${"$"}{version}"))
    testImplementation("io.github.matheusbeoulve.pickleflow:pickleflow-starter-standalone")
    testImplementation("org.apache.groovy:groovy:4.0.32")
}

// Emits META-INF/jandex.idx, vocabulary.json, bindings.json,
// diagnostics.json, and ASM bridge/specification classes.
pickleflowIndex {
    verifyJunitXmlReport.set(true)
}`
  }
];

function renderPlaygroundSources() {
  const buttons = PLAYGROUND_SOURCES.map(
    (src, index) =>
      `<button class="tab-btn${index === 0 ? " is-active" : ""}" type="button" role="tab" id="tab-${src.id}" aria-controls="panel-${src.id}" aria-selected="${index === 0}" tabindex="${index === 0 ? 0 : -1}" data-tab="${src.id}">${escapeHtml(src.label)}</button>`
  ).join("\n              ");
  const panels = PLAYGROUND_SOURCES.map(
    (src, index) =>
      `<div class="tab-panel${index === 0 ? " is-active" : ""}" role="tabpanel" id="panel-${src.id}" aria-labelledby="tab-${src.id}" data-panel="${src.id}"${index === 0 ? "" : " hidden"}>
              <div class="pg-source-meta">
                <span class="pg-source-file">${escapeHtml(src.file)}</span>
                <code class="pg-source-loc">${escapeHtml(src.sourceLocation)}</code>
              </div>
              <p class="pg-source-context">${escapeHtml(src.context)}</p>
              ${codeBlock(src.code, src.language)}
            </div>`
  ).join("\n            ");
  return `<div class="pg-sources" data-tabs>
          <div class="pg-sources-head">
            <div>
              <h3>Matching glue &amp; tag sources</h3>
              <p>See how this same <code>checkout.feature</code> binds to compiled bytecode in Java, Kotlin, Groovy, or Cucumber—with no APT or <code>kapt</code>.</p>
            </div>
            <span class="pg-badge">Jandex + ASM</span>
          </div>
          <div class="tab-bar pg-source-tabs" role="tablist" aria-label="Glue source language">
            ${buttons}
          </div>
          ${panels}
        </div>`;
}

// ------------------------------------------------------------------------------------------------
// Pages
// ------------------------------------------------------------------------------------------------

export function renderHomePage(project) {
  const site = project.site;

  const facts = site.facts.map((fact) => `<li>${escapeHtml(fact)}</li>`).join("");

  const highlights = site.highlights
    .map(
      (h) => `<article class="card highlight">
            <h3>${escapeHtml(h.title)}</h3>
            <p>${inline(h.text)}</p>
          </article>`
    )
    .join("\n          ");

  const docs = project.docs
    .filter((doc) => !doc.repoPath.includes("agent-instructions"))
    .map((doc) => {
      const external = doc.siteHref.startsWith("http");
      return `<a class="card doc-card" href="${escapeHtml(doc.siteHref)}"${external ? ' target="_blank" rel="noopener noreferrer"' : ""}>
            <h3>${escapeHtml(doc.title)}${external ? ' <span class="external" aria-label="(opens GitHub)">↗</span>' : ""}</h3>
            <p>${escapeHtml(doc.description)}</p>
          </a>`;
    })
    .join("\n          ");

  const example = codeTabs({
    label: "Example files",
    className: "code-window",
    tabs: site.example.map((file) => ({ id: `example-${file.id}`, label: file.file, code: file.code, language: file.language }))
  });

  const install = codeTabs({
    label: "Build tool",
    tabs: [
      { id: "install-gradle", label: "Gradle", code: project.quickStart.gradleStandalone, language: "text" },
      { id: "install-maven", label: "Maven", code: project.quickStart.mavenStandalone, language: "text" },
      { id: "install-spring", label: "Spring Boot", code: project.quickStart.gradleSpringBoot, language: "text" },
      { id: "install-spring-test", label: "Spring Boot Test", code: project.quickStart.gradleSpringBootTest, language: "text" },
      { id: "install-micronaut", label: "Micronaut", code: project.quickStart.gradleMicronaut, language: "text" }
    ]
  });

  const frameworks = codeTabs({
    label: "Framework integration",
    className: "code-window",
    tabs: [
      { id: "fw-spring-test", label: "Spring Boot Test", code: project.quickStart.springTestConfiguredByExample, language: "java" },
      { id: "fw-micronaut", label: "Micronaut", code: project.quickStart.micronautConfiguredByExample, language: "java" }
    ]
  });

  const bodyHtml = `
    <section class="hero">
      <div class="container hero-grid">
        <div class="hero-copy">
          <ul class="hero-facts" aria-label="At a glance">${facts}</ul>
          <h1>${escapeHtml(site.headline)}</h1>
          <p class="lead">${escapeHtml(site.lead)}</p>
          <div class="actions">
            <a class="btn btn-primary" href="#get-started">Get started</a>
            <a class="btn btn-secondary" href="#playground">Try it in your browser</a>
          </div>
        </div>
        <div class="hero-example">
          ${example}
        </div>
      </div>
    </section>

    <section id="why" class="section">
      <div class="container">
        <h2 class="section-title">Why ${escapeHtml(project.name)}</h2>
        <div class="highlight-grid">
          ${highlights}
        </div>
      </div>
    </section>

    <section id="get-started" class="section section-alt">
      <div class="container">
        <h2 class="section-title">Get started</h2>
        <p class="section-lead">Every artifact is versioned by <code>pickleflow-bom</code>. You need Java ${escapeHtml(project.javaVersion)} or newer.</p>
        <ol class="steps">
          <li>
            <h3>Add the dependencies</h3>
            ${install}
          </li>
          <li>
            <h3>Write features and glue</h3>
            <p>Put your <code>.feature</code> files under <code>src/test/resources</code> and annotate step methods with <code>@Given</code>, <code>@When</code> and <code>@Then</code>, as in the example above. The build checks them against each other.</p>
            <p class="note">Coming from Cucumber-JVM? Your <code>cucumber-java</code> glue can run as it is: <a href="cucumber-migration.html">read the migration guide</a>.</p>
          </li>
          <li>
            <h3>Run them</h3>
            ${codeBlock(site.run, "text")}
            <p>Each scenario is a JUnit test, so your IDE and CI show it like any other test.</p>
          </li>
        </ol>
      </div>
    </section>

    <section id="frameworks" class="section">
      <div class="container">
        <h2 class="section-title">Scoped framework contexts</h2>
        <p class="section-lead">Attach a <code>@ConfiguredBy</code> tag to any feature, rule, or scenario to replace its active <code>Lifetime</code> and delegate straight to Spring Boot Test or Micronaut—with reference-counted leases so parallel scenarios and <code>@DirtiesContext</code> stay safe.</p>
        <div class="frameworks-example">
          ${frameworks}
        </div>
      </div>
    </section>

    <section id="playground" class="section section-alt">
      <div class="container">
        <h2 class="section-title">Try it in your browser</h2>
        <p class="section-lead">This is ${escapeHtml(project.name)}'s own parser, compiled to WebAssembly, behind a real editor. Type <code>@</code> for tag completion, hover a tag for its documentation, or change <code>HIGH</code> to <code>URGENT</code> and use the quick fix.</p>
        <div class="card playground">
          <div class="pg-toolbar">
            <button id="pgFormatBtn" class="btn btn-secondary btn-sm" type="button" title="Format (Shift+Alt+F)" data-mac-title="Format (Shift+Option+F)">Format</button>
            <label class="switch"><input type="checkbox" id="pgStrictTags" /> <span>Strict tags</span></label>
            <label class="pg-query"><span>Query</span><input id="pgQueryInput" type="text" value="@smoke and @Retry(maxAttempts &gt;= 2)" spellcheck="false" autocomplete="off" /></label>
            <span id="pgStatus" class="pg-status" role="status">Loading…</span>
          </div>
          <div class="pg-grid">
            <div class="pg-pane pg-main">
              <div class="pg-file">
                <label class="pg-file-name" for="pgSourceInput">checkout.feature</label>
                <span id="pgPosition" class="pg-position" aria-live="off"></span>
              </div>
              <textarea id="pgSourceInput" class="pg-fallback" spellcheck="false" autocomplete="off">${escapeHtml(PLAYGROUND_SOURCE)}</textarea>
              <p class="pg-keys"><span><kbd>Ctrl</kbd>+<kbd>Space</kbd> complete</span> · <span><kbd>Tab</kbd> next table cell</span> · <span><kbd>Shift</kbd>+<kbd data-mac="Option">Alt</kbd>+<kbd>F</kbd> format</span> · <span><kbd data-mac="Cmd">Ctrl</kbd>+<kbd>.</kbd> quick fix</span> · <span><kbd>F8</kbd> next problem</span></p>
            </div>
            <div class="pg-pane pg-side" data-tabs>
              <div class="tab-bar pg-tabs" role="tablist" aria-label="Analysis">
                <button class="tab-btn is-active" type="button" role="tab" id="tab-pg-problems" aria-controls="panel-pg-problems" aria-selected="true" tabindex="0" data-tab="pg-problems">Problems <span id="pgProblemCount" class="count">0</span></button>
                <button class="tab-btn" type="button" role="tab" id="tab-pg-query" aria-controls="panel-pg-query" aria-selected="false" tabindex="-1" data-tab="pg-query">Query matches <span id="pgQueryCount" class="count">0</span></button>
              </div>
              <div class="tab-panel is-active" role="tabpanel" id="panel-pg-problems" aria-labelledby="tab-pg-problems" data-panel="pg-problems">
                <ul id="pgDiagList" class="pg-list"><li class="pg-empty">Loading the parser…</li></ul>
              </div>
              <div class="tab-panel" role="tabpanel" id="panel-pg-query" aria-labelledby="tab-pg-query" data-panel="pg-query" hidden>
                <ul id="pgQueryList" class="pg-list"></ul>
              </div>
            </div>
          </div>
          ${renderPlaygroundSources()}
        </div>
      </div>
    </section>

    <section id="docs" class="section">
      <div class="container">
        <h2 class="section-title">Documentation</h2>
        <div class="doc-grid">
          ${docs}
        </div>
      </div>
    </section>
  `;

  return renderLayout({
    title: `${project.name}: Gherkin for Java, checked as you compile`,
    description: site.lead,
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
