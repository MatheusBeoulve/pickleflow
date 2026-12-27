# Interchange formats

PickleFlow's tools (the CLI and its MCP server) work for specifications whose glue is written in any language. They
understand Gherkin and the formats on this page, and nothing else: whatever needs the glue's language (where a step is
declared, what is wrong in the glue) reaches them as data a **producer** writes. A producer is any program that reads
glue and writes these files, such as `pickleflow-indexer` for JVM bytecode (Java, Kotlin, Groovy, Scala); one for another language writes the same files
and the tools work unchanged.

| Format      | Version | Schema                                                                                                                                   | Written by |
|-------------|---------|------------------------------------------------------------------------------------------------------------------------------------------|------------|
| Vocabulary  | 1       | [`vocabulary.schema.json`](../gherkin/model/src/main/resources/io/github/pickleflow/gherkin/model/vocabulary/vocabulary.schema.json)          | Producers  |
| Diagnostics | 1       | [`diagnostics.schema.json`](../interchange/src/main/resources/io/github/pickleflow/interchange/diagnostic/diagnostics.schema.json)              | Producers and tools |

The schemas are JSON Schema (draft 2020-12) and are the contract: a producer validates what it writes against them.

## Rules every format follows

* **Versions.** Each document says its `format`. A field added later is optional and keeps the version; readers ignore
  fields they do not know. Removing a field or changing what one means is a new version.
* **Places in files** are URI references, their reserved characters (such as spaces) escaped. A relative one is
  resolved against the file that holds it, as in HTML or source maps: a vocabulary at `build/pickleflow/vocabulary.json`
  naming `../../src/pay_steps.py` means `src/pay_steps.py`. So a file stays right wherever it is copied with what it
  names, and carries no machine's absolute paths. What a tool answers without a file (the CLI's and the MCP server's
  replies) is relative to the workspace root, such as `features/paying%20online.feature`.
* **Lines and columns** count from 1. Columns count UTF-16 code units, as JSON strings, the Language Server Protocol and
  SARIF do. A region runs from its start up to, not including, its end; an empty region marks a position.
* **Opaque text stays opaque.** Ids (`glue.pay_steps.anyway`), symbols (`PaySteps.pay`) and messages are shown,
  never parsed. When a tool needs part of one, that part becomes a field of its own.

## Vocabulary

What specifications may use: dialects, tag types, step types, parameter types and DocString types. A step type,
tag type or parameter type may say where it is declared, for tools to show and follow:

```json
{
  "id": "glue.pay_steps.in_the_browser",
  "kind": "WHEN",
  "pattern": "the shopper pays",
  "where": "@web",
  "source": { "uri": "glue/pay_steps.py", "line": 12, "column": 5, "symbol": "pay_steps.in_the_browser" }
}
```

`uri` is required in a `source`; `line`, `column` and `symbol` are given when known. Nothing reads a `source` to
decide what a step matches.

`converters` lists the rest of the code between a step and its definition: what turns a DocString (`DOC_STRING`, of a
`contentType` when it reads one), a DataTable (`DATA_TABLE`) or, by default, anything else (`DEFAULT`) into what
definitions take. Only its producer can tell which definitions go through it, so each names them in `steps`:

```json
{
  "kind": "DOC_STRING",
  "contentType": "json",
  "type": "Order",
  "steps": ["glue.pay_steps.with_order"],
  "source": { "uri": "glue/converters.py", "line": 4 }
}
```

### Where a vocabulary applies

A project of several build modules has one vocabulary per module, and a module's glue applies to its own features
only. Its `origin` then names the directories that hold those features, in `featureRoots`:

```json
"origin": { "producer": "pickleflow-indexer", "exportedAt": "2026-12-23T10:00:00Z", "fingerprint": "sha256:…",
            "featureRoots": ["../../../../../../src/test/resources/"] }
```

A feature file under one vocabulary's roots is read with the vocabularies whose roots hold it and those that name none.
When roots nest, as one module's features inside another module's directory, the file is the innermost one's: only the
vocabularies whose root holding it is deepest apply.
A file under no vocabulary's roots is read with every vocabulary, as is a text with no file. The bindings written with
a vocabulary, which share its `fingerprint`, apply where it does. Within a vocabulary, a step type or parameter type
whose `featureDirectories` are given applies to those directories' features alone, as
[Extended Gherkin](extended-gherkin.md) describes; the PickleFlow indexer gives them to glue visible to one package.

## Diagnostics

What was found wrong. Tools act on a diagnostic's `code` and `arguments`; its `message` is for people.

```json
{
  "code": "gherkin/META_TAG_ATTRIBUTE_INVALID",
  "severity": "ERROR",
  "message": "Attribute 'mode' of @Retry must be one of [FAST, FULL], not 'SLOW'",
  "location": {
    "uri": "features/paying%20online.feature",
    "region": { "startLine": 9, "startColumn": 26, "endLine": 9, "endColumn": 30 }
  },
  "arguments": { "tag": "Retry", "attribute": "mode", "expected": "Mode", "allowed": ["FAST", "FULL"], "found": "SLOW", "reason": "No enum constant Mode.SLOW" }
}
```

* **`code`** is `owner/NAME`. The owner defines the code and documents its arguments, so codes of different owners never
  collide. `gherkin/...` codes are Gherkin's problems, each documented with its arguments.
* **`severity`** is `ERROR` (cannot run as written), `WARNING` (likely wrong, but runs) or `INFORMATION`.
* **`arguments`** are texts, or arrays of texts for the arguments a code documents as lists. A list is never packed
  into one text, so its items may hold any character.
* **`location`** is left out for something that is nowhere in particular, its `uri` for a text given inline, and its
  `region` for a whole file, when where in it is not known.
* **`related`** lists other places that explain the diagnostic, each with a `location` and an optional `message`. A
  diagnostic naming step definitions (a `definitions` list) relates each to where its vocabulary entry's `source` says
  it is declared, so a tool can open it whatever language it is written in.

A file of diagnostics names its `producer` and, when known, the `fingerprint` of the vocabulary they were found with,
so a tool can tell when they are stale:

```json
{ "format": 1, "producer": "pickleflow-indexer", "fingerprint": "…", "diagnostics": [ … ] }
```

The CLI's `validate --format json` and the MCP server's `pickleflow_validate_feature` give their diagnostics in this
shape.

### Producer reports

A producer writes what it found wrong as such a file, `diagnostics.json`, beside its vocabulary, every time it runs,
so that a clean run replaces the problems of the one before. Its places are relative to the report, as its vocabulary's
are to the vocabulary. The PickleFlow Jandex+ASM indexer writes `META-INF/pickleflow/diagnostics.json` in the class
output: `jvm/...` codes for the glue (at the source file and line from bytecode debug info) and for binding features to it, and
`gherkin/...` codes for what Gherkin defines, wherever it is found.

The CLI reads the reports `pickleflow.json` lists under `diagnostics` (paths or globs), or else every
`.pickleflow/diagnostics.json` and `META-INF/pickleflow/diagnostics.json` in the workspace, and serves them through the
MCP tool `pickleflow_producer_diagnostics`, their places relative to the workspace root. A report is `CURRENT` when its
`fingerprint` is a loaded vocabulary's, `STALE` when it is none's (the glue changed since: run the producer again) and
`UNKNOWN` without one. The CLI shows a producer's codes and messages as they are, never parsing them, so a producer in
any language reports its own problems without the CLI knowing that language.

## Code catalogs

What each code an owner defines means, so a tool explains a diagnostic it never saw, in a language it does not know.
A catalog holds one owner's codes; its schema's `$id` is `urn:pickleflow:schema:catalog:1`.

```json
{
  "format": 1,
  "owner": "gherkin",
  "codes": [
    {
      "name": "STEP_AMBIGUOUS",
      "severity": "ERROR",
      "summary": "A step matching more than one declared step definition where it runs",
      "arguments": [
        { "name": "text", "description": "the step's text" },
        { "name": "definitions", "list": true, "description": "the matching definitions' ids" },
        { "name": "patterns", "list": true, "description": "their patterns, in the same order" }
      ]
    }
  ]
}
```

* **`severity`** is how bad the code's diagnostics are, unless one says otherwise.
* **`related`**, when given, says what the code's diagnostics' related places are.
* **`arguments`** are the arguments its diagnostics carry, in order; a `list` one is an array of texts. A diagnostic
  carries no argument its code does not declare.

A producer ships the catalogs of the codes it reports as `catalogs/<owner>.json` beside its report; the PickleFlow
indexer writes `META-INF/pickleflow/catalogs/jvm.json` and `gherkin.json`, and one for each bytecode glue source that
reports under codes of its own, such as `cucumber.json`. The CLI knows Gherkin's catalog
itself and reads the others `pickleflow.json` lists under `catalogs`, or else every JSON file in `.pickleflow/catalogs`
and `META-INF/pickleflow/catalogs`; the MCP tool `pickleflow_problem_codes` explains a code, or lists an owner's.
`pickleflow_explain_problem` gives the problems at a line of a feature or of a producer's source, each with its
catalog entry, and `pickleflow_explain_scenario` the steps a scenario runs with the definitions that run them; both
place what they give relative to the workspace root, and put diagnostics in the shape above.

## Bindings

What wraps or constrains a project's scenarios besides their steps, and where each applies, so a tool tells what a
scenario runs with without reading the code it is written in. A producer writes one document beside its vocabulary;
its schema's `$id` is `urn:pickleflow:schema:bindings:1`.

```json
{
  "format": 1,
  "producer": "a Python collector",
  "fingerprint": "sha256:…",
  "bindings": [
    { "kind": "around", "id": "hooks.with_browser", "scope": "scenario", "phase": "around", "order": -1,
      "where": "@web", "featureDirectories": ["shop"],
      "source": { "uri": "../glue/hooks.py", "line": 4, "column": 1, "symbol": "hooks.with_browser" } },
    { "kind": "policy", "id": "Retry", "tag": "Retry", "where": "not @flaky", "order": 2 },
    { "kind": "lock", "id": "ResourceLock", "tag": "ResourceLock", "access": "write", "accessAttribute": "mode" },
    { "kind": "pool", "id": "Browser", "tag": "Browser", "resource": "browsers", "size": 2 }
  ]
}
```

* **`kind`** is `around` (code wrapping each node of a `scope`, in its `phase`: `around`, `before` or `after`),
  `observer` (code seeing the run's events, those it `observes`), `policy` (what a tag makes of what carries it, such
  as retrying it), `configurer` (code configuring what it applies to before it runs), `lock` (a resource held while it
  runs, with `read` or `write` `access`, unless the tag's `accessAttribute` says) or `pool` (permits of which `size`
  limit how many run at once).
* **`tag`** binds it to a tag, named without `@`: it applies to what carries the tag. A lock or pool with no `resource`
  is named by each tag's `value`.
* **`where`** is a query in the [query language](extended-gherkin.md) narrowing what it applies to; none applies it
  everywhere. An around's is evaluated against the node its scope names: the feature, the rule, or the scenario; a
  `step` around wraps each step of the scenarios it selects, and a `run` around wraps the whole run.
* **`featureDirectories`**, when given, are the only directories, relative to a features root, whose features it
  applies to; `""` is the root itself.
* **`order`**: lower runs first, outermost.
* **`fingerprint`** is the vocabulary's written with it, so a reader tells whether both are of one build.
* A reader ignores fields it does not know, and leaves out a binding of a kind it does not know, saying so.

The PickleFlow indexer writes `META-INF/pickleflow/bindings.json`. The CLI reads those `pickleflow.json`
lists under `bindings`, or else each `bindings.json` found where vocabularies are, and
`pickleflow_explain_scenario` gives the bindings that apply to a scenario: those of a document whose vocabulary
[applies to its file](#where-a-vocabulary-applies), whose tag it carries, whose `where` selects it, and one of whose feature directories ends its file's directory, as the CLI knows no features root. A
binding is marked `stale` when its document is of another build than the vocabularies, `onlyIfFeatureIn` when the
scenario's file cannot tell, and `invalidQuery` when its `where` does not parse, which stops a run rather than leaving
the binding out.

## Run events

A run as it happens, written by the runner as it goes: newline-delimited JSON, one event a line, each line an object
its schema (`$id` `urn:pickleflow:schema:events:1`) describes. Every PickleFlow report (the console summary, JUnit XML,
Cucumber JSON, TeamCity service messages, run results) is written from these events, so a runner in any language that writes them
gets every report.

```json lines
{"event":"plan","format":1,"producer":"pickleflow-jvm","root":{"id":"run","kind":"RUN","children":[{"id":"features/pay.feature:3","kind":"SCENARIO","name":"Paying","path":"features/pay.feature","uri":"features/pay.feature","line":3,"tags":["@web","@Retry"],"policies":[{"name":"@Retry","attributes":{"pickleflow.reruns":true,"maxAttempts":2}}],"children":[{"id":"features/pay.feature:5","kind":"STEP","name":"Then it is paid","leaf":true,"path":"features/pay.feature","line":5}]}]},"at":"2026-12-23T10:00:00Z"}
{"event":"nodeStarted","node":"features/pay.feature:3","at":"2026-12-23T10:00:00Z"}
{"event":"aroundStarted","node":"features/pay.feature:3","around":"transaction","kind":"AROUND","at":"2026-12-23T10:00:00Z"}
{"event":"nodeFinished","node":"features/pay.feature:5","outcome":{"status":"FAILED","durationMs":7,"failure":{"id":"f1","message":"expected paid but was declined","type":"AssertionError"}},"at":"2026-12-23T10:00:00Z"}
{"event":"published","node":"features/pay.feature:3","type":"pickleflow.attachment","data":{"name":"declined page"},"content":{"mediaType":"image/png","base64":"iVBORw0KGgo="},"at":"2026-12-23T10:00:00Z"}
{"event":"aroundFinished","node":"features/pay.feature:3","around":"transaction","kind":"AROUND","outcome":{"status":"PASSED","durationMs":8},"at":"2026-12-23T10:00:00Z"}
{"event":"nodeCompleted","node":"features/pay.feature:3","outcome":{"status":"FAILED","durationMs":9,"failure":{"id":"f1","message":"expected paid but was declined","type":"AssertionError"}},"at":"2026-12-23T10:00:00Z"}
```

* **`plan`** comes first: the run's tree, before any of it runs. `path` is a node's feature file relative to where the
  run reads features; `leaf` marks what runs as one piece (a step, or a feature that cannot run); `policies` are what
  wraps a node from outside, outermost first, each by its `name` and the `attributes` it declares of itself.
  `pickleflow.reruns`, `true`, says the policy may run the node again, so a report holds what fails in the node until
  it knows whether it does; the other attributes are the policy's own. `arounds` are what wraps it from inside its
  lifetime, outermost first, each by its `name`, `kind`, optional `phase` (`AROUND` when left out, or `BEFORE` / `AFTER`
  for a hook) and optional `location` (the glue method it runs). `source` is how the feature file writes the node: its
  `keyword` as written, `description`, own `tags` with their places, a step's `docString`, table `rows`, and
  `backgroundStep` flag, and a feature's or rule's `background` header. A step's `match` is the definition it runs, its
  `location` and the `arguments` its captures took, each a `value` at an `offset` in the step's text; a step with no
  `match` is one no definition matches.
* **`nodeStarted`** and **`nodeFinished`** are one attempt of a node; **`nodeCompleted`** is its outcome over all its
  attempts, once it will not run again. A node runs again only when one of its policies proceeds again, as a retry
  does. Its attempts run one after another, so the events carry no attempt number: what comes between one
  `nodeStarted` of a node and its next belongs to that attempt, and a reader counts them if it needs to.
* **`aroundStarted`** and **`aroundFinished`** are an around wrapping an attempt of a node, carrying its optional
  0-based `index` in the node's `arounds`. Its `kind` says what declared it: `AROUND`, a hook or middleware, or
  `CONFIGURER`, setting up the node's scope before it runs, such as one a tag brings; `AROUND` when left out.
  `aroundFinished` tells, as `wrapped`, the outcome of what the around wrapped when it proceeded, so a report tells the
  around's own time and failure from those of what it wrapped.
* **`published`** is something a middleware or glue told of while a node ran, belonging to the node's attempt running
  then, with an optional 0-based `around` index when published by one of the node's arounds: data of a `type`, named
  JSON values with no `null`, and `content`, a `mediaType` with one of `text` or `base64`.
  Reports render the types they know and skip the rest. PickleFlow defines `pickleflow.attachment` (content, with an
  optional `name` text) and `pickleflow.log` (`text/plain` content), which the JUnit XML report writes as a case's
  `system-out` and the TeamCity report as a node's output, bytes by their name, media type and size. A producer may
  leave content over a size out: the event then has no `content`, and its data tells of it under `pickleflow.omitted`,
  as `{"mediaType": ..., "bytes": ...}`. Names starting
  with `pickleflow.`, of types and of attributes, are PickleFlow's; a library names its own as it pleases, best
  qualified, as `com.acme.http.exchange` is.
* A **failure** keeps its `id` when told of again, as a scenario's failure is by the nodes holding it, so a report
  tells of it once. `causeId` names the failure that caused it; `suppressed` holds what failed while handling it, such
  as closing what it ran in. `type` and `trace` are as the producer's language names and prints them.
* A reader ignores fields and events it does not know.

On the JVM, the events report of `pickleflow-reporting` writes it, to the file `pickleflow.reporting.events.file` names, else to the
one `PICKLEFLOW_EVENTS_FILE` does (`-` for standard output); written to a file, a `uri` is relative to it. Published
content over `pickleflow.reporting.content.max-bytes` (10 MiB unless set) is left out of every report.

## Run results

What each scenario of a run did, written by the runner as it goes: newline-delimited JSON, one event a line, each line
an object its schema (`$id` `urn:pickleflow:schema:results:1`) describes. A run cut short leaves the lines written so
far, each whole, and no `finished` line.

```json lines
{"event":"started","format":1,"producer":"pickleflow-jvm","at":"2026-12-18T10:00:00Z"}
{"event":"scenario","id":"pay.feature:3","name":"Paying","feature":"Pay","uri":"features/pay.feature","line":3,"tags":["@web"],"status":"FAILED","durationMs":9,"failure":{"message":"expected paid but was declined","type":"AssertionError"},"attempts":[{"status":"FAILED","durationMs":9,"failure":{"message":"expected paid but was declined"},"published":[{"node":"pay.feature:5","type":"pickleflow.log","content":{"mediaType":"text/plain","text":"declined: card expired"},"at":"2026-12-18T10:00:00Z"}]}],"steps":[{"name":"Then it is paid","line":5,"status":"FAILED","durationMs":7,"failure":{"message":"expected paid but was declined"}}]}
{"event":"failed","kind":"feature","name":"broken.feature","uri":"features/broken.feature","failure":{"message":"broken.feature cannot be read"}}
{"event":"finished","status":"FAILED","durationMs":20,"counts":{"passed":0,"failed":1,"pending":0,"skipped":0}}
```

* **`scenario`** comes as each scenario, or row of an outline, completes, retries done. `attempts` are its attempts in
  order, a retried one passing at last being flaky; `steps` are its last attempt's.
* **`published`** of an attempt is what was published in the scenario or a node within it, as the run's
  [events](#run-events) tell it without their `event`: since the attempt before ended, so what a policy tells of
  between attempts comes with the next, and, for the last attempt, until the scenario completes. The MCP tool answers
  with logs as text and attachments by their media type and size, as content left out under `pickleflow.omitted` is.
* **`failed`** is something failing outside any scenario, such as a feature file that cannot run.
* **`uri`** follows the rule of every format: a place relative to the results file, or an absolute URI.
* **`type`** and **`trace`** of a failure are as the producer's language names and prints them.
* A reader ignores fields and events it does not know.

A runner learns where to write from the `PICKLEFLOW_RESULTS` environment variable, which the CLI sets for a runner
command, also given to the command as the `{results}` placeholder. The CLI shell-quotes `{query}`, `{path}`, and
`{results}` before running the command, so leave those placeholders unquoted in `pickleflow.json` runner templates
(for example, `-Dpickleflow.query={query}` rather than `"-Dpickleflow.query={query}"`). The CLI reads the file after the run, places what it
names relative to the workspace root (a `classpath:` place as the workspace's feature file it names), and the MCP tool
`pickleflow_run_scenarios` answers with it. On the JVM, the results report of `pickleflow-reporting` writes it, to the file
`pickleflow.reporting.results.file` names, else to the one `PICKLEFLOW_RESULTS` does.

## SARIF

`pickleflow validate --format sarif` writes a SARIF 2.1.0 log for code scanning and CI annotations: a run for the
feature files' diagnostics, then one for each producer report that is not stale. Each code a run uses becomes a rule,
described by its catalog. Regions carry over unchanged, as SARIF counts lines and UTF-16 columns as the interchange
format does, and relative places are given against the base `WORKSPACE`, the workspace root.

## Freshness

The CLI tells whether the vocabularies it loaded are older than the files their producers read, from file times
alone: a vocabulary is stale when a file matching a producer's `watch` globs in `pickleflow.json` changed after the
oldest vocabulary file was written. It never reads what those files hold. The MCP server marks an answer that comes
from the vocabulary with `staleVocabulary` when it is stale, naming the changed files and the producers to refresh,
and `pickleflow_vocabulary_summary` always gives the freshness. A producer that watches no files leaves it unknown.
Finding it walks the workspace, so the CLI gives what it found again for three seconds, unless a vocabulary file is
written, the workspace watcher sees a file change, or the vocabulary is refreshed.

## Usage and affected scenarios

A step's usage is where it runs: the CLI resolves each scenario as `pickleflow_explain_scenario` does, so a Background
step whose definitions' filters select different scenarios is used by each definition where it selects one.
`pickleflow_find_step_usages` gives each step line with the definition that runs it and the scenarios it runs that way
in, and `pickleflow_find_unused_steps` the definitions no workspace scenario runs a step with.

`pickleflow_affected_scenarios` takes changed lines, such as those of a diff, and tells which scenarios they can change
the outcome of, from the places producers give alone:

* A changed feature line affects its scenario (its tags and Examples included); a line of a rule's header, every
  scenario of the rule; any other, such as the feature's tags or Background, every scenario of the file. A blank line,
  or a comment after the file's header, affects none.
* A changed line of a producer's source is owned by the declaration of the file with a `source` declared at or before
  it, up to the next one: step definitions, tag types, parameter types and converters from the vocabulary, and
  bindings. Lines before a file's first declaration, such as its imports, are owned by all of them. A step definition
  affects the scenarios it runs a step of, or is an ambiguous candidate in; a parameter type, those of the definitions
  whose patterns take it; a converter, those of the definitions it names; a tag type, those carrying its tag; a
  binding, those it applies to.
* A changed file that is no feature and declares nothing, such as a helper the glue calls, is `unmapped`: its effect
  is not known, and a caller may run more to be safe.

It answers with each scenario and why, what each change was attributed to, and a `query` for
`pickleflow_run_scenarios` selecting at least those scenarios (by file name, then scenario name, which match as
substrings), empty when all are affected.
