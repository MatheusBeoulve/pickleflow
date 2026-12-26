import { load } from "./wasm-gc-module-runtime.min.js";

async function resolveWasmTarget(wasmSource) {
  let target = wasmSource ?? new URL("./pickleflow-reporting.wasm", import.meta.url);
  const isNode = typeof process !== "undefined" && Boolean(process.versions?.node);
  if (target instanceof URL) {
    if (isNode && target.protocol === "file:") {
      const { fileURLToPath } = await import("node:url");
      return fileURLToPath(target);
    }
    return target.href;
  }
  if (typeof target === "string" && isNode && target.startsWith("file://")) {
    const { fileURLToPath } = await import("node:url");
    return fileURLToPath(target);
  }
  return target;
}

/** The file a report is written to, as an absolute file: URI, or null. */
function fileOption(file) {
  if (file === undefined || file === null) {
    return null;
  }
  if (file instanceof URL) {
    return file.href;
  }
  if (typeof file !== "string") {
    throw new TypeError(`Expected a string or URL for 'options.file', not ${typeof file}`);
  }
  return file;
}

/** The events of a run: newline-delimited JSON, or an iterable of events, each an object or a line of JSON. */
function eventsOf(events) {
  if (typeof events === "string") {
    return events.split("\n").filter((line) => line.trim() !== "");
  }
  if (events === null || typeof events !== "object" || typeof events[Symbol.iterator] !== "function") {
    throw new TypeError("Expected the run's events as newline-delimited JSON or an iterable of events");
  }
  return events;
}

/**
 * Loads PickleFlow's reports as WebAssembly.
 *
 * @param {string | URL | ArrayBuffer | ArrayBufferView} [wasmSource] Optional path, URL, or binary buffer for pickleflow-reporting.wasm.
 */
/** How much of the tree TeamCity messages show. */
const DETAILS = Object.freeze(["scenarios", "steps", "arounds"]);

export async function loadReporting(wasmSource) {
  const target = await resolveWasmTarget(wasmSource);
  const teavm = await load(target);
  const exports = teavm.exports;
  const kinds = Object.freeze([...exports.kinds()]);

  function open(kind, options = {}) {
    if (typeof kind !== "string" || !kinds.includes(kind)) {
      throw new TypeError(`Expected one of ${kinds.join(", ")} as the report, not ${String(kind)}`);
    }
    if (options === null || typeof options !== "object") {
      throw new TypeError("Expected an object of options");
    }
    if (options.detail !== undefined && !DETAILS.includes(options.detail)) {
      throw new TypeError(`Expected one of ${DETAILS.join(", ")} for 'options.detail', not ${String(options.detail)}`);
    }
    const report = exports.open(kind, options.detail ?? "scenarios", fileOption(options.file));
    return Object.freeze({
      on(event) {
        return report.on(typeof event === "string" ? JSON.parse(event) : event);
      },
      close() {
        return report.close();
      }
    });
  }

  return Object.freeze({
    kinds,
    open,
    render(kind, events, options = {}) {
      const report = open(kind, options);
      let written = "";
      for (const event of eventsOf(events)) {
        written += report.on(event);
      }
      return written + report.close();
    }
  });
}
