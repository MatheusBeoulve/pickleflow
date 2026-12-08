package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.syntax.Diagnostic.Severity;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What is wrong in a text: the stable code tools act on. A {@link Diagnostic} names its problem, the arguments
 * describing it (listed on each constant) and where it is; {@link #message(Map)} words it in English, but a tool may
 * word it itself, translate it, or offer a fix by its problem.
 *
 * <p>An {@code expected} argument lists token kinds separated by commas ({@code COMMA,RPAREN}), {@code VALUE} standing
 * for any attribute value.</p>
 *
 * @since 0.1.0
 */
public enum Problem {

    // Structure

    /** A header where it cannot go. Arguments: {@code keyword} ({@code feature}, {@code rule}, {@code background},
     * {@code scenario}, {@code outline} or {@code examples}). */
    UNEXPECTED_HEADER,
    /** A step outside a Background or Scenario. Arguments: {@code text}. */
    UNEXPECTED_STEP,
    /** A table where it cannot go. */
    UNEXPECTED_TABLE,
    /** A DocString where it cannot go. */
    UNEXPECTED_DOCSTRING,
    /** A line of text that is no description and no step. Arguments: {@code text}. */
    UNEXPECTED_TEXT,
    /** A Background after the scenarios or rules, or a second one; related: the first Background, if any.
     * Arguments: {@code scope} ({@code feature} or {@code rule}). */
    BACKGROUND_MISPLACED,
    /** A step after its scenario's Examples; related: the first Examples. */
    STEP_AFTER_EXAMPLES,
    /** A second DocString or table of a step; related: its first one. */
    ARGUMENT_REPEATED,
    /** A DocString or table with no step before it. */
    ARGUMENT_WITHOUT_STEP,
    /** A table row that does not start and end with {@code |}. */
    ROW_NOT_CLOSED,
    /** A table row of another width than the table's first; related: the first row. Arguments: {@code cells}, the
     * row's, and {@code width}, the table's. */
    ROW_WIDTH,
    /** A DocString with no closing fence: it runs to the end of the text. Arguments: {@code fence}. */
    DOCSTRING_NOT_CLOSED,
    /** Tags with no feature, rule, scenario or examples after them; related: what follows them, if anything. */
    TAGS_WITHOUT_ELEMENT,
    /** Tags before a Background; related: the tags. */
    TAGS_ON_BACKGROUND,

    // File header

    /** A {@code # language:} naming no known dialect. Arguments: {@code language}, and {@code known}, the known
     * language codes separated by commas. */
    UNKNOWN_LANGUAGE,
    /** A {@code # extended:} that is neither {@code true} nor {@code false}. Arguments: {@code value}. */
    EXTENDED_FLAG_INVALID,

    // Tags

    /** An Extended Gherkin tag whose brackets or quotes stay open to the next header or the end of the text. */
    TAG_NOT_CLOSED,
    /** Two tags with no whitespace between them. */
    TAGS_NOT_SEPARATED,
    /** A word among tags that is no tag. Arguments: {@code text}. */
    NOT_A_TAG,
    /** An {@code @} with no name. */
    TAG_WITHOUT_NAME,
    /** An attribute given twice in one tag; related: its first. Arguments: {@code name}. */
    ATTRIBUTE_REPEATED,
    /** A tag ending before what it needs. Arguments: {@code expected}. */
    TAG_INCOMPLETE,
    /** A token of a tag where another is needed. Arguments: {@code expected}, and {@code found}, the token's text. */
    UNEXPECTED_TOKEN,
    /** {@code null} as an attribute value. */
    NULL_VALUE,
    /** A string value with no closing quote. */
    STRING_NOT_CLOSED,
    /** An escape a string cannot have, such as <code>&#92;q</code> or an incomplete <code>&#92;u</code>. Arguments:
     * {@code escape}. */
    ESCAPE_INVALID,
    /** A list or object nested deeper in a tag value than a tag value may nest, at its opening bracket. Arguments:
     * {@code max}, how deep values may nest. */
    TAG_TOO_DEEP,

    // What the class path adds

    /** A tag no {@code @Meta} type declares, with strict tags. Arguments: {@code tag}. */
    META_TAG_UNKNOWN,
    /** A tag name or alias declared by more than one {@code @Meta} type. Arguments: {@code tag}, and {@code types},
     * conflicting type ids separated by commas. */
    META_TAG_AMBIGUOUS,
    /** A tag attribute its {@code @Meta} type does not declare. Arguments: {@code tag}, {@code attribute}. */
    META_TAG_UNKNOWN_ATTRIBUTE,
    /** A tag on an element its {@code @Meta} type does not allow. Arguments: {@code tag}, {@code target} (a
     * {@code MetaTarget}), and {@code allowed}, the allowed targets separated by commas. */
    META_TAG_NOT_ALLOWED_HERE,
    /** A tag given twice on one element although it does not repeat. Arguments: {@code tag}. */
    META_TAG_REPEATED,
    /** A tag whose values do not bind to its {@code @Meta} type for another reason than one attribute. Arguments:
     * {@code tag}, and {@code reason}, what binding said. */
    META_TAG_INVALID,
    /** A required attribute a tag does not give, at the tag. Arguments: {@code tag}, {@code attribute}. */
    META_TAG_ATTRIBUTE_MISSING,
    /** An attribute value its type does not take, at the value. Arguments: {@code tag}, {@code attribute},
     * {@code expected} (its type as the schema writes it, such as {@code int} or {@code Mode}), {@code allowed} (an enum's
     * constants, separated by commas; empty otherwise), {@code found}, the value given, and {@code reason}, what
     * reading it said. */
    META_TAG_ATTRIBUTE_INVALID,
    /** A tag whose {@code @Meta} type is deprecated. Arguments: {@code tag}, {@code reason}. */
    META_TAG_DEPRECATED(Severity.WARNING),
    /** An element missing a tag its {@code @Meta} type requires on every element of its kind, neither on it nor on an
     * enclosing element, at the element's keyword. Arguments: {@code tag}, and {@code target} (a {@code MetaTarget}). */
    META_TAG_MISSING,
    /** DocString content its language cannot read. Arguments: {@code contentType}, and {@code reason}, what the
     * language said. */
    DOCSTRING_INVALID,
    /** An outline parameter naming no Examples column: it stays as written. Arguments: {@code name}. */
    OUTLINE_UNKNOWN_PARAMETER(Severity.WARNING),

    // What step glue adds

    /** A step matching no declared step definition. Arguments: {@code text}. */
    STEP_UNIMPLEMENTED(Severity.WARNING),
    /** A step matching more than one declared step definition. Arguments: {@code text}, and {@code patterns},
     * matching patterns separated by commas. */
    STEP_AMBIGUOUS,
    /** A step whose trailing DataTable or DocString disagrees with its step definition. Arguments: {@code pattern},
     * {@code expected} ({@code none}, {@code table} or {@code docString}), and {@code found} ({@code none},
     * {@code table} or {@code docString}). */
    STEP_ARGUMENT_MISMATCH,
    /** A step matching a deprecated step definition. Arguments: {@code pattern}, and {@code reason}. */
    STEP_DEPRECATED(Severity.WARNING),
    /** A step matching a step definition only under another keyword, such as a {@code When} step matching a
     * definition for {@code Given} steps: it runs with that definition. Arguments: {@code text}, {@code pattern}, the
     * definition's, {@code kind}, the keyword the definition is for ({@code given}, {@code when} or {@code then}), and
     * {@code keyword}, the one the step is under. */
    STEP_KEYWORD_MISMATCH(Severity.WARNING),
    /** A step matching no step definition but one whose parameter type does not accept one of its values, at the value;
     * one per value (in an outline, at the step, for the first row that fills one in so). Like
     * {@link #STEP_UNIMPLEMENTED}, the step runs as pending. Arguments: {@code text}, the step's, {@code pattern}, the
     * definition's, {@code value}, {@code parameterType}, the type's placeholder, {@code regexps}, the regular
     * expressions it accepts, separated by line breaks, {@code sample}, a value it accepts (empty when none was found),
     * and {@code description}, the type's (possibly empty). */
    STEP_ARGUMENT_INVALID(Severity.WARNING),

    // Lint: valid Gherkin that is probably not meant

    /** Annotation tags in a feature with no {@code # extended: true}: they are read as plain tags (or are not tags). */
    EXTENDED_SYNTAX_WITHOUT_HEADER(Severity.WARNING),
    /** A text with no feature. */
    NO_FEATURE(Severity.WARNING),
    /** A feature, rule or scenario with no name. Arguments: {@code element} ({@code feature}, {@code rule} or
     * {@code scenario}). */
    NAME_MISSING(Severity.WARNING),
    /** A feature named as another of the same text; related: the first. Arguments: {@code name}. */
    FEATURE_NAME_REPEATED(Severity.WARNING),
    /** A scenario with no steps. Arguments: {@code name}. */
    SCENARIO_WITHOUT_STEPS(Severity.WARNING),
    /** A scenario outline with no Examples. Arguments: {@code name}. */
    OUTLINE_WITHOUT_EXAMPLES(Severity.WARNING);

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

    private final Severity severity;

    Problem() {
        this(Severity.ERROR);
    }

    Problem(Severity severity) {
        this.severity = severity;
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
            case STEP_UNIMPLEMENTED, STEP_AMBIGUOUS, STEP_ARGUMENT_MISMATCH, STEP_DEPRECATED, STEP_KEYWORD_MISMATCH,
                 STEP_ARGUMENT_INVALID ->
                    Group.STEP;
            case EXTENDED_SYNTAX_WITHOUT_HEADER, NO_FEATURE, NAME_MISSING, FEATURE_NAME_REPEATED, SCENARIO_WITHOUT_STEPS,
                 OUTLINE_WITHOUT_EXAMPLES ->
                    Group.LINT;
            default -> Group.SYNTAX;
        };
    }

    /**
     * @param arguments the arguments describing the problem
     * @return the problem in English
     */
    public String message(Map<String, String> arguments) {
        Map<String, String> a = arguments;
        return switch (this) {
            case UNEXPECTED_HEADER ->
                    "Did not expect " + article(a.get("keyword")) + " " + a.get("keyword") + " header here";
            case UNEXPECTED_STEP -> "Did not expect the step '" + a.get("text") + "' outside a Background or Scenario";
            case UNEXPECTED_TABLE -> "Did not expect a table row here";
            case UNEXPECTED_DOCSTRING -> "Did not expect a DocString here";
            case UNEXPECTED_TEXT -> "Did not expect '" + a.get("text") + "'";
            case BACKGROUND_MISPLACED -> "rule".equals(a.get("scope"))
                    ? "A Background comes once, before the scenarios of its Rule"
                    : "A Background comes once, before the scenarios and rules";
            case STEP_AFTER_EXAMPLES -> "Steps come before the Examples of their scenario";
            case ARGUMENT_REPEATED -> "A step takes one DocString or one table, not both";
            case ARGUMENT_WITHOUT_STEP -> "A table or DocString must follow a step";
            case ROW_NOT_CLOSED -> "A table row must start and end with '|'";
            case ROW_WIDTH -> "This row has " + a.get("cells") + ("1".equals(a.get("cells")) ? " cell" : " cells")
                    + ", the table has " + a.get("width");
            case DOCSTRING_NOT_CLOSED -> "DocString is never closed with " + a.get("fence");
            case TAGS_WITHOUT_ELEMENT -> "Tags must be followed by a Feature, Rule, Scenario or Examples";
            case TAGS_ON_BACKGROUND -> "A Background cannot have tags";
            case UNKNOWN_LANGUAGE -> "No dialect for language '" + a.get("language") + "'; known: "
                    + String.join(", ", a.getOrDefault("known", "").split(","));
            case EXTENDED_FLAG_INVALID -> "'# extended:' takes true or false, not '" + a.get("value") + "'";
            case TAG_NOT_CLOSED -> "Tag is never closed";
            case TAGS_NOT_SEPARATED -> "Tags must be separated by whitespace";
            case NOT_A_TAG -> "'" + a.get("text") + "' is not a tag: tags start with '@'";
            case TAG_WITHOUT_NAME -> "A tag needs a name after '@'";
            case ATTRIBUTE_REPEATED -> "Attribute '" + a.get("name") + "' is given twice";
            case TAG_INCOMPLETE -> "VALUE".equals(a.get("expected")) ? "The tag ends before its value"
                    : "Expected " + expected(a.get("expected")) + " before the end of the tag";
            case UNEXPECTED_TOKEN -> "Expected " + expected(a.get("expected")) + " but found '" + a.get("found") + "'";
            case NULL_VALUE -> "A tag attribute cannot be null";
            case STRING_NOT_CLOSED -> "String is never closed";
            case TAG_TOO_DEEP -> "Tag values cannot nest more than " + a.get("max") + " lists or objects deep";
            case ESCAPE_INVALID -> String.valueOf(a.get("escape")).startsWith("\\u")
                    ? "Invalid \\u escape '" + a.get("escape") + "'" : "Unknown escape " + a.get("escape");
            case META_TAG_UNKNOWN -> "No @Meta annotation declares @" + a.get("tag");
            case META_TAG_AMBIGUOUS -> "@" + a.get("tag") + " is ambiguous; declared by more than one @Meta annotation: "
                    + String.join(", ", a.getOrDefault("types", "").split(","));
            case META_TAG_UNKNOWN_ATTRIBUTE -> "@" + a.get("tag") + " has no attribute '" + a.get("attribute") + "'";
            case META_TAG_NOT_ALLOWED_HERE -> "@" + a.get("tag") + " is allowed on ["
                    + String.join(", ", a.getOrDefault("allowed", "").split(",")) + "], not on a "
                    + String.valueOf(a.get("target")).toLowerCase(Locale.ROOT);
            case META_TAG_REPEATED -> "@" + a.get("tag") + " is not repeatable";
            case META_TAG_INVALID -> String.valueOf(a.get("reason"));
            case META_TAG_ATTRIBUTE_MISSING ->
                    "Meta tag @" + a.get("tag") + " is missing required attribute '" + a.get("attribute") + "'";
            case META_TAG_ATTRIBUTE_INVALID -> "Attribute '" + a.get("attribute") + "' of @" + a.get("tag") + " must be "
                    + (a.getOrDefault("allowed", "").isEmpty() ? a.get("expected") + ": " + a.get("reason")
                    : "one of [" + String.join(", ", a.getOrDefault("allowed", "").split(",")) + "], not '"
                    + a.get("found") + "'");
            case META_TAG_DEPRECATED -> "@" + a.get("tag") + " is deprecated: " + a.get("reason");
            case META_TAG_MISSING -> "@" + a.get("tag") + " is required on every " + element(a.get("target"));
            case DOCSTRING_INVALID -> String.valueOf(a.get("reason"));
            case OUTLINE_UNKNOWN_PARAMETER -> "<" + a.get("name") + "> names no column of the Examples";
            case STEP_UNIMPLEMENTED -> "No step definition matches '" + a.get("text") + "'";
            case STEP_AMBIGUOUS -> "Step '" + a.get("text") + "' matches more than one step definition: "
                    + String.join(", ", a.getOrDefault("patterns", "").split(","));
            case STEP_ARGUMENT_MISMATCH -> "none".equals(a.get("expected"))
                    ? "Step '" + a.get("pattern") + "' takes no table or DocString, but a "
                    + ("table".equals(a.get("found")) ? "table" : "DocString") + " was given"
                    : "Step '" + a.get("pattern") + "' requires a "
                    + ("table".equals(a.get("expected")) ? "table" : "DocString")
                    + ("none".equals(a.get("found")) ? ", but none was given"
                    : ", not a " + ("table".equals(a.get("found")) ? "table" : "DocString"));
            case STEP_DEPRECATED -> "Step '" + a.get("pattern") + "' is deprecated: " + a.get("reason");
            case STEP_ARGUMENT_INVALID -> "'" + a.get("value") + "' is not " + article(a.get("parameterType")) + " "
                    + a.get("parameterType")
                    + (a.getOrDefault("description", "").isEmpty() ? "" : " (" + a.get("description") + ")")
                    + ": expected text matching " + String.join(" or ", a.getOrDefault("regexps", "").split("\n"))
                    + (a.getOrDefault("sample", "").isEmpty() ? "" : ", such as " + a.get("sample"));
            case STEP_KEYWORD_MISMATCH -> "Step '" + a.get("pattern") + "' is for " + keyword(a.get("kind"))
                    + " steps, but is used as " + article(a.get("keyword")) + " " + keyword(a.get("keyword")) + " step";
            case EXTENDED_SYNTAX_WITHOUT_HEADER ->
                    "Annotation tags need '# extended: true' before the feature; without it they are read as plain tags";
            case NO_FEATURE -> "The text holds no Feature";
            case NAME_MISSING -> "The " + a.get("element") + " has no name";
            case FEATURE_NAME_REPEATED -> "Another feature of this text is named '" + a.get("name") + "'";
            case SCENARIO_WITHOUT_STEPS -> a.getOrDefault("name", "").isEmpty() ? "The scenario has no steps"
                    : "Scenario '" + a.get("name") + "' has no steps";
            case OUTLINE_WITHOUT_EXAMPLES -> a.getOrDefault("name", "").isEmpty()
                    ? "The scenario outline has no Examples"
                    : "Scenario outline '" + a.get("name") + "' has no Examples";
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

    /** {@code COMMA,RPAREN} as {@code ',' or ')'}. */
    private static String expected(@Nullable String kinds) {
        return Arrays.stream(String.valueOf(kinds).split(",")).map(kind -> switch (kind) {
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
