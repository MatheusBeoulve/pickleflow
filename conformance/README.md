# Conformance kit

Cases every PickleFlow host must run alike, whatever language its glue is in. A case is feature files and the run a
host must make of them with the kit's glue; a host runs each case, tells of the run as
[interchange run events](../docs/interchange-formats.md#run-events), and checks them against the case.

## The glue

A host implements these steps once, in its own language. Each scenario starts with a sum of 0, an empty text and an
empty table. A step matches whatever keyword it is written with.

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

A step no glue defines runs as pending.

## A case

`cases/<case>/` holds the case's feature files and its `case.json`; `cases/index.json` lists the cases, in order.

```json
{
  "format": 1,
  "description": "What it checks.",
  "features": ["failing-step.feature"],
  "run": { "kind": "RUN", "status": "PASSED", "children": [ ... ] }
}
```

`run` is the run's tree, each node with:

* `kind`: `RUN`, `FEATURE`, `RULE`, `OUTLINE`, `EXAMPLES`, `SCENARIO` or `STEP`, in the plan's order.
* `name`, when checked: as the feature file writes it; a step's is its keyword and text, an outline row's its
  outline's name with the row's values. The run's is the host's own and never checked.
* `status`: the outcome of the node's `nodeCompleted` event; a node that never completed is `SKIPPED`. A feature, rule
  or the run reports only its own work, such as its hooks: a scenario failing in it leaves it `PASSED`, and reports
  work out what that means for it.
* `failure`, when checked: the message of the node's failure, as the kit's glue gives it.
* `attempts`, when checked: how many times the node ran.

## Running it

A host runs each case alone, its feature files at the paths `<case>/<file>`, one scenario at a time, and compares the
run with the case. `io.github.pickleflow.conformance.Conformance` does the comparing on the JVM: `observed` makes the
run's tree from its events, `differences` tells how it differs from the case's, and `write` gives a run's tree as a
case writes it, to start a new case from. The JVM's run is `jvm/integration-tests/conformance`.
