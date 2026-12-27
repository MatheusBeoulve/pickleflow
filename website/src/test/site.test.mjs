import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath, pathToFileURL } from "node:url";
import { renderMarkdown } from "../markdown.mjs";
import { createProjectData } from "../data/project.mjs";
import { OUTCOMES, simulateRun } from "../playground/run.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const websiteRoot = path.resolve(__dirname, "../..");
const repoRoot = path.resolve(websiteRoot, "..");

const distDir = path.resolve(process.env.PICKLEFLOW_DIST_DIR || path.join(websiteRoot, "build/dist"));
const generatedReadmePath = path.resolve(
  process.env.PICKLEFLOW_GENERATED_README || path.join(websiteRoot, "build/generated/README.md")
);
const generatedArchitecturePath = path.resolve(
  process.env.PICKLEFLOW_GENERATED_ARCHITECTURE || path.join(websiteRoot, "build/generated/architecture.md")
);
const generatedFrameworksPath = path.resolve(
  process.env.PICKLEFLOW_GENERATED_FRAMEWORKS || path.join(websiteRoot, "build/generated/frameworks.md")
);
const rootReadmePath = path.join(repoRoot, "README.md");
const docsArchitecturePath = path.join(repoRoot, "docs/architecture.md");
const docsFrameworksPath = path.join(repoRoot, "docs/frameworks.md");

test("markdown link hrefs escape ampersands exactly once", () => {
  const { html } = renderMarkdown("[search](https://example.com/search?a=1&b=2)");

  assert.match(html, /href="https:\/\/example\.com\/search\?a=1&amp;b=2"/);
  assert.ok(!html.includes("&amp;amp;"), "href ampersands must not be double escaped");
});

test("static bundle contains all expected site, asset, and wasm files", () => {
  const expectedFiles = [
    "index.html",
    "extended-gherkin.html",
    "cucumber-migration.html",
    "styles.css",
    "app.js",
    "playground.js",
    ".nojekyll",
    "assets/logo-icon.svg",
    "assets/logo-horizontal.svg",
    "assets/favicon.svg",
    "wasm/pickleflow-gherkin.wasm",
    "wasm/pickleflow-gherkin.mjs",
    "wasm/wasm-gc-module-runtime.min.js",
    "wasm/pickleflow-reporting.wasm",
    "wasm/pickleflow-reporting.mjs"
  ];

  for (const rel of expectedFiles) {
    const full = path.join(distDir, rel);
    assert.ok(fs.existsSync(full), `Expected static bundle file missing: ${rel} (${full})`);
    if (rel !== ".nojekyll") {
      assert.ok(fs.statSync(full).size > 0, `Expected non-empty static bundle file: ${rel}`);
    }
  }
  assert.ok(!fs.existsSync(path.join(distDir, "wasm/sample.html")), "sample.html should not be bundled in dist/wasm/");
});

test("styles.css uses Violet Cloud color palette (#6600CC and #4B0096)", () => {
  const css = fs.readFileSync(path.join(distDir, "styles.css"), "utf8");
  assert.match(css, /#6600CC/i, "styles.css should define Violet Cloud #6600CC");
  assert.match(css, /#4B0096/i, "styles.css should define Violet Cloud #4B0096");
});

test("styles.css does not contain removed PLACEHOLDER or EXPRESSION token rules", () => {
  const css = fs.readFileSync(path.join(distDir, "styles.css"), "utf8");
  assert.doesNotMatch(css, /tok-PLACEHOLDER/, "styles.css should not reference tok-PLACEHOLDER");
  assert.doesNotMatch(css, /tok-EXPRESSION/, "styles.css should not reference tok-EXPRESSION");
});

test("local links and internal anchors in generated HTML resolve cleanly", () => {
  for (const page of ["index.html", "extended-gherkin.html", "cucumber-migration.html"]) {
    const html = fs.readFileSync(path.join(distDir, page), "utf8");
    const ids = new Set([...html.matchAll(/\bid="([^"]+)"/g)].map((m) => m[1]));
    const refs = [...html.matchAll(/\b(?:href|src)="([^"]+)"/g)].map((m) => m[1]);

    for (const ref of refs) {
      if (/^(?:https?:|mailto:|data:|javascript:)/i.test(ref)) {
        continue;
      }
      if (ref.startsWith("#")) {
        const targetId = ref.slice(1);
        assert.ok(ids.has(targetId), `${page} links to missing anchor #${targetId}`);
        continue;
      }
      const [filePart] = ref.split("#");
      if (!filePart) continue;
      const resolved = path.join(distDir, filePart);
      assert.ok(fs.existsSync(resolved), `${page} references missing local asset/page: ${ref}`);
    }
  }
});

test("root README.md is synchronized with generated README.md", () => {
  assert.ok(
    fs.existsSync(rootReadmePath),
    "Root README.md is missing. Run `./gradlew :pickleflow-website:syncReadme` to generate it."
  );
  const expected = fs.readFileSync(generatedReadmePath, "utf8");
  const actual = fs.readFileSync(rootReadmePath, "utf8");
  assert.equal(
    actual,
    expected,
    "Root README.md is out of date with generated README.md. Run `./gradlew :pickleflow-website:syncReadme`."
  );
});

test("docs/architecture.md is synchronized with generated architecture.md", () => {
  assert.ok(
    fs.existsSync(docsArchitecturePath),
    "docs/architecture.md is missing. Run `./gradlew :pickleflow-website:syncReadme` to generate it."
  );
  const expected = fs.readFileSync(generatedArchitecturePath, "utf8");
  const actual = fs.readFileSync(docsArchitecturePath, "utf8");
  assert.equal(
    actual,
    expected,
    "docs/architecture.md is out of date with generated architecture.md. Run `./gradlew :pickleflow-website:syncReadme`."
  );

  // Verify every docs/architecture.md#<anchor> link in README.md resolves to a heading slug in docs/architecture.md
  const slugify = (text) => text.toLowerCase().replace(/[^a-z0-9\s-]/g, "").trim().replace(/\s/g, "-");
  const anchors = new Set([...actual.matchAll(/^#{1,6}\s+(.+)$/gm)].map((m) => slugify(m[1])));
  const readme = fs.readFileSync(rootReadmePath, "utf8");
  const links = [...readme.matchAll(/docs\/architecture\.md#([a-z0-9-]+)/g)].map((m) => m[1]);
  assert.ok(links.length > 0, "Expected README.md to link to docs/architecture.md section anchors");
  for (const anchor of links) {
    assert.ok(anchors.has(anchor), `README.md links to missing docs/architecture.md anchor #${anchor}`);
  }
});

test("docs/frameworks.md is synchronized with generated frameworks.md", () => {
  assert.ok(
    fs.existsSync(docsFrameworksPath),
    "docs/frameworks.md is missing. Run `./gradlew :pickleflow-website:syncReadme` to generate it."
  );
  const expected = fs.readFileSync(generatedFrameworksPath, "utf8");
  const actual = fs.readFileSync(docsFrameworksPath, "utf8");
  assert.equal(
    actual,
    expected,
    "docs/frameworks.md is out of date with generated frameworks.md. Run `./gradlew :pickleflow-website:syncReadme`."
  );

  // Verify every docs/frameworks.md#<anchor> link in README.md resolves to a heading slug in docs/frameworks.md
  const slugify = (text) => text.toLowerCase().replace(/[^a-z0-9\s-]/g, "").trim().replace(/\s/g, "-");
  const anchors = new Set([...actual.matchAll(/^#{1,6}\s+(.+)$/gm)].map((m) => slugify(m[1])));
  const readme = fs.readFileSync(rootReadmePath, "utf8");
  const links = [...readme.matchAll(/docs\/frameworks\.md#([a-z0-9-]+)/g)].map((m) => m[1]);
  assert.ok(links.length > 0, "Expected README.md to link to docs/frameworks.md section anchors");
  for (const anchor of links) {
    assert.ok(anchors.has(anchor), `README.md links to missing docs/frameworks.md anchor #${anchor}`);
  }
});

test("docs/assets/logo-*.svg match canonical website/src/assets/logo-*.svg", () => {
  for (const logoName of ["logo-icon.svg", "logo-horizontal.svg"]) {
    const canonical = fs.readFileSync(path.join(websiteRoot, "src/assets", logoName), "utf8");
    const docsLogoPath = path.join(repoRoot, "docs/assets", logoName);
    assert.ok(
      fs.existsSync(docsLogoPath),
      `Missing docs asset ${logoName}. Run \`./gradlew :pickleflow-website:syncReadme\`.`
    );
    const docsLogo = fs.readFileSync(docsLogoPath, "utf8");
    assert.equal(
      docsLogo,
      canonical,
      `docs/assets/${logoName} is out of date. Run \`./gradlew :pickleflow-website:syncReadme\`.`
    );
  }
});

test("markdown link hrefs reject mixed-case javascript and data URIs", () => {
  const { html } = renderMarkdown("[xss](JavaScript:alert(1)) [data](data:text/html,<script>alert(1)</script>)");
  assert.doesNotMatch(html, /href="javascript:/i);
  assert.doesNotMatch(html, /href="data:/i);
});

test("project.mjs moduleGroups list every module in settings.gradle.kts, tests aside, and no other", () => {
  const settings = fs.readFileSync(path.join(repoRoot, "settings.gradle.kts"), "utf8");
  const declared = [...settings.matchAll(/^module\("([^"]+)", Layer\.(\w+)/gm)];
  assert.ok(declared.length > 0, "no module(...) declarations found in settings.gradle.kts");
  const tests = new Set(["INTEGRATION_TEST", "TEST_KIT"]);
  const expected = declared.filter(([, , layer]) => !tests.has(layer)).map(([, modulePath]) => modulePath);
  const listed = createProjectData().moduleGroups.flatMap((group) => group.modules.map((mod) => mod.path));
  assert.deepEqual([...listed].sort(), [...expected].sort());
});

test("markdown table rows unescape escaped pipes", () => {
  const { html } = renderMarkdown("| A | B |\n|---|---|\n| x\\|y | z |");
  assert.match(html, /<td>x\|y<\/td>/);
});

test("the playground's reports write every report of a simulated run of its feature, in every outcome", async () => {
  const html = fs.readFileSync(path.join(distDir, "index.html"), "utf8");
  const source = html.match(/<textarea id="pgSourceInput"[^>]*>([\s\S]*?)<\/textarea>/)[1]
    .replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");
  const served = (file) => import(pathToFileURL(path.join(distDir, "wasm", file)).href);
  const { loadPickleFlow } = await served("pickleflow-gherkin.mjs");
  const { loadReporting } = await served("pickleflow-reporting.mjs");
  const session = (await loadPickleFlow()).create(null, { strictTags: false });
  const reporting = await loadReporting();
  const kinds = [...html.matchAll(/<option value="([^"]+)"/g)].map((m) => m[1]);
  assert.deepEqual(kinds.filter((k) => k in OUTCOMES), Object.keys(OUTCOMES), "the page offers every outcome");
  const options = { path: "features/checking-out.feature", uri: "file:///project/src/test/resources/features/checking-out.feature" };
  const summary = (outcome) => reporting.render("console", simulateRun(session, source, { ...options, outcome }));

  for (const outcome of Object.keys(OUTCOMES)) {
    const events = simulateRun(session, source, { ...options, outcome });
    for (const choice of kinds.filter((k) => !(k in OUTCOMES))) {
      const kind = choice === "teamcity-tree" ? "teamcity" : choice;
      const detail = choice === "teamcity-tree" ? "steps" : undefined;
      assert.notEqual(reporting.render(kind, events, { detail }), "", `${choice} of ${outcome}`);
    }
  }
  const retried = "Paying while the payment provider wakes up";
  assert.match(summary("pass"), new RegExp(`PickleFlow Run: PickleFlow \\[PASSED\\][\\s\\S]*Scenario: ${retried} \\[PASSED\\]`));
  assert.match(summary("flaky"), new RegExp(`Scenario: ${retried} \\[PASSED\\]`), "@Retry runs it again after its failed attempt");
  assert.match(summary("flaky"), /Scenario: The cart adds up the copies \[FAILED\]/, "a scenario without @Retry has one attempt");
  assert.match(summary("fail"), new RegExp(`${retried} \\(file:///project/src/test/resources/features/checking-out\\.feature:22\\) \\[FAILED\\]: expected my order of 21\\.00 is confirmed \\(simulated failure, attempt 3\\)`));
  assert.match(reporting.render("console", simulateRun(session, "Feature: x\n  Scenario a\n    Given b\n", options)),
    /features\/checking-out\.feature \(file:\/\/\/project\/src\/test\/resources\/features\/checking-out\.feature\) \[FAILED\]: features\/checking-out\.feature cannot be read: line 3/);
});
