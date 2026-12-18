# Interchange formats

PickleFlow's tools (the CLI and its MCP server) work for specifications whose glue is written in any language. They
understand Gherkin and the formats on this page, and nothing else: whatever needs the glue's language (where a step is
declared, what is wrong in the glue) reaches them as data a **producer** writes. A producer is any program that reads
glue and writes these files, such as `pickleflow-processor` for Java; one for another language writes the same files
and the tools work unchanged.

| Format      | Version | Schema                                                                                                                                   | Written by |
|-------------|---------|------------------------------------------------------------------------------------------------------------------------------------------|------------|
| Vocabulary  | 1       | [`vocabulary.schema.json`](../gherkin/model/src/main/resources/io/pickleflow/gherkin/model/vocabulary/vocabulary.schema.json)          | Producers  |
| Diagnostics | 1       | [`diagnostics.schema.json`](../interchange/src/main/resources/io/pickleflow/interchange/diagnostic/diagnostics.schema.json)              | Producers and tools |

The schemas are JSON Schema (draft 2020-12) and are the contract: a producer validates what it writes against them.

## Rules every format follows

* **Versions.** Each document says its `format`. A field added later is optional and keeps the version; readers ignore
  fields they do not know. Removing a field or changing what one means is a new version.
* **Places in files** are URI references. A relative one, such as `features/paying%20online.feature`, is resolved
  against the workspace root, and its reserved characters (such as spaces) are escaped.
* **Lines and columns** count from 1. Columns count UTF-16 code units, as JSON strings, the Language Server Protocol and
  SARIF do. A region runs from its start up to, not including, its end; an empty region marks a position.
* **Opaque text stays opaque.** Ids (`glue.pay_steps.anyway`), symbols (`PaySteps.pay`) and messages are shown,
  never parsed. When a tool needs part of one, that part becomes a field of its own.

## Vocabulary

What specifications may use: dialects, tag types, step types, parameter types, DocString types, value syntax and
variables. A step type or tag type may say where it is declared, for tools to show and follow:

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
{ "format": 1, "producer": "pickleflow-processor", "fingerprint": "…", "diagnostics": [ … ] }
```

The CLI's `validate --format json` and the MCP server's `pickleflow_validate_feature` give their diagnostics in this
shape.
