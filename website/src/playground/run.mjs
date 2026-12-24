// A run of the playground's feature, simulated: the events PickleFlow's runner would tell of it, in the interchange
// events format (docs/interchange-formats.md), for the WebAssembly reports to write. Nothing runs: the outcome is
// chosen. The tree is the one the runner builds: feature, rules, outlines with their Examples, scenarios with their
// background steps, ids of the file's path and lines; a scenario stops at its first failing step, @Retry runs it again.

/** The outcomes a run can be simulated with, by key. */
export const OUTCOMES = Object.freeze({
  pass: "Every step passes",
  flaky: "First attempts fail",
  fail: "Last steps fail"
});

const PRODUCER = "pickleflow-playground";

/** A step's name as the runner gives it: its keyword as written, then its text. */
function stepName(step) {
  const keyword = step.rawKeyword ? step.rawKeyword.trim() : step.keyword.charAt(0) + step.keyword.slice(1).toLowerCase();
  return keyword + " " + step.text;
}

/** How many attempts a scenario tagged {@code tags} may have: a @Retry's maxAttempts, else 1. */
function maxAttempts(tags) {
  const retry = tags.find((tag) => tag.name === "@Retry");
  if (!retry) return 1;
  const value = retry.attributes?.maxAttempts;
  return Number.isInteger(value) && value > 0 ? value : 3;
}

/**
 * The tree the runner builds of {@code features}, outline rows taken from {@code expanded} in order; how many attempts
 * each scenario may have goes in {@code attempts}, by id.
 */
function plan(features, expanded, path, uri, attempts) {
  const node = (line, kind, name, column, tags, children, extra = {}) => ({
    id: `${path}:${line}`, kind, name, path, uri, line, column, tags: tags.map((tag) => tag.name), children, ...extra
  });
  const scenario = (written, tags, steps, most) => {
    const planned = node(written.line, "SCENARIO", written.name, written.column, tags,
      steps.map((step) => ({ ...node(step.line, "STEP", stepName(step), step.column, tags, []),
        id: `${path}:${step.line}@${written.line}`, leaf: true })),
      most > 1 ? { retriable: true } : {});
    attempts.set(planned.id, most);
    return planned;
  };
  // the scenarios of a feature or rule: a plain one as it is, an outline as its Examples of rows, expanded in order
  const scenarios = (list, rows, inherited, backgrounds) =>
    list.map((written) => {
      const before = backgrounds.flatMap((background) => background?.steps ?? []);
      if (!written.outline) {
        rows.shift();
        const tags = [...inherited, ...written.tags];
        return scenario(written, tags, [...before, ...written.steps], maxAttempts(tags));
      }
      const outlineTags = [...inherited, ...written.tags];
      const tables = written.examples.map((examples) => {
        const tags = [...outlineTags, ...examples.tags];
        const each = examples.rows.map(() => {
          const row = rows.shift();
          return scenario(row, tags, [...before, ...row.steps], maxAttempts(tags));
        });
        return node(examples.line, "EXAMPLES", examples.name, examples.column, tags, each);
      });
      return node(written.line, "OUTLINE", written.name, written.column, outlineTags, tables);
    });
  const children = features.map((feature, f) => {
    const rules = feature.rules.map((rule, r) => {
      const tags = [...feature.tags, ...rule.tags];
      return node(rule.line, "RULE", rule.name, rule.column, tags,
        scenarios(rule.scenarios, [...expanded[f].rules[r].scenarios], tags, [feature.background, rule.background]));
    });
    return node(feature.line, "FEATURE", feature.name, feature.column, feature.tags,
      [...scenarios(feature.scenarios, [...expanded[f].scenarios], feature.tags, [feature.background]), ...rules]);
  });
  return { id: "run", kind: "RUN", name: "PickleFlow", children };
}

/**
 * The events of a simulated run of one feature file.
 *
 * @param session a Gherkin session of pickleflow-gherkin.mjs
 * @param text    the feature file
 * @param options outcome (a key of OUTCOMES), path (the file, relative to where features are read), uri (its absolute
 *                file: URI), at (when the run starts, in milliseconds since the epoch)
 * @returns the run's events, as plain objects
 */
export function simulateRun(session, text, { outcome = "pass", path, uri, at = Date.now() } = {}) {
  let clock = at;
  const events = [];
  const tell = (event, millis = 0) => {
    clock += millis;
    events.push({ ...event, at: new Date(clock).toISOString() });
  };
  const passed = (durationMs) => ({ status: "PASSED", durationMs });
  let failures = 0;
  const failure = (message) => ({ id: "f" + ++failures, message, type: "java.lang.AssertionError", trace: "java.lang.AssertionError: " + message });

  const attempts = new Map();
  let root;
  let why = null;
  try {
    root = plan(session.parse(text), session.expand(text), path, uri, attempts);
    const errors = session.diagnostics(text).filter((d) => d.severity === "ERROR");
    if (errors.length > 0) why = "cannot run: " + errors.map((d) => d.message).join("; ");
  } catch (err) {
    why = "cannot be read: " + err.message;
  }
  if (why !== null) {
    // a feature file that cannot run is a leaf of the run that fails, named by the file, as the runner reports it
    root = { id: "run", kind: "RUN", name: "PickleFlow", children: [{ id: path, kind: "FEATURE", name: path, leaf: true, path, uri }] };
  }
  tell({ event: "plan", format: 1, producer: PRODUCER, root });

  const run = (node) => {
    if (node.leaf) {
      // only a feature file that cannot run: steps run in their scenario's attempts
      const failed = { status: "FAILED", durationMs: 0, failure: failure(`${path} ${why}`) };
      tell({ event: "nodeStarted", node: node.id, attempt: 1 });
      tell({ event: "nodeFinished", node: node.id, attempt: 1, outcome: failed });
      tell({ event: "nodeCompleted", node: node.id, attempts: 1, outcome: failed });
      return 0;
    }
    if (node.kind === "SCENARIO") return runScenario(node);
    tell({ event: "nodeStarted", node: node.id, attempt: 1 });
    let spent = 1;
    for (const child of node.children) spent += run(child);
    // a feature, rule, outline or the run goes on past a failing child, and passes itself
    tell({ event: "nodeFinished", node: node.id, attempt: 1, outcome: passed(spent) }, 1);
    tell({ event: "nodeCompleted", node: node.id, attempts: 1, outcome: passed(spent) });
    return spent;
  };

  const runScenario = (scenario) => {
    const most = attempts.get(scenario.id);
    let spent = 0;
    let attempt = 0;
    let last;
    do {
      attempt++;
      const failing = outcome === "fail" || (outcome === "flaky" && attempt === 1);
      tell({ event: "nodeStarted", node: scenario.id, attempt });
      let took = 1;
      let thrown = null;
      scenario.children.forEach((step, index) => {
        const millis = 1 + ((step.line * 7 + index + attempt) % 5);
        const result = failing && index === scenario.children.length - 1
          ? { status: "FAILED", durationMs: millis, failure: (thrown = failure(`expected ${step.name.replace(/^\S+ /, "")} (simulated failure, attempt ${attempt})`)) }
          : passed(millis);
        took += millis;
        tell({ event: "nodeStarted", node: step.id, attempt: 1 });
        tell({ event: "nodeFinished", node: step.id, attempt: 1, outcome: result }, millis);
        tell({ event: "nodeCompleted", node: step.id, attempts: 1, outcome: result });
      });
      last = thrown ? { status: "FAILED", durationMs: took, failure: thrown } : passed(took);
      tell({ event: "nodeFinished", node: scenario.id, attempt, outcome: last }, 1);
      spent += took;
    } while (last.status === "FAILED" && attempt < most);
    tell({ event: "nodeCompleted", node: scenario.id, attempts: attempt, outcome: { ...last, durationMs: spent } });
    return spent;
  };

  tell({ event: "nodeStarted", node: "run", attempt: 1 });
  let spent = 1;
  for (const child of root.children) spent += run(child);
  tell({ event: "nodeFinished", node: "run", attempt: 1, outcome: passed(spent) }, 1);
  tell({ event: "nodeCompleted", node: "run", attempts: 1, outcome: passed(spent) });
  return events;
}
