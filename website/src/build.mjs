import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createProjectData } from "./data/project.mjs";
import { renderArchitecture } from "./render-architecture.mjs";
import { renderFrameworks } from "./render-frameworks.mjs";
import { renderMarkdown } from "./markdown.mjs";
import { renderReadme } from "./render-readme.mjs";
import { renderDocsPage, renderHomePage } from "./render-site.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

const version = process.env.PICKLEFLOW_VERSION || "0.1.0-SNAPSHOT";
const group = process.env.PICKLEFLOW_GROUP || "io.github.pickleflow";
const javaVersion = process.env.PICKLEFLOW_JAVA_VERSION || "21";

const outSiteDir = path.resolve(process.env.PICKLEFLOW_OUT_SITE || path.resolve(__dirname, "../build/site-core"));
const outReadmePath = path.resolve(process.env.PICKLEFLOW_OUT_README || path.resolve(__dirname, "../build/generated/README.md"));
const outArchitecturePath = path.resolve(
  process.env.PICKLEFLOW_OUT_ARCHITECTURE || path.join(__dirname, "../build/generated/architecture.md")
);
const outFrameworksPath = path.resolve(
  process.env.PICKLEFLOW_OUT_FRAMEWORKS || path.join(__dirname, "../build/generated/frameworks.md")
);
const docsDir = path.resolve(process.env.PICKLEFLOW_DOCS_DIR || path.resolve(__dirname, "../../docs"));

const project = createProjectData({ version, group, javaVersion });

// Recreate clean output directories
fs.rmSync(outSiteDir, { recursive: true, force: true });
fs.mkdirSync(outSiteDir, { recursive: true });
fs.mkdirSync(path.join(outSiteDir, "assets"), { recursive: true });
fs.mkdirSync(path.dirname(outReadmePath), { recursive: true });
fs.mkdirSync(path.dirname(outArchitecturePath), { recursive: true });
fs.mkdirSync(path.dirname(outFrameworksPath), { recursive: true });

// 1. Copy static files (styles.css, app.js)
const staticDir = path.join(__dirname, "static");
for (const entry of fs.readdirSync(staticDir, { withFileTypes: true })) {
  if (entry.isFile()) {
    fs.copyFileSync(path.join(staticDir, entry.name), path.join(outSiteDir, entry.name));
  }
}

// 2. Copy SVG logo & favicon assets into assets/
const assetsDir = path.join(__dirname, "assets");
for (const entry of fs.readdirSync(assetsDir, { withFileTypes: true })) {
  if (entry.isFile()) {
    fs.copyFileSync(path.join(assetsDir, entry.name), path.join(outSiteDir, "assets", entry.name));
  }
}

// 3. Render index.html
fs.writeFileSync(path.join(outSiteDir, "index.html"), renderHomePage(project), "utf8");

// 4. Render extended-gherkin.html from docs/extended-gherkin.md
const extendedGherkinMd = fs.readFileSync(path.join(docsDir, "extended-gherkin.md"), "utf8");
const parsedExtended = renderMarkdown(extendedGherkinMd);
fs.writeFileSync(
  path.join(outSiteDir, "extended-gherkin.html"),
  renderDocsPage(project, {
    title: "Extended Gherkin",
    eyebrow: "Specification",
    activePage: "extended-gherkin",
    html: parsedExtended.html,
    toc: parsedExtended.toc
  }),
  "utf8"
);

// 4b. Render cucumber-migration.html from docs/cucumber-migration.md
const cucumberMigrationMd = fs.readFileSync(path.join(docsDir, "cucumber-migration.md"), "utf8");
const parsedMigration = renderMarkdown(cucumberMigrationMd);
fs.writeFileSync(
  path.join(outSiteDir, "cucumber-migration.html"),
  renderDocsPage(project, {
    title: "Migrating from Cucumber-JVM",
    eyebrow: "Migration Guide",
    activePage: "cucumber-migration",
    html: parsedMigration.html,
    toc: parsedMigration.toc
  }),
  "utf8"
);

// 5. Write .nojekyll for GitHub Pages compatibility
fs.writeFileSync(path.join(outSiteDir, ".nojekyll"), "", "utf8");

// 6. Generate README.md, docs/architecture.md, and docs/frameworks.md
fs.writeFileSync(outReadmePath, renderReadme(project), "utf8");
fs.writeFileSync(outArchitecturePath, renderArchitecture(project), "utf8");
fs.writeFileSync(outFrameworksPath, renderFrameworks(project), "utf8");

console.log(`Generated static site core in ${outSiteDir}`);
console.log(`Generated README in ${outReadmePath}`);
console.log(`Generated architecture doc in ${outArchitecturePath}`);
console.log(`Generated frameworks doc in ${outFrameworksPath}`);
