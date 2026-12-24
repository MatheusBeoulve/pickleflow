# Extended Gherkin

PickleFlow reads standard Gherkin unchanged and adds a typed, expressive layer on top of it. This page describes what the extended layer adds to the language. Its examples follow the bookstore checkout of the [README](https://github.com/MatheusBeoulve/pickleflow#readme): readers add books to a cart and pay for them.

* [File header](#file-header)
* [Extended tags](#extended-tags)
* [Tag schemas](#tag-schemas)
* [Platform tags](#platform-tags)
* [Tag inheritance](#tag-inheritance)
* [Multiple features per file](#multiple-features-per-file)
* [DocString languages](#docstring-languages)
* [Localized dialects](#localized-dialects)
* [Step patterns and parameter types](#step-patterns-and-parameter-types)
* [Querying specifications](#querying-specifications)
* [Complete example](#complete-example)

---

## File header

A file declares that it uses Extended Gherkin with this header comment before the first keyword:

```gherkin
# extended: true
# language: en
Feature: Checking out
```

`# extended: false` explicitly selects plain standard Gherkin, and either directive can be switched between features in a multi-feature file.

---

## Extended tags

Standard Gherkin tags are bare words (`@smoke`). Extended tags can also carry attributes, written like annotations. They can be placed on a `Feature`, `Rule`, `Scenario` / `Scenario Outline` or `Examples`.

| Form                  | Example                                                                               |
|-----------------------|---------------------------------------------------------------------------------------|
| Flag                  | `@smoke`, `@wip`                                                                      |
| Single value          | `@Epic("Checkout")`, `@Retry(3)`                                                      |
| Named attributes      | `@Retry(maxAttempts = 3, delayMs = 250)`                                              |
| Arrays                | `@Environments(["staging", "prod"])`                                                  |
| Single-value objects  | `@Issues([{ "101" }, { "102" }])`                                                     |
| Nested object         | `@Audit(by = { id = U100, role = 'admin' })`                                          |
| Array of objects      | `@Maintainers([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = "LIMITED" }])` |
| Escaped strings       | `@Retry(reason = "the \"payment provider\" is slow to wake up")`                      |
| Quotes & unquoted     | `'single quotes'`, `"double quotes"`, `unquotedWord`                                  |

### Value rules

* **Quotes and unquoted words**: string, enum, `char` (single character), and `Class` attributes accept double quotes (`"..."`), single quotes (`'...'`), or unquoted words (`FULL`, `Julia`) when the text has no whitespace or tag delimiters (`(`, `)`, `[`, `]`, `{`, `}`, `,`, `=`). Enum constants match case-insensitively and may be qualified with the enum's name (`Mode.READ`). Numbers (`3`, `250L`, `1.5`) must fit the attribute's exact type and range (`byte`, `short`, `int`, `long`, `float`, `double`). Booleans (`true`, `false` in any case), `[...]` arrays, and `{ ... }` objects make up the rest.
* **No `null` values**: tag attributes **cannot be `null`** in a feature file (`@Retry(reason = null)` or `{ name = null }` is rejected as a syntax error). To keep an optional attribute's default, simply omit it.
* **Case sensitivity & shorthands**: tag names and aliases match ignoring case, while attribute names are case-sensitive. A single positional argument (`@Retry(3)`) fills `value`, or the sole attribute if the schema declares only one. An array attribute accepts either `[...]` or a single element (`@Environments("prod")`), though nested objects and multi-element arrays always use `[...]`, such as `@Issues([{ "101" }, { "102" }])` (curly braces `{ ... }` always denote an object, never an array).
* **Nested `{ ... }` objects**: when an attribute expects a structured annotation type, write it with `{ ... }` (`{ key = value, ... }`, empty `{}`, or single positional `{ value }`) rather than a nested `@Tag(...)`. Its schema is inferred automatically from the enclosing attribute, and the nested annotation type itself does not need `@Meta`:

```gherkin
# extended: true
@Maintainers([
  { name = 'Roberto da Silva', access = FULL },
  { name = Julia, access = "LIMITED" }
])
Feature: Managing the catalog
```

### Multiline tags

A tag's attributes can span several lines, which keeps long metadata readable:

```gherkin
# extended: true
@Escalation(
  team = "payments",
  slack = "#payments-alerts",
  tier = 1
)
Feature: Checking out
```

Comments can sit between the attributes; a `#` inside quoted text stays text:

```gherkin
@Escalation(
  team = "payments", # answers for the payment provider
  slack = "#payments-alerts"
)
```

---

## Tag schemas

A tag can be given a schema that defines what it means. A schema declares:

* **The tag's name and aliases**: its canonical name and any alternative names it can be written with. Every tag can declare aliases (such as translations or short names), which validate, bind, complete, hover, and query the exact same way as the primary name.
* **A description**, shown while the specification is being written.
* **Its attributes**: their names, their types, which are required, what their defaults are, and attribute aliases.
* **Where it may appear**: on features, rules, scenarios, examples, or any combination of them. An empty `targets = {}` marks a tag meant only as a nested `{ ... }` object: it is rejected on features, rules, scenarios, and examples (`META_TAG_NOT_ALLOWED_HERE`) and excluded from top-level tag completion.
* **Where it is required**: the elements that must carry it (`required` on `@Meta`), described under [Required tags](#required-tags).
* **Whether it may be repeated** on the same element.
* **Whether it is deprecated**, and why (`deprecatedReason` on `@Meta`, or Java `@Deprecated` on the annotation type when `deprecatedReason` is empty).

A tag with a schema is checked wherever the specification is used—even bare `@Meta` marker tags without `# extended: true`, whereas annotation-style tags (`@Retry(3)`) without `# extended: true` warn with `EXTENDED_SYNTAX_WITHOUT_HEADER`. Unknown attributes, values of the wrong type, missing required attributes, tags in the wrong place, ambiguous tag names shared by multiple `@Meta` types (`META_TAG_AMBIGUOUS`), and deprecated tags are all reported. The code behind a scenario can read the tag's values, and queries can compare them (`@Escalation(tier <= 2)`).

### Attribute aliases & composed `@Meta` tags

An attribute can be an alias of another, so a tag can be written in a short and a long form. When an annotation defines `@AliasFor` between attributes (for example `value` and `maxAttempts`), these two tags mean the same thing:

```gherkin
@Retry(3)
@Retry(maxAttempts = 3)
```

Declaring `@AliasFor` on one side suffices, and specifying both aliased attributes with conflicting values is an error (`META_TAG_INVALID`). Custom annotations can also be meta-annotated with `@Meta` (and override `@Meta` attributes via `@AliasFor(annotation = Meta.class, ...)`); leaving a composed `@AliasFor` attribute at its default preserves the underlying `@Meta` value.

### Strict tags

By default, tags without a schema are ignored while known tags are validated. **Strict tags** is a flag that makes validation report non-provided tag information—unknown tag names (`META_TAG_UNKNOWN`) and undeclared attributes (`META_TAG_UNKNOWN_ATTRIBUTE`)—as either **warnings** or **errors**, depending on how strict mode is configured. Strict mode can also keep allowing plain bare marker flags (such as `@smoke`).

### Required tags

A schema can make its tag mandatory: `required` lists the elements that must carry it. Each such element missing the tag is an error at its keyword (`META_TAG_MISSING`), whether or not strict tags are on. The bookstore's platform team requires every feature to say which team owns it:

```java
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO},
        required = MetaTarget.FEATURE,
        description = "The team that owns this specification")
@Retention(RetentionPolicy.RUNTIME)
public @interface Owner {
    String team();
}
```

```gherkin
# extended: true
@Owner(team = "payments")
Feature: Checking out
```

Tags are inherited, so a tag on an enclosing element counts: with `required = MetaTarget.SCENARIO`, an `@Owner` on the feature or the scenario's rule covers the scenario. A tag can therefore be required on an element it may not annotate itself, as long as one of its `targets` encloses that element; requiring it where no target is or encloses the element is an invalid schema.

Together, strict tags and required tags govern a project's tags: strict tags allow only the declared ones, and required tags make some of them mandatory.

---

## Platform tags

The core Gherkin syntax imposes no hard-coded set of built-in tags; instead, **each platform implementation, runner, or project** can define the typed tags it ships (and translates) using `@Meta` schemas on the JVM (or equivalent `TagType` data elsewhere).

For example, the bookstore's platform team can give `@Retry` a short form, a delay, a reason and translations, and define `@ResourceLock`, `@Maintainer`, and `@Maintainers` as Java annotations:

```java
@Meta(
    description = "Runs a failing scenario again, up to maxAttempts times",
    targets = {MetaTarget.FEATURE, MetaTarget.RULE, MetaTarget.SCENARIO},
    aliases = {"Reintentar", "TentarNovamente"}
)
@Retention(RetentionPolicy.RUNTIME)
public @interface Retry {
    @AliasFor(attribute = "maxAttempts")
    int value() default 3;

    @AliasFor(attribute = "value")
    int maxAttempts() default 3;

    long delayMs() default 0L;

    String reason() default "";
}

@Meta(repeatable = true)
@Retention(RetentionPolicy.RUNTIME)
public @interface ResourceLock {
    enum Mode { READ, WRITE }

    String value();

    Mode mode() default Mode.WRITE;
}

@Meta(targets = {})
@Retention(RetentionPolicy.RUNTIME)
public @interface Maintainer {
    enum Access { FULL, LIMITED }

    String name();

    Access access() default Access.LIMITED;
}

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Maintainers {
    Maintainer[] value();
}
```

With those annotations on the classpath, editors automatically validate both `@Retry(3)` and `@Reintentar(maxAttempts = 3)`, suggest `READ`/`WRITE` for `@ResourceLock("inventory", mode = ...)`, and accept `{ name = 'Roberto da Silva', access = FULL }` and `{ name = Julia, access = "LIMITED" }` inside `@Maintainers([...])`.

---

## Tag inheritance

A scenario's effective tags combine the tags of every element that contains it:

```gherkin
# extended: true
@Owner(team = "payments")
Feature: Checking out

  @Epic("Discounts")
  Rule: Members pay less

    @smoke @Issue("101") @Issue("102")
    Scenario Outline: A <kind> reader pays for "Dune"
      Given I am a <kind> reader
      When I add 2 copies of "Dune" to my cart
      Then my cart total is <total>

      @FromExamples
      Examples:
        | kind   | total |
        | member | 23.38 |
```

The outline's scenarios carry `@Owner`, `@Epic`, `@smoke`, `@Issue("101")`, `@Issue("102")`, and `@FromExamples`.

---

## Multiple features per file

A single `.feature` file may hold several features, which suits groups of small, related specifications:

```gherkin
# extended: true
Feature: Checking out
  Scenario: Paying for the cart
    When I add 2 copies of "The Hobbit" to my cart
    And I check out
    Then my order of 21.00 is confirmed

Feature: Returning a book
  Scenario: Returning a book within 30 days
    Given I bought "Dune" 10 days ago
    When I return "Dune"
    Then I am refunded 12.99
```

Each feature stands on its own: its tags, description, `Background` and scenarios belong to it alone, and nothing of one feature carries into the next.

The file header is shared. `# extended: true` and `# language:` apply to every feature after them. To change one for a later feature, put the header just before that feature (and its tags); the new value then applies from that feature on:

```gherkin
# extended: true
Feature: Checking out
  ...

# language: pt
Funcionalidade: Devolução de livros
  ...
```

---

## DocString languages

A DocString can name the language of its content after the opening delimiter:

```gherkin
When I check out with this payment:
  """json
  {
    "currency": "EUR",
    "amount": 21.00
  }
  """
```

**The host environment** (IDE, editor, or web UI) is responsible for injected-language features inside DocStrings—such as syntax highlighting, completion, snippets, and formatting inside JSON, XML, SQL, or GraphQL blocks—using the content type and document ranges PickleFlow reports for each DocString (`DocStringInjection`).

Content types are not case-sensitive. In addition to host-side editor integration:

* PickleFlow completes known DocString content types right after opening fences (`"""json`, `"""xml`, `"""sql`, or project-declared types).
* Optional JVM extensions (`DocStringLanguage` SPI, outside the core Gherkin libraries) can contribute server-side or CLI content **validation** and **formatting** for content types such as `json`, `xml`, or `sql`.

A DocString with no content type, or with one that no host or extension handles, is treated as plain text.

---

## Localized dialects

`# language:` selects the language of the keywords. English is built in; every other dialect is data a jar on the class path carries, such as `pickleflow-gherkin-dialect-es` and `pickleflow-gherkin-dialect-pt`, found by the code the header names. Any tag schema can define translated tag aliases (such as `@Reintentar` and `@TentarNovamente` for `@Retry`).

```xml
<dependency>
    <groupId>io.github.pickleflow</groupId>
    <artifactId>pickleflow-gherkin-dialect-pt</artifactId>
    <scope>test</scope>
</dependency>
```

A dialect jar holds one file, `pickleflow/dialects/<code>/dialect.json` (a regional code such as `pt-BR` writes its directory `pt_br`), in the vocabulary format: a project can add a dialect of its own the same way.

```gherkin
# extended: true
# language: pt
@TentarNovamente(3)
Funcionalidade: Finalizando a compra
  Cenário: Pagando o carrinho
    Quando eu adiciono 2 exemplares de "O Hobbit" ao carrinho
    E eu finalizo a compra
    Então meu pedido de 21.00 é confirmado
```

---

## Step patterns and parameter types

A step definition matches steps with a **regular expression** or a **step expression**: plain text in which placeholders stand for values. Placeholders are not built into the language. Each one is a **parameter type** that the project's vocabulary declares: how step patterns write it, what text it matches, which part of that text is its value, and what type the value should become. The default set writes them the way Cucumber Expressions do:

| Placeholder                                             | Matches                                                                       | Value type                            |
|---------------------------------------------------------|-------------------------------------------------------------------------------|---------------------------------------|
| `{int}`, `{byte}`, `{short}`, `{long}`, `{biginteger}`  | Whole numbers, such as `-3`                                                   | `int`, `byte`, ..., `BigInteger`      |
| `{float}`, `{double}`, `{bigdecimal}`                   | Decimal numbers, such as `1.5`, `.5` or `1e3`                                 | `float`, `double`, `BigDecimal`       |
| `{word}`                                                | Text without whitespace                                                       | `String`                              |
| `{string}`                                              | Text in `"double"` or `'single'` quotes; the value is the text inside them, in which `\` escapes the next character | `String` |
| `{}`                                                    | Any text, even none                                                           | `any`, decided later                  |

The step expression `I add {int} copies of {string} to my cart` matches `When I add 2 copies of "The \"Annotated\" Hobbit" to my cart` and passes `2` and `The "Annotated" Hobbit`.

Placeholders are explicit. Text written like a placeholder always is one, so a step expression with `{itn}` doesn't match the text `{itn}`: it is a mistake, and the definition is reported and never matches. Nothing else in a step expression is special. There is no optional text, no alternatives and no escaping, so `I add book(s) to my cart` matches only `I add book(s) to my cart`. A regular expression covers those cases.

### Your own notation

A project can declare its own parameter types in place of the defaults, written any way it likes. In vocabulary JSON:

```json
{
  "format": 1,
  "parameterTypes": [
    { "placeholder": "$int", "regexps": ["-?\\d+"], "type": "int" },
    { "placeholder": "$quoted", "regexps": ["\"((?:[^\"\\\\]|\\\\.)*)\""],
      "valueGroup": 1, "escape": "\\", "type": "any" }
  ],
  "stepTypes": [
    { "id": "CheckoutSteps#addCopies", "kind": "WHEN", "pattern": "I add $int copies of $quoted to my cart" }
  ]
}
```

| Field         | Meaning                                                                                                     | When left out |
|---------------|-------------------------------------------------------------------------------------------------------------|---------------|
| `placeholder` | How step patterns write it, and so what the parameter type is known by; unique in the vocabulary           | Required      |
| `regexps`     | The regular expressions its text matches, as alternatives; no anchors (`^`, `$`), backreferences or `(?x)`  | Required      |
| `valueGroup`  | Which capturing group of the matching regular expression holds the value; every alternative must have it    | `0`, the whole match |
| `escape`      | The character that, in the value, stands before a character meant as itself                                 | None          |
| `type`        | The type the value should become, or `any` to leave it to a later stage, such as the step method's parameter | `any`         |
| `description` | What it stands for, shown in hovers and completions                                                         | Empty         |
| `example`     | A text it matches, as a step writes it: completions fill it in, and a value it rejects is told to look like it; it must match one of `regexps` | A sample read from `regexps` |
| `featureDirectories` | The directories whose feature files alone it applies to (see below)                                  | Every feature file |

A `parameterTypes` list is the whole set. The defaults apply only when the list is left out, so a vocabulary that lists only `$int` and `$quoted` has no `{int}`. When nothing closes a placeholder, as with `$name`, the name reads whole: `$intx` is a mistake, not `$int` followed by `x`.

### Limited to some features

A step type or a parameter type can apply to some feature files only, as glue visible to one package does. Its `featureDirectories` name the directories that hold them, relative to a features root, such as `checkout` or `src/test/resources/checkout`. A directory holds a feature file when it ends the file's directory: `checkout` holds `features/checkout/checking-out.feature` but not `features/checkout/returns/returning.feature` or `features/self-checkout/checking-out.feature`. The root itself is written `""`. Because it cannot be told apart from any other directory, it holds every feature file.

Each feature file is read with the step types and parameter types that apply to it. Two parameter types may share a placeholder when at least one is limited, and no directory is listed by both. In a feature file, the placeholder names the one meant there. The parameter type whose directory is known to hold the file comes first, and among those the one whose directory is longest. Next comes one limited only to the root. Last comes one that applies everywhere. A text with no file applies every step type, and each placeholder names the first of its parameter types limited to some directories, or else the one that applies everywhere.

### Regular expressions

Each outermost capturing group of a regular expression passes one argument, and a group inside another is part of it. An optional group that takes no part in the match, such as `(s)?` in `^I add (\d+) book(s)? to my cart$` against `I add 1 book to my cart`, still passes its argument, with no value. So a definition always passes as many arguments as it captures.

### In Scenario Outlines

In a Scenario Outline, or a Scenario with Examples, every placeholder also matches an outline parameter such as `<copies>`, so its steps match before the examples are filled in. Elsewhere, `<copies>` is plain text.

A step that still matches nothing, such as `I add <copies> copies of "Dune" to my cart` against the regular expression `^I add (\d+) copies of "([^"]*)" to my cart$`, is matched once for each row of its Examples, filled in. It is reported as unimplemented only when a filled-in row matches nothing, and the report shows that row's text.

### Problems

A parameter type with a regular expression that does not compile, or that lacks its value group, is reported when the vocabulary is read. So is a step pattern that names a parameter type the vocabulary lacks. Each is reported at its own entry and left out. Because a vocabulary may come from anywhere, a definition that needs more than a million character reads to match one step counts as not matching it, so a runaway regular expression cannot hang an editor or a run.

---

## Querying specifications

Because tags are typed, specifications can be selected by their metadata, for example to choose which scenarios to run:

```
@smoke AND @Retry(maxAttempts >= 2 OR delayMs > 0) AND NOT @wip
@smoke feature:"Checking out" file:**/checkout/** and not is:outline
@Owner(team = "payments") OR @Retry(reason ~= "^the")
@Escalation(team = "payments", tier <= 2)
@Audit(by.role = admin) AND @Audit(by = { id = U100, role = admin })
@Maintainers({ name = Julia AND (access = FULL OR access = LIMITED) }) AND @Issues({ "101" })
@Maintainers({ NOT access = FULL })
```

| Term                                      | Matches                                                                                           |
|-------------------------------------------|---------------------------------------------------------------------------------------------------|
| `@tag`, `@tag(value)`                     | A tag, optionally with attribute comparisons `=`, `!=`, `>`, `>=`, `<`, `<=`, `~=` (pattern)       |
| `@tag(attr.path = value)`                 | Nested fields along a dotted attribute path (including across arrays of objects)                  |
| `@tag({ ... })`, `@tag(attr = { ... })`   | A `{ ... }` object (or element of an array of objects) matching a single-object boolean predicate |
| `feature:`, `rule:`, `scenario:`, `step:` | Element names (quoted, or with `*` wildcards)                                                     |
| `file:`                                   | The feature's file: its name, its path or its URI                                                 |
| `is:outline`, `is:scenario`               | The kind of scenario                                                                              |
| Bare words, `"quoted text"`               | Free text: the scenario's name or its feature's                                                   |

A name, text or file pattern ignores case. Without `*` or `?` it matches what holds it, so `pay` matches `Repaying a refund`; with them it is a glob matching the whole of it, `*` standing for any run of characters, `/` included, and `?` for one, so `pay*` matches `Paying for the cart` only, and `file:**/checkout/**` every file under a `checkout` directory.

Operators: `AND` / `and` / `&&`, `OR` / `or` / `||`, `NOT` / `not` / `!`, parentheses, and an implicit `AND` between adjacent terms. Inside `@Tag(...)` and `{ ... }`, the same boolean operators work and `,` is shorthand for `AND`; wrap groups in `(...)` rather than mixing `,` and `OR` at the same level.

---

## Complete example

```gherkin
# extended: true
# language: en
@Epic("Checkout")
@Owner(team = "payments")
@Escalation(
  team = "payments",
  slack = "#payments-alerts",
  tier = 1
)
Feature: Checking out
  As a reader
  I want to pay for the books in my cart
  So that they are shipped to me

  Background:
    Given the catalog has these books:
      | title      | price | stock |
      | Dune       | 12.99 | 5     |
      | The Hobbit | 10.50 | 3     |

  @smoke
  Scenario Outline: The cart adds up the copies
    When I add <copies> copies of "Dune" to my cart
    Then my cart total is <total>

    Examples:
      | copies | total |
      | 1      | 12.99 |
      | 3      | 38.97 |

  @Jira("SHOP-402")
  @Issues([{ "101" }, { "102" }])
  @Retry(maxAttempts = 3, delayMs = 250, reason = "the payment provider is slow to wake up")
  @ResourceLock("inventory")
  @Environments(["staging", "prod"])
  Scenario: Paying while the payment provider wakes up
    When I add 2 copies of "The Hobbit" to my cart
    And I check out with this payment:
      """json
      {
        "currency": "EUR",
        "amount": 21.00
      }
      """
    Then my order of 21.00 is confirmed
    And "The Hobbit" has 1 copies left
```
