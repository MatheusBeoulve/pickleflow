// Runs check.mjs in a real browser: serves index.html, check.mjs and the fixtures, with the WebAssembly bundle
// under wasm/, over HTTP (browsers load neither modules nor WebAssembly from files), opens the page in headless
// Chrome and reads its #result. Usage: node run-browser.mjs <bundle directory>
// Chrome is found on the usual paths, or set CHROME_PATH. It needs WebAssembly GC: Chrome 119 or later.
import { spawn, spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const bundle = path.resolve(process.argv[2] ?? "");
const TIMEOUT_MS = 60_000;
const TYPES = {
  ".html": "text/html; charset=utf-8",
  ".mjs": "text/javascript; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".wasm": "application/wasm",
  ".feature": "text/plain; charset=utf-8"
};

function fail(message) {
  console.error("The WebAssembly check failed in the browser: " + message);
  process.exit(1);
}

function findChrome() {
  if (process.env.CHROME_PATH) {
    return process.env.CHROME_PATH;
  }
  const candidates = {
    darwin: [
      "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
      "/Applications/Chromium.app/Contents/MacOS/Chromium"
    ],
    win32: [
      path.join(process.env.PROGRAMFILES ?? "C:\\Program Files", "Google\\Chrome\\Application\\chrome.exe"),
      path.join(process.env["PROGRAMFILES(X86)"] ?? "C:\\Program Files (x86)", "Google\\Chrome\\Application\\chrome.exe")
    ]
  }[process.platform] ?? [];
  const found = candidates.find(candidate => existsSync(candidate));
  if (found) {
    return found;
  }
  for (const name of ["google-chrome", "google-chrome-stable", "chromium", "chromium-browser"]) {
    const which = spawnSync("which", [name], { encoding: "utf8" });
    if (which.status === 0 && which.stdout.trim()) {
      return which.stdout.trim();
    }
  }
  return null;
}

/** Files of this directory, and of the bundle under wasm/; nothing outside them. */
function resolve(urlPath) {
  const relative = decodeURIComponent(urlPath.split("?")[0]).replace(/^\/+/, "") || "index.html";
  const [root, rest] = relative.startsWith("wasm/") ? [bundle, relative.slice(5)] : [here, relative];
  const file = path.resolve(root, rest);
  return file.startsWith(root + path.sep) ? file : null;
}

const server = http.createServer(async (request, response) => {
  const file = resolve(request.url ?? "/");
  try {
    if (!file) {
      throw new Error("outside the served directories");
    }
    const body = await readFile(file);
    response.writeHead(200, { "content-type": TYPES[path.extname(file)] ?? "application/octet-stream" });
    response.end(body);
  } catch {
    response.writeHead(404);
    response.end();
  }
});
await new Promise(ready => server.listen(0, "127.0.0.1", ready));
const url = `http://127.0.0.1:${server.address().port}/index.html`;

const chrome = findChrome();
if (!chrome) {
  server.close();
  fail("no Chrome found; set CHROME_PATH, or skip this step with -PwasmBrowserTestSkip=true");
}

const profile = await mkdtemp(path.join(os.tmpdir(), "pickleflow-wasm-browser-"));
let output = "";
try {
  output = await new Promise((done, failed) => {
    const browser = spawn(chrome, [
      "--headless=new", "--disable-gpu", "--no-first-run", "--no-default-browser-check",
      `--user-data-dir=${profile}`, "--virtual-time-budget=30000", "--dump-dom", url
    ], { stdio: ["ignore", "pipe", "pipe"] });
    let dom = "";
    let errors = "";
    const timer = setTimeout(() => {
      browser.kill();
      failed(new Error(`Chrome did not finish within ${TIMEOUT_MS / 1000} s`));
    }, TIMEOUT_MS);
    browser.stdout.on("data", chunk => dom += chunk);
    browser.stderr.on("data", chunk => errors += chunk);
    browser.on("error", failed);
    browser.on("close", code => {
      clearTimeout(timer);
      code === 0 ? done(dom) : failed(new Error(`Chrome exited with ${code}: ${errors.trim()}`));
    });
  });
} catch (error) {
  fail(error.message);
} finally {
  server.close();
  await rm(profile, { recursive: true, force: true });
}

const match = output.match(/<pre id="result"([^>]*)>([\s\S]*?)<\/pre>/);
if (!match || !match[1].includes('data-done="true"')) {
  fail("the page did not finish: " + (match ? match[2] : output.slice(0, 500)));
}
const lines = match[2].replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, "\"").replace(/&amp;/g, "&")
    .split("\n").filter(Boolean);
for (const line of lines) {
  console.log("Browser: " + line);
}
if (lines.length === 0 || lines.some(line => !line.startsWith("PASS "))) {
  fail("see the lines above");
}
