# Extended Gherkin

PickleFlow reads standard Gherkin unchanged and adds a typed, expressive layer on top of it. This page describes what the extended layer adds to the language.

* [File header](#file-header)
* [Extended tags](#extended-tags)
* [Tag schemas](#tag-schemas)
* [Platform tags](#platform-tags)
* [Tag inheritance](#tag-inheritance)
* [Multiple features per file](#multiple-features-per-file)
* [DocString languages](#docstring-languages)
* [Placeholders `${...}`](#placeholders-)
* [Expressions `#{...}`](#expressions-)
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
Feature: Checkout
```

`# extended: false` explicitly selects plain standard Gherkin, and either directive can be switched between features in a multi-feature file.

---

## Extended tags

Standard Gherkin tags are bare words (`@smoke`). Extended tags can also carry attributes, written like annotations. They can be placed on a `Feature`, `Rule`, `Scenario` / `Scenario Outline` or `Examples`.

| Form                  | Example                                                                               |
|-----------------------|---------------------------------------------------------------------------------------|
| Flag                  | `@Smoke`, `@wip`                                                                      |
| Single value          | `@Epic("Payments")`, `@Retry(3)`                                                      |
| Named attributes      | `@Retry(maxAttempts = 3, delayMs = 250)`                                              |
| Arrays                | `@Environments(["staging", "prod"])`                                                  |
| Single-value objects  | `@Issues([{ "1" }, { "2" }])`                                                         |
| Nested object         | `@Audit(by = { id = U100, role = 'admin' })`                                          |
| Array of objects      | `@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = "LIMITED" }])` |
| Escaped strings       | `@Retry(reason = "flaky \"external\" service")`                                       |
| Quotes & unquoted     | `'single quotes'`, `"double quotes"`, `unquotedWord`                                  |

### Value rules

* **Quotes and unquoted words**: string, enum, `char` (single character), and `Class` attributes accept double quotes (`"..."`), single quotes (`'...'`), or unquoted words (`FULL`, `Julia`) when the text has no whitespace or tag delimiters (`(`, `)`, `[`, `]`, `{`, `}`, `,`, `=`). Enum constants match case-insensitively and may be qualified with the enum's name (`Mode.READ`). Numbers (`3`, `250L`, `1.5`) must fit the attribute's exact type and range (`byte`, `short`, `int`, `long`, `float`, `double`). Booleans (`true`, `false` in any case), `[...]` arrays, and `{ ... }` objects make up the rest.
* **No `null` values**: tag attributes **cannot be `null`** in a feature file (`@Retry(reason = null)` or `{ name = null }` is rejected as a syntax error). To keep an optional attribute's default, simply omit it.
* **Case sensitivity & shorthands**: tag names and aliases match ignoring case, while attribute names are case-sensitive. A single positional argument (`@Retry(3)`) fills `value`, or the sole attribute if the schema declares only one. An array attribute accepts either `[...]` or a single element (`@Environments("prod")`), though nested objects and multi-element arrays always use `[...]`, such as `@Issues([{ "1" }, { "2" }])` (curly braces `{ ... }` always denote an object, never an array).
* **Nested `{ ... }` objects**: when an attribute expects a structured annotation type, write it with `{ ... }` (`{ key = value, ... }`, empty `{}`, or single positional `{ value }`) rather than a nested `@Tag(...)`. Its schema is inferred automatically from the enclosing attribute, and the nested annotation type itself does not need `@Meta`:

```gherkin
@Owners([
  { name = 'Roberto da Silva', access = FULL },
  { name = Julia, access = "LIMITED" }
])
Feature: Account Access
```

### Multiline tags

A tag's attributes can span several lines, which keeps long metadata readable:

```gherkin
@Owner(
  team = "checkout-core",
  slack = "#payments-alerts",
  tier = 1
)
Feature: Resilient Card Checkout
```

Comments can sit between the attributes; a `#` inside quoted text stays text:

```gherkin
@Owner(
  team = "checkout-core", # owns the payment flow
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

A tag with a schema is checked wherever the specification is used—even bare `@Meta` marker tags without `# extended: true`, whereas annotation-style tags (`@Retry(3)`) without `# extended: true` warn with `EXTENDED_SYNTAX_WITHOUT_HEADER`. Unknown attributes, values of the wrong type, missing required attributes, tags in the wrong place, ambiguous tag names shared by multiple `@Meta` types (`META_TAG_AMBIGUOUS`), and deprecated tags are all reported. The code behind a scenario can read the tag's values, and queries can compare them (`@Owner(tier <= 2)`).

### Attribute aliases & composed `@Meta` tags

An attribute can be an alias of another, so a tag can be written in a short and a long form. When an annotation defines `@AliasFor` between attributes (for example `value` and `maxAttempts`), these two tags mean the same thing:

```gherkin
@Retry(3)
@Retry(maxAttempts = 3)
```

Declaring `@AliasFor` on one side suffices, and specifying both aliased attributes with conflicting values is an error (`META_TAG_INVALID`). Custom annotations can also be meta-annotated with `@Meta` (and override `@Meta` attributes via `@AliasFor(annotation = Meta.class, ...)`); leaving a composed `@AliasFor` attribute at its default preserves the underlying `@Meta` value.

### Strict tags

By default, tags without a schema are ignored while known tags are validated. **Strict tags** is a flag that makes validation report non-provided tag information—unknown tag names (`META_TAG_UNKNOWN`) and undeclared attributes (`META_TAG_UNKNOWN_ATTRIBUTE`)—as either **warnings** or **errors**, depending on how the host or project configures strict mode. Hosts can also keep strict mode while still allowing plain bare marker flags (such as `@smoke`).

In IntelliJ IDEA, strict tags are set under **Settings › Languages & Frameworks › Extended Gherkin**. The same page can read them from a properties file instead (by default `src/test/resources/junit-platform.properties`, relative to the project directory), which is read again whenever it is saved:

```properties
# off | warning | error
pickleflow.tags.strict = error
# whether plain flags such as @smoke stay allowed when strict
pickleflow.tags.allow-flags = true
```

A key the file does not set, or sets to another value, keeps the value chosen on the settings page.

### Required tags

A schema can make its tag mandatory: `required` lists the elements that must carry it. Each such element missing the tag is an error at its keyword (`META_TAG_MISSING`), whether or not strict tags are on, with a quick fix that adds the tag (with placeholders for its required attributes) on a line above the innermost element that may carry it.

```java
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, required = MetaTarget.FEATURE)
public @interface Owner {
    String team();
}
```

Tags are inherited, so a tag on an enclosing element counts: with `required = MetaTarget.SCENARIO`, an `@Owner` on the feature or the scenario's rule covers the scenario. A tag can therefore be required on an element it may not annotate itself, as long as one of its `targets` encloses that element; requiring it where no target is or encloses the element is an invalid schema.

Together, strict tags and required tags govern a project's tags: strict tags allow only the declared ones, and required tags make some of them mandatory.

---

## Platform tags

The core Gherkin syntax imposes no hard-coded set of built-in tags; instead, **each platform implementation, runner, or project** can define the typed tags it ships (and translates) using `@Meta` schemas on the JVM (or equivalent `TagType` data elsewhere).

For example, a JVM test platform can define `@Retry`, `@ResourceLock`, `@Owner`, and `@Owners` as Java annotations:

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
public @interface Owner {
    enum Access { FULL, LIMITED }

    String name();

    Access access() default Access.LIMITED;
}

@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@Retention(RetentionPolicy.RUNTIME)
public @interface Owners {
    Owner[] value();
}
```

With those annotations on the classpath, editors automatically validate both `@Retry(3)` and `@Reintentar(maxAttempts = 3)`, suggest `READ`/`WRITE` for `@ResourceLock(mode = ...)`, and accept `{ name = 'Roberto da Silva', access = FULL }` and `{ name = Julia, access = "LIMITED" }` inside `@Owners([...])`.

---

## Configuration bindings

A `@Meta` tag can bind configuration to the nodes that carry it. `@ConfiguredBy` names a
`io.pickleflow.platform.api.Configurer` with a public constructor taking the tag annotation (or a public
no-argument constructor):

```java
@Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
@ConfiguredBy(ShopConfigurer.class)
@Retention(RetentionPolicy.RUNTIME)
public @interface Shop {
    String profile() default "default";
}

public final class ShopConfigurer implements Configurer {
    public ShopConfigurer(Shop tag) { ... }

    @Override
    public void configure(ConfigurationScope scope) {
        ShopClient client = new ShopClient(...);
        scope.lifetime().addInstance(ShopClient.class, client);
        scope.lifetime().onClose(client); // closed when the scope ends
        scope.lifetime().addInstance(Configuration.class, layeredConfiguration);
        scope.lifetime().addInstance(ExpressionEngine.class, scopedExpressionEngine);
    }
}
```

The configurer runs inside each matching scope's lifetime before its arounds and children. The tag can be placed on
a feature, rule, or scenario, and descendants inherit the configured environment. A `@Where` on the tag annotation
itself narrows where its configurers apply; the `@Where` and tags of the package the tag is declared in do not. A later-scoped `Configuration`
registered in the lifetime is used by placeholder/expression lookups for that scope, and an `ExpressionEngine`
registered there is used to evaluate that scope's expressions (falling back to the run's engine).

A registered instance is not closed with the scope: hand what the configurer opens to `Lifetime.onClose`, and the
lifetime closes it after the scope's own objects, in reverse order. The configurer runs again for each attempt of a
retried scope. A placeholder or expression in the tag, such as `@Shop(profile = "${shop.profile}")`, is resolved
before the configurer is constructed.

`@ConfiguredBy` can also be bound by a query instead of a tag. Put it with `@Where` on any class or method:

```java
@Where("@payments and not @wip")
@ConfiguredBy(PaymentsConfigurer.class)
final class PaymentsBinding {}
```

That form uses the same `GlueFilter` rules as steps and arounds: `@Where` expressions and `@Meta` tag annotations
combine with `AND`, and enclosing type/package filters apply. `@Where` and `@ConfiguredBy` can be composed into an
annotation of your own, such as `@Payments`; it binds where it is used, as on `PaymentsBinding` above, and declaring
it alone binds nothing. Query-bound configurers use a public no-argument
constructor and apply to each matching scenario.

An annotation meta-annotated with `@Where` may expose an attribute that overrides `Where.value()` through
`@AliasFor`; that attribute must declare a default so the annotation can be used bare. The processor reports an error
otherwise.

---

## Tag inheritance

A scenario's effective tags combine the tags of every element that contains it:

```gherkin
@Domain("Billing")
Feature: Pricing

  @RuleTag("Discounts")
  Rule: Discounts stack

    @Smoke @Issue("1") @Issue("2")
    Scenario Outline: Discount for <kind>
      Then the total is <total>

      @FromExamples
      Examples:
        | kind   | total |
        | member | 90    |
```

The outline's scenarios carry `@Domain`, `@RuleTag`, `@Smoke`, `@Issue("1")`, `@Issue("2")`, and `@FromExamples`.

---

## Multiple features per file

A single `.feature` file may hold several features, which suits groups of small, related specifications:

```gherkin
# extended: true
Feature: Account Registration
  Scenario: Successful registration
    Given a new visitor
    When they register with a valid email
    Then the account is created

Feature: Password Recovery
  Scenario: Reset via verified email
    Given a registered user
    When they request a password reset
    Then a reset link is emailed
```

Each feature stands on its own: its tags, description, `Background` and scenarios belong to it alone, and nothing of one feature carries into the next.

The file header is shared. `# extended: true` and `# language:` apply to every feature after them. To change one for a later feature, put the header just before that feature (and its tags); the new value then applies from that feature on:

```gherkin
# extended: true
Feature: Account Registration
  ...

# language: pt
Funcionalidade: Recuperação de senha
  ...
```

---

## DocString languages

A DocString can name the language of its content after the opening delimiter:

```gherkin
When the customer submits payment with payload:
  """json
  {
    "currency": "USD",
    "amount": 149.99
  }
  """
```

**The host environment** (IDE, editor, or web UI) is responsible for injected-language features inside DocStrings—such as syntax highlighting, completion, snippets, and formatting inside JSON, XML, SQL, or GraphQL blocks—using the content type and document ranges PickleFlow reports for each DocString (`DocStringInjection`).

Content types are not case-sensitive. In addition to host-side editor integration:

* PickleFlow completes known DocString content types right after opening fences (`"""json`, `"""xml`, `"""sql`, or project-declared types).
* Optional JVM extensions (`DocStringLanguage` SPI, outside the core Gherkin libraries) can contribute server-side or CLI content **validation** and **formatting** for content types such as `json`, `xml`, or `sql`.

A DocString with no content type, or with one that no host or extension handles, is treated as plain text. Placeholders and expressions work in DocStrings of every language.

---

## Placeholders `${...}`

Placeholders insert configured values into names, step text, DataTable cells, DocStrings and tag attributes.

```gherkin
@Environment("${env.target:staging}")
Scenario: Pays by card on ${env.target:staging}
  Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
```

* `${key}` is replaced by the value of `key`.
* `${key:default}` uses `default` when `key` has no value.
* A placeholder with no value and no default is left in the text unchanged.

Values come from the running scenario (`${scenario.name}`, `${feature.name}`, `${rule.name}`) and from the project's configuration.

### Resolution order

Names and steps are resolved in this order:

1. Scenario Outline parameters: `<column>` from the current Examples row.
2. Placeholders: `${...}`.
3. Expressions: `#{...}`.

So an Examples column can feed a placeholder key, and a placeholder can feed an expression.

---

## Expressions `#{...}`

Expressions compute values while a scenario runs. Like placeholders, they can be used in names, step text, DataTable cells, DocStrings and tag attributes:

```gherkin
@Timeout("#{#timeoutMs}")
Scenario: Pays by card in #{#feature.name}
  Given a cart for customer "#{#scenario.name}" with total 149.99
```

A tag attribute written as a single expression or placeholder (using the project's configured delimiters, `${...}` and `#{...}` by default) takes the evaluated value with its runtime type, so when `timeoutMs` is a number, `@Timeout("#{#timeoutMs}")` holds that number, not text. Because expressions and placeholders are runtime-only, static validation defers type checking for dynamic attributes (unless static text is written where a `{ ... }` object is expected) and allows step-expression parameters to match dynamic value spans, while validating resolved values after runtime interpolation. An attribute that holds mixed literal text and expressions is text.

The names of features, rules, backgrounds, scenarios and Examples are resolved too. An element's name is resolved before what it holds, so `#scenario.name` in a step reads the resolved name. A name can use the elements around it but not its own: a feature name can't use `#feature`, a rule name can use `#feature` but not `#rule`, and a scenario name can use `#feature` and `#rule` but not `#scenario`.

A `Background` runs for every scenario of its feature or rule, and `#scenario` in a background step is the scenario running it:

```gherkin
Feature: Checkout
  Background:
    Given a cart named "#{#scenario.name}"

  Scenario: Pays by card
    Then the cart "Pays by card" is paid
```

### Variables

| Variable          | Value                                                |
|-------------------|------------------------------------------------------|
| `#scenario`       | The running scenario (`#scenario.name`)              |
| `#feature`        | Its feature (`#feature.name`)                        |
| `#rule`           | Its rule, when inside one (`#rule.name`)             |
| `#status`         | The scenario's status, once known                    |
| `#<name>`         | Any value stored in the scenario's state             |

### Expression languages

The expression language can be chosen per project. A richer expression language adds operators, conditions
(`#isCI ? 60 : 15`), fallbacks (`?:`), safe navigation (`?.`) and, with `pickleflow.expression.restricted=false`,
calls into the application under test:

```gherkin
When the customer submits payment with payload:
  """json
  {
    "idempotencyKey": "#{@idGenerator.nextKey(#scenario.name)}"
  }
  """
```

Expressions are **restricted by default**: SpEL evaluates them with `SimpleEvaluationContext`, so specifications can
use variables, literals, operators and read-only property/map access but cannot reference Java types, call
constructors, use reflection or reach Spring beans (for example `#{T(java.lang.Runtime).getRuntime()}` and
`#{@idGenerator.nextKey(...)}` are rejected). A project that deliberately needs the full SpEL sets the configuration
property `pickleflow.expression.restricted=false`; treat its feature files as code and review them like source
changes. The setting applies to runner expression evaluation and to CEL's restricted options when the CEL engine is
used.

### Other delimiters

`${key:default}` and `#{expression}` are the default way to write values. A project can choose other delimiters, and another default separator, for placeholders and expressions alike, for example to avoid a clash with a template language its specifications carry:

```gherkin
Given the payment gateway endpoint is "{{gateway.url|https://sandbox.payments.internal}}"
And a cart for customer "<%= #scenario.name %>"
```

Either kind can also be turned off, such as expressions for projects that only want placeholders. Everything else on this page works the same with other delimiters: placeholders nest, quotes inside an expression hide its delimiters, and values resolve in the same order. Specifications are read with the delimiters their project chooses, so a project that changes them changes them for all of its specifications and tools.

---

## Localized dialects

`# language:` selects the language of the keywords. English is built in; every other dialect is data a jar on the class path carries, such as `pickleflow-gherkin-dialect-es` and `pickleflow-gherkin-dialect-pt`, which the processor, the runtime and the IntelliJ plugin find by the code the header names. Any tag schema can define translated tag aliases (such as `@Reintentar` and `@TentarNovamente` for `@Retry`).

```xml
<dependency>
    <groupId>io.github.matheusbeoulve.pickleflow</groupId>
    <artifactId>pickleflow-gherkin-dialect-pt</artifactId>
    <scope>test</scope>
</dependency>
```

A dialect jar holds one file, `pickleflow/dialects/<code>/dialect.json` (a regional code such as `pt-BR` writes its directory `pt_br`), in the vocabulary format: a project can add a dialect of its own the same way.

```gherkin
# extended: true
# language: pt
@TentarNovamente(3)
Funcionalidade: Pagamento com cartão
  Cenário: Pagamento aprovado
    Dado um carrinho com total 149,99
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

The step expression `I add {int} items named {string}` matches `Given I add 3 items named "Lamp \"XL\""` and passes `3` and `Lamp "XL"`.

Placeholders are explicit. Text written like a placeholder always is one, so a step expression with `{itn}` doesn't match the text `{itn}`: it is a mistake, and the definition is reported and never matches. Nothing else in a step expression is special. There is no optional text, no alternatives and no escaping, so `I have cucumber(s)` matches only `I have cucumber(s)`. A regular expression covers those cases.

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
    { "id": "Cart#add", "kind": "GIVEN", "pattern": "I add $int items named $quoted" }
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

A `parameterTypes` list is the whole set. The defaults apply only when the list is left out, so a vocabulary that lists only `$int` and `$quoted` has no `{int}`. When nothing closes a placeholder, as with `$name`, the name reads whole: `$intx` is a mistake, not `$int` followed by `x`.

### Regular expressions

Each outermost capturing group of a regular expression passes one argument, and a group inside another is part of it. An optional group that takes no part in the match, such as `(s)?` in `^I have (\d+) coin(s)?$` against `I have 1 coin`, still passes its argument, with no value. So a definition always passes as many arguments as it captures.

### In Scenario Outlines

In a Scenario Outline, or a Scenario with Examples, every placeholder also matches an outline parameter such as `<count>`, so its steps match before the examples are filled in. Elsewhere, `<count>` is plain text.

A step that still matches nothing, such as `I have <count> coins` against the regular expression `^I have (\d+) coins$`, is matched once for each row of its Examples, filled in. It is reported as unimplemented only when a filled-in row matches nothing, and the report shows that row's text.

### Problems

A parameter type with a regular expression that does not compile, or that lacks its value group, is reported when the vocabulary is read. So is a step pattern that names a parameter type the vocabulary lacks. Each is reported at its own entry and left out. Because a vocabulary may come from anywhere, a definition that needs more than a million character reads to match one step counts as not matching it, so a runaway regular expression cannot hang an editor or a run.

---

## Querying specifications

Because tags are typed, specifications can be selected by their metadata, for example to choose which scenarios to run:

```
@Smoke AND @Retry(maxAttempts >= 2 OR critical = true) AND NOT @wip
@smoke feature:Checkout file:**/billing/** and not is:outline
@Owner(team = "checkout-core", tier <= 2) OR @Retry(reason ~= "^net")
@Audit(by.role = admin) AND @Audit(by = { id = U100, role = admin })
@Owners({ name = Julia AND (access = FULL OR access = LIMITED) }) AND @Issues({ "101" })
@Owners({ NOT access = FULL })
```

| Term                                      | Matches                                                                                           |
|-------------------------------------------|---------------------------------------------------------------------------------------------------|
| `@tag`, `@tag(value)`                     | A tag, optionally with attribute comparisons `=`, `!=`, `>`, `>=`, `<`, `<=`, `~=` (pattern)       |
| `@tag(attr.path = value)`                 | Nested fields along a dotted attribute path (including across arrays of objects)                  |
| `@tag({ ... })`, `@tag(attr = { ... })`   | A `{ ... }` object (or element of an array of objects) matching a single-object boolean predicate |
| `feature:`, `rule:`, `scenario:`, `step:` | Element names (quoted, or with `*` wildcards)                                                     |
| `file:`                                   | File paths (globs)                                                                                |
| `is:outline`, `is:scenario`               | The kind of scenario                                                                              |
| Bare words, `"quoted text"`               | Free-text search                                                                                  |

Operators: `AND` / `and` / `&&`, `OR` / `or` / `||`, `NOT` / `not` / `!`, parentheses, and an implicit `AND` between adjacent terms. Inside `@Tag(...)` and `{ ... }`, the same boolean operators work and `,` is shorthand for `AND`; wrap groups in `(...)` rather than mixing `,` and `OR` at the same level.

---

## Complete example

```gherkin
# extended: true
# language: en
@Epic("Payments")
@Owner(
  team = "checkout-core",
  slack = "#payments-alerts",
  tier = 1
)
Feature: Resilient Card Checkout
  As a shopper
  I want card payments to recover from transient gateway timeouts
  So that my order completes reliably

  Background:
    Given the payment gateway endpoint is "${gateway.url:https://sandbox.payments.internal}"
    And the gateway health check is active

  @Smoke
  @Jira("PAY-402")
  @Issues([{ "101" }, { "102" }])
  @Retry(maxAttempts = 3, delayMs = 250)
  @Timeout(30000)
  @Environments(["staging", "prod"])
  Scenario: Recover from a single gateway timeout
    Given a cart for customer "#{#scenario.name}" with total 149.99
    And the following payment items:
      | sku       | quantity | unitPrice |
      | SUB-PRO-1 | 1        | 149.99    |
    When the customer submits payment with payload:
      """json
      {
        "currency": "${checkout.currency:USD}",
        "amount": 149.99,
        "idempotencyKey": "#{@idGenerator.nextKey(#scenario.name)}"
      }
      """
    Then the payment status should be "AUTHORIZED"
    And the audit log should record attempt count 2
```
