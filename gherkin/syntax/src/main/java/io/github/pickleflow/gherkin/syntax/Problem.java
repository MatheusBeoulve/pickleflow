package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.Diagnostic.Severity;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What is wrong in a text: the stable code tools act on. A {@link Diagnostic} names its problem, the arguments
 * describing it (listed on each constant) and where it is; {@link #message(Map, Map)} words it in English, but a tool
 * may word it itself, translate it, or offer a fix by its problem.
 *
 * <p>An argument is a text unless its constant calls it a list: a list argument is one of
 * {@link Diagnostic#lists()}, never packed into one text. An {@code expected} list holds token kinds
 * ({@code COMMA}, {@code RPAREN}), {@code VALUE} standing for any attribute value.</p>
 *
 * @since 0.1.0
 */
public enum Problem {

    // Structure

    /** A header where it cannot go. Arguments: {@code keyword} ({@code feature}, {@code rule}, {@code background},
     * {@code scenario}, {@code outline} or {@code examples}). */
    UNEXPECTED_HEADER(Severity.ERROR, "A header where it cannot go",
            "",
            text("keyword", "the header: feature, rule, background, scenario, outline or examples")),
    /** A step outside a Background or Scenario. Arguments: {@code text}. */
    UNEXPECTED_STEP(Severity.ERROR, "A step outside a Background or Scenario", "", text("text", "the step's text")),
    /** A table where it cannot go. */
    UNEXPECTED_TABLE(Severity.ERROR, "A table where it cannot go", ""),
    /** A DocString where it cannot go. */
    UNEXPECTED_DOCSTRING(Severity.ERROR, "A DocString where it cannot go", ""),
    /** A line of text that is no description and no step. Arguments: {@code text}. */
    UNEXPECTED_TEXT(Severity.ERROR, "A line of text that is no description and no step", "", text("text", "the line")),
    /** A Background after the scenarios or rules, or a second one; related: the first Background, if any.
     * Arguments: {@code scope} ({@code feature} or {@code rule}). */
    BACKGROUND_MISPLACED(Severity.ERROR, "A Background after the scenarios or rules, or a second one",
            "the first Background, if any",
            text("scope", "where it is: feature or rule")),
    /** A step after its scenario's Examples; related: the first Examples. */
    STEP_AFTER_EXAMPLES(Severity.ERROR, "A step after its scenario's Examples", "the first Examples"),
    /** A second DocString or table of a step; related: its first one. */
    ARGUMENT_REPEATED(Severity.ERROR, "A second DocString or table of a step", "its first one"),
    /** A DocString or table with no step before it. */
    ARGUMENT_WITHOUT_STEP(Severity.ERROR, "A DocString or table with no step before it", ""),
    /** A table row that does not start and end with {@code |}. */
    ROW_NOT_CLOSED(Severity.ERROR, "A table row that does not start and end with |", ""),
    /** A table row of another width than the table's first; related: the first row. Arguments: {@code cells}, the
     * row's, and {@code width}, the table's. */
    ROW_WIDTH(Severity.ERROR, "A table row of another width than the table's first",
            "the first row",
            text("cells", "the row's number of cells"),
            text("width", "the table's number of cells")),
    /** A DocString with no closing fence: it runs to the end of the text. Arguments: {@code fence}. */
    DOCSTRING_NOT_CLOSED(Severity.ERROR, "A DocString with no closing fence: it runs to the end of the text",
            "",
            text("fence", "the opening fence")),
    /** Tags with no feature, rule, scenario or examples after them; related: what follows them, if anything. */
    TAGS_WITHOUT_ELEMENT(Severity.ERROR, "Tags with no feature, rule, scenario or examples after them",
            "what follows them, if anything"),
    /** Tags before a Background; related: the tags. */
    TAGS_ON_BACKGROUND(Severity.ERROR, "Tags before a Background", "the tags"),

    // File header

    /** A {@code # language:} naming no known dialect. Arguments: {@code language}, and the list {@code known}, the
     * known language codes. */
    UNKNOWN_LANGUAGE(Severity.ERROR, "A # language: naming no known dialect",
            "",
            text("language", "the language named"),
            list("known", "the known language codes")),
    /** A {@code # extended:} that is neither {@code true} nor {@code false}. Arguments: {@code value}. */
    EXTENDED_FLAG_INVALID(Severity.ERROR, "A # extended: that is neither true nor false",
            "",
            text("value", "the value given")),

    // Tags

    /** An Extended Gherkin tag whose brackets or quotes stay open to the next header or the end of the text. */
    TAG_NOT_CLOSED(Severity.ERROR,
            "An Extended Gherkin tag whose brackets or quotes stay open to the next header or the end of the"
            + " text",
            ""),
    /** Two tags with no whitespace between them. */
    TAGS_NOT_SEPARATED(Severity.ERROR, "Two tags with no whitespace between them", ""),
    /** A word among tags that is no tag. Arguments: {@code text}. */
    NOT_A_TAG(Severity.ERROR, "A word among tags that is no tag", "", text("text", "the word")),
    /** An {@code @} with no name. */
    TAG_WITHOUT_NAME(Severity.ERROR, "An @ with no name", ""),
    /** An attribute given twice in one tag; related: its first. Arguments: {@code name}. */
    ATTRIBUTE_REPEATED(Severity.ERROR, "An attribute given twice in one tag",
            "its first",
            text("name", "the attribute")),
    /** A tag ending before what it needs. Arguments: the list {@code expected}. */
    TAG_INCOMPLETE(Severity.ERROR, "A tag ending before what it needs",
            "",
            list("expected", "the token kinds it needs, VALUE standing for any attribute value")),
    /** A token of a tag where another is needed. Arguments: the list {@code expected}, and {@code found}, the token's
     * text. */
    UNEXPECTED_TOKEN(Severity.ERROR, "A token of a tag where another is needed",
            "",
            list("expected", "the token kinds it needs, VALUE standing for any attribute value"),
            text("found", "the token's text")),
    /** {@code null} as an attribute value. */
    NULL_VALUE(Severity.ERROR, "null as an attribute value", ""),
    /** A string value with no closing quote. */
    STRING_NOT_CLOSED(Severity.ERROR, "A string value with no closing quote", ""),
    /** An escape a string cannot have, such as <code>&#92;q</code> or an incomplete <code>&#92;u</code>. Arguments:
     * {@code escape}. */
    ESCAPE_INVALID(Severity.ERROR, "An escape a string cannot have", "", text("escape", "the escape")),
    /** A list or object nested deeper in a tag value than a tag value may nest, at its opening bracket. Arguments:
     * {@code max}, how deep values may nest. */
    TAG_TOO_DEEP(Severity.ERROR, "A list or object nested deeper in a tag value than a tag value may nest",
            "",
            text("max", "how deep values may nest")),

    // What the class path adds

    /** A tag no {@code @Meta} type declares, with strict tags. Arguments: {@code tag}. */
    META_TAG_UNKNOWN(Severity.ERROR, "A tag no @Meta type declares, with strict tags",
            "",
            text("tag", "the tag's name")),
    /** A tag name or alias declared by more than one {@code @Meta} type. Arguments: {@code tag}, and the list {@code types},
     * the conflicting type ids. */
    META_TAG_AMBIGUOUS(Severity.ERROR, "A tag name or alias declared by more than one @Meta type",
            "",
            text("tag", "the tag's name"),
            list("types", "the conflicting type ids")),
    /** A tag attribute its {@code @Meta} type does not declare. Arguments: {@code tag}, {@code attribute}. */
    META_TAG_UNKNOWN_ATTRIBUTE(Severity.ERROR, "A tag attribute its @Meta type does not declare",
            "",
            text("tag", "the tag's name"),
            text("attribute", "the attribute")),
    /** A tag on an element its {@code @Meta} type does not allow. Arguments: {@code tag}, {@code target} (a
     * {@code MetaTarget}), and the list {@code allowed}, the allowed targets. */
    META_TAG_NOT_ALLOWED_HERE(Severity.ERROR, "A tag on an element its @Meta type does not allow",
            "",
            text("tag", "the tag's name"),
            text("target", "the element: FEATURE, RULE, SCENARIO or EXAMPLES"),
            list("allowed", "the elements it is allowed on")),
    /** A tag given twice on one element although it does not repeat. Arguments: {@code tag}. */
    META_TAG_REPEATED(Severity.ERROR, "A tag given twice on one element although it does not repeat",
            "",
            text("tag", "the tag's name")),
    /** A tag whose values do not bind to its {@code @Meta} type for another reason than one attribute. Arguments:
     * {@code tag}, and {@code reason}, what binding said. */
    META_TAG_INVALID(Severity.ERROR, "A tag whose values do not bind to its @Meta type for another reason than one attribute",
            "",
            text("tag", "the tag's name"),
            text("reason", "what binding said")),
    /** A required attribute a tag does not give, at the tag. Arguments: {@code tag}, {@code attribute}. */
    META_TAG_ATTRIBUTE_MISSING(Severity.ERROR, "A required attribute a tag does not give",
            "",
            text("tag", "the tag's name"),
            text("attribute", "the attribute")),
    /** An attribute value its type does not take, at the value. Arguments: {@code tag}, {@code attribute},
     * {@code expected} (its type as the schema writes it, such as {@code int} or {@code Mode}), the list {@code allowed}
     * (an enum's constants; empty otherwise), {@code found}, the value given, and {@code reason}, what
     * reading it said. */
    META_TAG_ATTRIBUTE_INVALID(Severity.ERROR, "An attribute value its type does not take",
            "",
            text("tag", "the tag's name"),
            text("attribute", "the attribute"),
            text("expected", "its type as the schema writes it, such as int or Mode"),
            list("allowed", "an enum's constants; empty otherwise"),
            text("found", "the value given"),
            text("reason", "what reading it said")),
    /** A tag whose {@code @Meta} type is deprecated. Arguments: {@code tag}, {@code reason}. */
    META_TAG_DEPRECATED(Severity.WARNING, "A tag whose @Meta type is deprecated",
            "",
            text("tag", "the tag's name"),
            text("reason", "why, and what to use instead")),
    /** An element missing a tag its {@code @Meta} type requires on every element of its kind, neither on it nor on an
     * enclosing element, at the element's keyword. Arguments: {@code tag}, and {@code target} (a {@code MetaTarget}). */
    META_TAG_MISSING(Severity.ERROR, "An element missing a tag its @Meta type requires on every element of its kind",
            "",
            text("tag", "the tag's name"),
            text("target", "the element: FEATURE, RULE, SCENARIO or EXAMPLES")),
    /** DocString content its language cannot read. Arguments: {@code contentType}, and {@code reason}, what the
     * language said. */
    DOCSTRING_INVALID(Severity.ERROR, "DocString content its language cannot read",
            "",
            text("contentType", "the DocString's language"),
            text("reason", "what the language said")),
    /** An outline parameter naming no Examples column: it stays as written. Arguments: {@code name}. */
    OUTLINE_UNKNOWN_PARAMETER(Severity.WARNING, "An outline parameter naming no Examples column: it stays as written",
            "",
            text("name", "the parameter")),

    // What step glue adds

    /** A step matching no declared step definition. Arguments: {@code text}. */
    STEP_UNIMPLEMENTED(Severity.WARNING, "A step matching no declared step definition: it runs as pending",
            "",
            text("text", "the step's text")),
    /** A step its definitions match, all of them narrowed by filters that leave out where it runs: it runs as
     * pending, and is fixed by the filters or the scenario's tags, not by a new definition. Arguments: {@code text},
     * and the lists {@code definitions}, the matching definitions' ids, and {@code filters}, their filters, in the
     * same order. */
    STEP_FILTERED_OUT(Severity.WARNING,
            "A step only definitions narrowed away from where it runs match: it runs as pending; fix the "
            + "filters or the tags, not with a new definition",
            "",
            text("text", "the step's text"),
            list("definitions", "the matching definitions' ids"),
            list("filters", "their filters, in the same order")),
    /** A step matching more than one declared step definition where it runs. Arguments: {@code text}, and the lists
     * {@code definitions}, the matching definitions' ids, and {@code patterns}, their patterns, in the same order. */
    STEP_AMBIGUOUS(Severity.ERROR, "A step matching more than one declared step definition where it runs",
            "",
            text("text", "the step's text"),
            list("definitions", "the matching definitions' ids"),
            list("patterns", "their patterns, in the same order")),
    /** A step whose trailing DataTable or DocString disagrees with its step definition. Arguments: {@code pattern},
     * {@code expected} ({@code none}, {@code table}, {@code docString}, or {@code any}: either, as a run reports a
     * definition taking either when neither is given), and {@code found} ({@code none},
     * {@code table} or {@code docString}). */
    STEP_ARGUMENT_MISMATCH(Severity.ERROR, "A step whose trailing DataTable or DocString disagrees with its step definition",
            "",
            text("pattern", "the definition's pattern"),
            text("expected", "what it takes: none, table, docString, or any (either)"),
            text("found", "what the step gives: none, table or docString")),
    /** A step matching a deprecated step definition. Arguments: {@code pattern}, and {@code reason}. */
    STEP_DEPRECATED(Severity.WARNING, "A step matching a deprecated step definition",
            "",
            text("pattern", "the definition's pattern"),
            text("reason", "why, and what to use instead")),
    /** A step matching a step definition only under another keyword, such as a {@code When} step matching a
     * definition for {@code Given} steps: it runs with that definition. Arguments: {@code text}, {@code pattern}, the
     * definition's, {@code kind}, the keyword the definition is for ({@code given}, {@code when} or {@code then}), and
     * {@code keyword}, the one the step is under. */
    STEP_KEYWORD_MISMATCH(Severity.WARNING,
            "A step matching a step definition only under another keyword: it runs with that definition",
            "",
            text("text", "the step's text"),
            text("pattern", "the definition's pattern"),
            text("kind", "the keyword the definition is for: given, when or then"),
            text("keyword", "the keyword the step is under")),
    /** A step matching no step definition but one whose parameter type does not accept one of its values, at the value;
     * one per value (in an outline, at the step, for the first row that fills one in so). Like
     * {@link #STEP_UNIMPLEMENTED}, the step runs as pending. Arguments: {@code text}, the step's, {@code pattern}, the
     * definition's, {@code value}, {@code parameterType}, the type's placeholder, the list {@code regexps},
     * the regular expressions it accepts, {@code sample}, a value it accepts (empty when none was found),
     * and {@code description}, the type's (possibly empty). */
    STEP_ARGUMENT_INVALID(Severity.WARNING,
            "A step whose nearly matching definition's parameter type does not accept one of its values: it "
            + "runs as pending",
            "",
            text("text", "the step's text"),
            text("pattern", "the definition's pattern"),
            text("value", "the value"),
            text("parameterType", "the type's placeholder"),
            list("regexps", "the regular expressions it accepts"),
            text("sample", "a value it accepts; empty when none was found"),
            text("description", "the type's; possibly empty")),

    // Lint: valid Gherkin that is probably not meant

    /** Annotation tags in a feature with no {@code # extended: true}: they are read as plain tags (or are not tags). */
    EXTENDED_SYNTAX_WITHOUT_HEADER(Severity.WARNING,
            "Annotation tags in a feature with no # extended: true: they are read as plain tags",
            ""),
    /** A text with no feature. */
    NO_FEATURE(Severity.WARNING, "A text with no feature", ""),
    /** A feature, rule or scenario with no name. Arguments: {@code element} ({@code feature}, {@code rule} or
     * {@code scenario}). */
    NAME_MISSING(Severity.WARNING, "A feature, rule or scenario with no name",
            "",
            text("element", "feature, rule or scenario")),
    /** A feature named as another of the same text; related: the first. Arguments: {@code name}. */
    FEATURE_NAME_REPEATED(Severity.WARNING, "A feature named as another of the same text",
            "the first",
            text("name", "the name")),
    /** A scenario with no steps. Arguments: {@code name}. */
    SCENARIO_WITHOUT_STEPS(Severity.WARNING, "A scenario with no steps", "", text("name", "the scenario's name")),
    /** A scenario outline with no Examples. Arguments: {@code name}. */
    OUTLINE_WITHOUT_EXAMPLES(Severity.WARNING, "A scenario outline with no Examples",
            "",
            text("name", "the outline's name"));

    /** What found a problem. */
    public enum Group {
        /** The parser: the text is not valid Gherkin. */
        SYNTAX,
        /** A tag's {@code @Meta} type. */
        META_TAG,
        /** A DocString's language. */
        DOCSTRING,
        /** An outline's Examples. */
        OUTLINE,
        /** A step's glue definition. */
        STEP,
        /** A check of valid Gherkin that is probably not meant. */
        LINT
    }

    /**
     * An argument a problem's diagnostics carry, for a catalog of the problems.
     *
     * @param name        its name, as in {@link Diagnostic#arguments()} or {@link Diagnostic#lists()}
     * @param list        whether it is a list of texts, one of {@link Diagnostic#lists()}
     * @param description what it is
     */
    public record Argument(String name, boolean list, String description) {}

    private final Severity severity;
    private final String summary;
    private final String related;
    @SuppressWarnings("ImmutableEnumChecker") // List.of: unmodifiable, of immutable records
    private final List<Argument> arguments;

    Problem(Severity severity, String summary, String related, Argument... arguments) {
        this.severity = severity;
        this.summary = summary;
        this.related = related;
        this.arguments = List.of(arguments);
    }

    private static Argument text(String name, String description) {
        return new Argument(name, false, description);
    }

    private static Argument list(String name, String description) {
        return new Argument(name, true, description);
    }

    /**
     * @return what it is, in a line
     */
    public String summary() {
        return summary;
    }

    /**
     * @return what its {@linkplain Diagnostic#related() related ranges} mark; empty when it has none
     */
    public String related() {
        return related;
    }

    /**
     * @return the arguments its diagnostics carry, in order
     */
    public List<Argument> arguments() {
        return arguments;
    }

    /**
     * @return how bad the problem is: a {@link Severity#WARNING warning} when the text still works
     */
    public Severity severity() {
        return severity;
    }

    /**
     * @return what found it
     */
    public Group group() {
        return switch (this) {
            case META_TAG_UNKNOWN, META_TAG_AMBIGUOUS, META_TAG_UNKNOWN_ATTRIBUTE, META_TAG_NOT_ALLOWED_HERE,
                 META_TAG_REPEATED, META_TAG_INVALID, META_TAG_ATTRIBUTE_MISSING, META_TAG_ATTRIBUTE_INVALID,
                 META_TAG_DEPRECATED, META_TAG_MISSING ->
                    Group.META_TAG;
            case DOCSTRING_INVALID -> Group.DOCSTRING;
            case OUTLINE_UNKNOWN_PARAMETER -> Group.OUTLINE;
            case STEP_UNIMPLEMENTED, STEP_FILTERED_OUT, STEP_AMBIGUOUS, STEP_ARGUMENT_MISMATCH, STEP_DEPRECATED,
                 STEP_KEYWORD_MISMATCH,
                 STEP_ARGUMENT_INVALID ->
                    Group.STEP;
            case EXTENDED_SYNTAX_WITHOUT_HEADER, NO_FEATURE, NAME_MISSING, FEATURE_NAME_REPEATED, SCENARIO_WITHOUT_STEPS,
                 OUTLINE_WITHOUT_EXAMPLES ->
                    Group.LINT;
            default -> Group.SYNTAX;
        };
    }

    /**
     * @param arguments the text arguments describing the problem; its list arguments are taken as empty
     * @return the problem in English
     */
    public String message(Map<String, String> arguments) {
        return message(arguments, Map.of());
    }

    /**
     * @param arguments the text arguments describing the problem
     * @param lists     the list arguments describing it
     * @return the problem in English
     */
    public String message(Map<String, String> arguments, Map<String, List<String>> lists) {
        return switch (this) {
            case UNEXPECTED_HEADER -> "Did not expect " + article(arguments.get("keyword")) + " "
                    + arguments.get("keyword") + " header here";
            case UNEXPECTED_STEP ->
                    "Did not expect the step '" + arguments.get("text") + "' outside a Background or Scenario";
            case UNEXPECTED_TABLE -> "Did not expect a table row here";
            case UNEXPECTED_DOCSTRING -> "Did not expect a DocString here";
            case UNEXPECTED_TEXT -> "Did not expect '" + arguments.get("text") + "'";
            case BACKGROUND_MISPLACED -> "rule".equals(arguments.get("scope"))
                    ? "A Background comes once, before the scenarios of its Rule"
                    : "A Background comes once, before the scenarios and rules";
            case STEP_AFTER_EXAMPLES -> "Steps come before the Examples of their scenario";
            case ARGUMENT_REPEATED -> "A step takes one DocString or one table, not both";
            case ARGUMENT_WITHOUT_STEP -> "A table or DocString must follow a step";
            case ROW_NOT_CLOSED -> "A table row must start and end with '|'";
            case ROW_WIDTH -> "This row has " + arguments.get("cells")
                    + ("1".equals(arguments.get("cells")) ? " cell" : " cells")
                    + ", the table has " + arguments.get("width");
            case DOCSTRING_NOT_CLOSED -> "DocString is never closed with " + arguments.get("fence");
            case TAGS_WITHOUT_ELEMENT -> "Tags must be followed by a Feature, Rule, Scenario or Examples";
            case TAGS_ON_BACKGROUND -> "A Background cannot have tags";
            case UNKNOWN_LANGUAGE -> "No dialect for language '" + arguments.get("language") + "'; known: "
                    + String.join(", ", items(lists, "known"));
            case EXTENDED_FLAG_INVALID -> "'# extended:' takes true or false, not '" + arguments.get("value") + "'";
            case TAG_NOT_CLOSED -> "Tag is never closed";
            case TAGS_NOT_SEPARATED -> "Tags must be separated by whitespace";
            case NOT_A_TAG -> "'" + arguments.get("text") + "' is not a tag: tags start with '@'";
            case TAG_WITHOUT_NAME -> "A tag needs a name after '@'";
            case ATTRIBUTE_REPEATED -> "Attribute '" + arguments.get("name") + "' is given twice";
            case TAG_INCOMPLETE -> List.of("VALUE").equals(items(lists, "expected")) ? "The tag ends before its value"
                    : "Expected " + expected(items(lists, "expected")) + " before the end of the tag";
            case UNEXPECTED_TOKEN -> "Expected " + expected(items(lists, "expected")) + " but found '"
                    + arguments.get("found") + "'";
            case NULL_VALUE -> "A tag attribute cannot be null";
            case STRING_NOT_CLOSED -> "String is never closed";
            case TAG_TOO_DEEP -> "Tag values cannot nest more than " + arguments.get("max") + " lists or objects deep";
            case ESCAPE_INVALID -> String.valueOf(arguments.get("escape")).startsWith("\\u")
                    ? "Invalid \\u escape '" + arguments.get("escape") + "'"
                    : "Unknown escape " + arguments.get("escape");
            case META_TAG_UNKNOWN -> "No @Meta annotation declares @" + arguments.get("tag");
            case META_TAG_AMBIGUOUS -> "@" + arguments.get("tag")
                    + " is ambiguous; declared by more than one @Meta annotation: "
                    + String.join(", ", items(lists, "types"));
            case META_TAG_UNKNOWN_ATTRIBUTE ->
                    "@" + arguments.get("tag") + " has no attribute '" + arguments.get("attribute") + "'";
            case META_TAG_NOT_ALLOWED_HERE -> "@" + arguments.get("tag") + " is allowed on ["
                    + String.join(", ", items(lists, "allowed")) + "], not on a "
                    + String.valueOf(arguments.get("target")).toLowerCase(Locale.ROOT);
            case META_TAG_REPEATED -> "@" + arguments.get("tag") + " is not repeatable";
            case META_TAG_INVALID, DOCSTRING_INVALID -> String.valueOf(arguments.get("reason"));
            case META_TAG_ATTRIBUTE_MISSING ->
                    "Meta tag @" + arguments.get("tag") + " is missing required attribute '"
                            + arguments.get("attribute") + "'";
            case META_TAG_ATTRIBUTE_INVALID ->
                    "Attribute '" + arguments.get("attribute") + "' of @" + arguments.get("tag") + " must be "
                            + (items(lists, "allowed").isEmpty()
                            ? arguments.get("expected") + ": " + arguments.get("reason")
                            : "one of [" + String.join(", ", items(lists, "allowed"))
                            + "], not '" + arguments.get("found") + "'");
            case META_TAG_DEPRECATED -> "@" + arguments.get("tag") + " is deprecated: " + arguments.get("reason");
            case META_TAG_MISSING -> "@" + arguments.get("tag") + " is required on every "
                    + element(arguments.get("target"));
            case OUTLINE_UNKNOWN_PARAMETER -> "<" + arguments.get("name") + "> names no column of the Examples";
            case STEP_UNIMPLEMENTED -> "No step definition matches '" + arguments.get("text") + "'";
            case STEP_FILTERED_OUT -> "No step definition applies here: '" + arguments.get("text")
                    + "' matches only definitions whose filters leave this scenario out: "
                    + described(items(lists, "definitions"), items(lists, "filters"));
            case STEP_AMBIGUOUS -> "Step '" + arguments.get("text") + "' matches more than one step definition: "
                    + described(items(lists, "patterns"), items(lists, "definitions"));
            case STEP_ARGUMENT_MISMATCH -> "none".equals(arguments.get("expected"))
                    ? "Step '" + arguments.get("pattern") + "' takes no table or DocString, but a "
                    + ("table".equals(arguments.get("found")) ? "table" : "DocString") + " was given"
                    : "Step '" + arguments.get("pattern") + "' requires a "
                    + ("table".equals(arguments.get("expected")) ? "table" : "DocString")
                    + ("none".equals(arguments.get("found")) ? ", but none was given"
                    : ", not a " + ("table".equals(arguments.get("found")) ? "table" : "DocString"));
            case STEP_DEPRECATED -> "Step '" + arguments.get("pattern") + "' is deprecated: " + arguments.get("reason");
            case STEP_ARGUMENT_INVALID -> "'" + arguments.get("value") + "' is not "
                    + article(arguments.get("parameterType")) + " " + arguments.get("parameterType")
                    + (arguments.getOrDefault("description", "").isEmpty()
                    ? "" : " (" + arguments.get("description") + ")")
                    + ": expected text matching "
                    + String.join(" or ", items(lists, "regexps"))
                    + (arguments.getOrDefault("sample", "").isEmpty() ? "" : ", such as " + arguments.get("sample"));
            case STEP_KEYWORD_MISMATCH -> "Step '" + arguments.get("pattern") + "' is for "
                    + keyword(arguments.get("kind")) + " steps, but is used as "
                    + article(arguments.get("keyword")) + " " + keyword(arguments.get("keyword")) + " step";
            case EXTENDED_SYNTAX_WITHOUT_HEADER ->
                    "Annotation tags need '# extended: true' before the feature; without it they are read as plain tags";
            case NO_FEATURE -> "The text holds no Feature";
            case NAME_MISSING -> "The " + arguments.get("element") + " has no name";
            case FEATURE_NAME_REPEATED -> "Another feature of this text is named '" + arguments.get("name") + "'";
            case SCENARIO_WITHOUT_STEPS -> arguments.getOrDefault("name", "").isEmpty() ? "The scenario has no steps"
                    : "Scenario '" + arguments.get("name") + "' has no steps";
            case OUTLINE_WITHOUT_EXAMPLES -> arguments.getOrDefault("name", "").isEmpty()
                    ? "The scenario outline has no Examples"
                    : "Scenario outline '" + arguments.get("name") + "' has no Examples";
        };
    }

    /** A {@code MetaTarget} name as an element of a feature file. */
    private static String element(@Nullable String target) {
        return "EXAMPLES".equals(target) ? "Examples table" : String.valueOf(target).toLowerCase(Locale.ROOT);
    }

    /** {@code given} as {@code Given}. */
    private static String keyword(@Nullable String kind) {
        String word = String.valueOf(kind);
        return word.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1);
    }

    private static String article(@Nullable String word) {
        return word != null && !word.isEmpty() && "aeiou".indexOf(word.charAt(0)) >= 0 ? "an" : "a";
    }

    private static List<String> items(Map<String, List<String>> lists, String name) {
        return lists.getOrDefault(name, List.of());
    }

    /** {@code a, b} and {@code x, y} as {@code a (x), b (y)}. */
    private static String described(List<String> names, List<String> details) {
        List<String> each = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            each.add(i < details.size() ? names.get(i) + " (" + details.get(i) + ")" : names.get(i));
        }
        return String.join(", ", each);
    }

    /** {@code COMMA, RPAREN} as {@code ',' or ')'}. */
    private static String expected(List<String> kinds) {
        return kinds.stream().map(kind -> switch (kind) {
            case "VALUE" -> "a value";
            case "WORD" -> "an attribute name";
            case "RPAREN" -> "')'";
            case "RBRACKET" -> "']'";
            case "RBRACE" -> "'}'";
            case "COMMA" -> "','";
            case "EQUALS" -> "'='";
            default -> kind;
        }).collect(Collectors.joining(" or "));
    }
}
