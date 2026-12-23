import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import { renderMarkdown } from "../markdown.mjs";
import { createProjectData } from "../data/project.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const websiteRoot = path.resolve(__dirname, "../..");
const repoRoot = path.resolve(websiteRoot, "..");

const distDir = path.resolve(process.env.PICKLEFLOW_DIST_DIR || path.join(websiteRoot, "build/dist"));
const generatedReadmePath = path.resolve(
  process.env.PICKLEFLOW_GENERATED_README || path.join(websiteRoot, "build/generated/README.md")
);
const rootReadmePath = path.join(repoRoot, "README.md");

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
    "wasm/wasm-gc-module-runtime.min.js"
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

test("project.mjs moduleGroups cover all published library modules in settings.gradle.kts", () => {
  const settings = fs.readFileSync(path.join(repoRoot, "settings.gradle.kts"), "utf8");
  const allModules = [...settings.matchAll(/includeAt\("(pickleflow-[^"]+)"/g)].map((m) => m[1]);
  const nonPublished = new Set([
    "pickleflow-gherkin-wasm-integration-test",
    "pickleflow-it-fixture-sources",
    "pickleflow-glue-tck",
    "pickleflow-execution-it",
    "pickleflow-standalone-it",
    "pickleflow-spring-boot-it",
    "pickleflow-micronaut-it",
    "pickleflow-consumer-it",
    "pickleflow-bookstore-testkit-it",
    "pickleflow-polyglot-java-it",
    "pickleflow-polyglot-kotlin-it",
    "pickleflow-polyglot-groovy-it",
    "pickleflow-polyglot-mixed-it"
  ]);
  const listed = new Set(
    createProjectData().moduleGroups.flatMap((group) => group.modules.map((mod) => mod.artifact))
  );
  const missing = allModules.filter((name) => !nonPublished.has(name) && !listed.has(name));
  assert.deepEqual(missing, []);
});

test("markdown table rows unescape escaped pipes", () => {
  const { html } = renderMarkdown("| A | B |\n|---|---|\n| x\\|y | z |");
  assert.match(html, /<td>x\|y<\/td>/);
});
