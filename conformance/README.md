# Conformance kit

Cases every PickleFlow host must run or read alike, whatever language its glue is in. A run case is feature files and
the run a host must make of them with the kit's glue; a host runs each case, tells of the run as
[interchange run events](../docs/interchange-formats.md#run-events), and checks them against the case. A validation
case is a feature file and the [diagnostics](../docs/interchange-formats.md#diagnostics) its Gherkin must find in it.

## The glue

A host implements these steps, arounds and tag once, in its own language. Each scenario starts with a sum of 0, an
empty text and an empty table. A step matches whatever keyword it is written with.

| Step                                 | What it does                                                                   |
|--------------------------------------|--------------------------------------------------------------------------------|
| `a step that passes`                 | Passes.                                                                        |
| `a step that fails with {string}`    | Fails, with the text as the failure's message.                                 |
| `a step that is pending`             | Is pending, as the host marks a step not written yet.                          |
| `{int} is added`                     | Adds the number to the sum.                                                    |
| `the sum is {int}`                   | Fails with `expected the sum to be <n> but was <sum>` unless the sum is `n`.   |
| `the text:` with a doc string        | Keeps the doc string's content as the text.                                    |
| `the text has {int} lines`           | Fails with `expected <n> lines but the text has <lines>` unless it has `n`.    |
| `the table:` with a data table       | Keeps the table.                                                               |
| `the table has {int} rows`           | Fails with `expected <n> rows but the table has <rows>` unless it has `n`.     |
| `the text is {string}`               | Fails with `expected the text to be <s> but was <text>` unless the text is `s`. |
| `row {int} column {int} of the table is {string}` | Fails with `expected row <r> column <c> to be <s> but was <cell>` unless that cell, counted from 1, is `s`. |
| `the word {word} is kept`, `the quote {string} is kept`, `everything after the colon is kept: {}` | Keeps the value as the text. |
| `{double} is {int} hundredths`       | Fails with `expected <n> hundredths but was <h>` unless the number, times 100 and rounded, is `n`. |
| `the color {color} is kept`, `the product {sku} is kept` | Keeps the value as the text. |
| `cucumber(s) are written as is`      | Passes.                                                                        |
| `{int} scenarios meet at {string}`   | Waits until `n` scenarios are at the named place together, which makes one meeting there; fails with `only <k> of <n> scenarios met at <place>` if 2 seconds pass first. |
| `{string} is used by at most {int} at once` | Uses the named thing for 200 milliseconds; fails with `<thing> was used by <k> at once` if it starts while `n` others use it. |
| `a step that fails the first {int} times for {string}` | Counts its runs by name over the whole run, and fails with `<name> failed on try <k>` on its `k`th run while `k` is at most `n`. |

Three steps are regular expressions, each group passing an argument:

| Regular expression                    | What it does                                                                  |
|---------------------------------------|-------------------------------------------------------------------------------|
| `^the numbers (\d+) and (\d+) are added$` | Adds both numbers to the sum.                                           |
| `^the date ((\d+)-(\d+)) is kept$`    | Keeps its one argument, the whole date, as the text.                          |
| `^I have (\d+) coin(s)?$`             | Keeps `<n>/<s>` as the text, `<s>` being the second argument or `none` when it has no value. |

The glue declares two parameter types besides the default ones:

| Placeholder | Regular expressions | Value group | Value                                   |
|-------------|---------------------|-------------|-----------------------------------------|
| `{color}`   | `red\|green\|blue`  | 0           | The text in upper case, such as `RED`   |
| `{sku}`     | `SKU-(\w+)`         | 1           | The text of the group, such as `tea`    |

A step no glue defines runs as pending.

| Around, on scenarios tagged | What it does                                                    |
|-----------------------------|-----------------------------------------------------------------|
| `@seeded`                   | Sets the sum to 10, then runs the scenario.                     |
| `@around-fails`             | Fails with `the around failed`, without running the scenario.   |

| Step around, on each step of scenarios tagged | What it does                                  |
|-----------------------------------------------|-----------------------------------------------|
| `@counted-steps`                              | Adds 1 to the sum, then runs the step.        |
| `@step-around-fails`                          | Fails with `the step around failed`, without running the step. |

| Tag                         | What it does                                                    |
|-----------------------------|-----------------------------------------------------------------|
| `@ResourceLock("r")`, `@ResourceLock(value = "r", mode = READ)` | Holds a lock on the resource `r` while what carries it runs: with `READ`, shared with others reading it; with `WRITE`, the default, alone. A feature's lock is held while its whole feature runs. |
| `@Browser`                  | Takes one of a pool of 2 browsers while what carries it runs.   |
| `@Retry(attempts = n)`      | On a feature, rule or scenario: a scenario under it that fails runs again, until an attempt passes or it has run `n` times in all; a pending one is not retried. |

The `dialect` case is in Portuguese (`pt`): a host runs it with that dialect available.

## A case

`cases/<case>/` holds the case's feature files and its `case.json`; `cases/index.json` lists the cases, in order.

```json
{
  "format": 1,
  "description": "What it checks.",
  "features": ["failing-step.feature"],
  "query": "@smoke and not @wip",
  "parallelism": 2,
  "run": { "kind": "RUN", "status": "PASSED", "children": [ ... ] }
}
```

`query`, when there is one, is a [query](../docs/extended-gherkin.md#querying-specifications) choosing what of the
features runs: the host runs only the scenarios it matches, and leaves out the rules, outlines, examples and features
left holding none. Without it, everything runs. A host may name a file by a longer path than `<case>/<file>`, so the
kit's `file:` patterns match a file's name, text within the case's folder, or a glob starting with `*`, never what comes
before the folder.

A run case's files run in the order of their paths, compared as plain text, and a file's features in their order.

`parallelism`, 1 when there is none, is how many features may run at once. A feature's scenarios run one after another,
in their order, whatever it is.

`run` is the run's tree, each node with:

* `kind`: `RUN`, `FEATURE`, `RULE`, `OUTLINE`, `EXAMPLES`, `SCENARIO` or `STEP`, in the plan's order.
* `name`, when checked: as the feature file writes it; a step's is its keyword and text, an outline row's its
  outline's name with the row's values. The run's is the host's own and never checked.
* `status`: the outcome of the node's `nodeCompleted` event; a node that never completed is `SKIPPED`. A feature, rule
  or the run reports only its own work, such as its hooks: a scenario failing in it leaves it `PASSED`, and reports
  work out what that means for it.
* `failure`, when checked: the message of the node's failure, as the kit's glue gives it.
* `attempts`, when checked: how many times the node ran.

## A validation case

Instead of a `run`, a validation case gives a vocabulary, how strict tags are, and the diagnostics expected:

```json
{
  "format": 1,
  "description": "What it checks.",
  "features": ["strict-error.feature"],
  "vocabulary": "vocabulary.json",
  "strictTags": { "severity": "ERROR", "allowFlags": false },
  "diagnostics": [
    { "code": "gherkin/META_TAG_UNKNOWN", "severity": "ERROR", "line": 5, "column": 3, "arguments": { "tag": "smoke" } }
  ]
}
```

* `features` names its files, read as Gherkin reads them with nothing else known: no glue, so no step types. A path
  is relative to the case's folder, which is the features root: a file is read with the step types and parameter
  types that apply to its directory, as their `featureDirectories` say.
* `noFile`, when `true`, has the files read as texts with no file, whose directory is not known, as an editor reads
  unsaved text.
* `vocabulary` is a file of the case's folder in the [vocabulary](../docs/interchange-formats.md#vocabulary) format,
  giving the tag types, step types and parameter types.
* `vocabularyProblems` are all the problems of reading the vocabulary, each with its `code` and the `path` of the
  entry, such as `stepTypes[2].pattern`; without it, the vocabulary has none.
* `strictTags`, when there is one, turns strict tags on, at `severity` (`ERROR` or `WARNING`); with `allowFlags`, a
  tag no tag type declares still stands when it has no value or attributes. Without it, strict tags are off.
* `diagnostics` are all the files', each with the `file` it is in, which a case of one file may leave out, its `code`,
  `severity`, and the `line` and `column` it starts at, from 1, in UTF-16 code units; `arguments` lists those its code
  documents that are checked, the others not.

## Running it

A host runs each run case alone, its feature files at the paths `<case>/<file>`, with the case's parallelism and query,
and compares the run with the case; it reads each validation case's files with its vocabulary and strict tags, and
compares the diagnostics. `io.github.pickleflow.conformance.Conformance` does the comparing on the JVM: `observed` makes
the run's tree from its events, `differences` tells how it differs from the case's, and `write` gives a run's tree as a
case writes it, to start a new case from; `diagnosticDifferences` compares diagnostics. The JVM's run is
`jvm/integration-tests/conformance`, which runs each case through the runner, as a JVM user's run goes, giving it the
parallelism as `pickleflow.parallelism` and the query as `pickleflow.query`. `pickleflow-gherkin-syntax` checks the
validation cases there, and the integration test of `gherkin/wasm` checks them against the WebAssembly build in Node. A
host that cannot tell its Gherkin which directory a text comes from, as the WebAssembly build reads every text as one
with no file, skips the cases whose vocabulary limits an entry to some directories, unless they read their files as
texts with no file.
