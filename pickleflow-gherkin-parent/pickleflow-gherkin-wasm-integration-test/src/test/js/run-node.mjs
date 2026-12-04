// Runs check.mjs in Node against the WebAssembly bundle. Usage: node run-node.mjs <bundle directory>
import { readFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import { check } from "./check.mjs";

const here = path.dirname(fileURLToPath(import.meta.url));
const bundle = path.resolve(process.argv[2] ?? "");

try {
  const { loadPickleFlow } = await import(pathToFileURL(path.join(bundle, "pickleflow-gherkin.mjs")).href);
  const runtime = await loadPickleFlow();
  const vocabulary = JSON.parse(await readFile(path.join(here, "vocabulary.json"), "utf8"));
  const feature = await readFile(path.join(here, "checkout.feature"), "utf8");
  for (const name of check(runtime, vocabulary, feature)) {
    console.log("Node: " + name);
  }
} catch (error) {
  console.error("The WebAssembly check failed in Node:", error);
  process.exit(1);
}
