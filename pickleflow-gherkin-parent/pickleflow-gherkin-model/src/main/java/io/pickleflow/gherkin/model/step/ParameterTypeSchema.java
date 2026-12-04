package io.pickleflow.gherkin.model.step;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What defines a step parameter, as plain data: how a step pattern writes it, what text it matches, which part of that
 * text is its value, and what type the value is meant to become. A vocabulary holds the whole set its step patterns
 * may use, so a project picks its own notation: {@link #defaults()} writes parameters the way Cucumber Expressions do
 * ({@code {int}}, {@code {string}}), and a JBehave-like set could write them {@code $int} and {@code $string}.
 *
 * <pre>{@code
 * new ParameterTypeSchema("color", "$color", List.of("red|green|blue"), 0, "", "com.example.Color", "a paint color")
 * new ParameterTypeSchema("quoted", "$quoted", List.of("\"((?:[^\"\\\\]|\\\\.)*)\""), 1, "\\", ParameterTypeSchema.ANY, "")
 * }</pre>
 *
 * <p>Matching a step reads its text, nothing else: converting the matched text to {@code type} is a later stage, such
 * as injecting the value into a step's method. {@link #ANY} leaves that type open to the stage.</p>
 *
 * @param name        what the parameter type is called, unique in its vocabulary; non-blank
 * @param placeholder how a step pattern writes it, unique in its vocabulary, such as {@code {int}} or {@code $int};
 *                    non-blank and on one line
 * @param regexps     the regular expressions its text matches, as alternatives; at least one, none blank. Their own
 *                    groups make no arguments
 * @param valueGroup  which capturing group of the alternative that matched holds the value, counting each regexp's
 *                    groups from 1 in order; 0 for the whole match. Every regexp must have that group
 * @param escape      the character that, in the value, stands before a character meant as itself ({@code \} makes
 *                    {@code \"} a {@code "} and {@code \\} a {@code \}), or {@code ""} when the value has no escapes;
 *                    {@link #unescape(String)} applies it
 * @param type        the type its value is meant to become, such as {@code int} or {@code com.example.Color}, or
 *                    {@link #ANY}; blank reads as {@link #ANY}
 * @param description what it stands for, for hovers and completions; may be empty
 * @since 0.1.0
 */
public record ParameterTypeSchema(String name, String placeholder, List<String> regexps, int valueGroup,
                                  String escape, String type, String description) {

    /** The {@link #type()} of a value whose type a later stage decides, from the step's method say. */
    public static final String ANY = "any";

    private static final List<ParameterTypeSchema> DEFAULTS = List.of(
            of("int", "-?\\d+", "int"),
            of("byte", "-?\\d+", "byte"),
            of("short", "-?\\d+", "short"),
            of("long", "-?\\d+", "long"),
            of("biginteger", "-?\\d+", "BigInteger"),
            of("float", "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?", "float"),
            of("double", "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?", "double"),
            of("bigdecimal", "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?", "BigDecimal"),
            of("word", "[^\\s]+", "String"),
            new ParameterTypeSchema("string", "{string}",
                    List.of("\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"", "'([^'\\\\]*(?:\\\\.[^'\\\\]*)*)'"), 1, "\\",
                    "String", ""),
            new ParameterTypeSchema("anonymous", "{}", List.of(".*"), 0, "", ANY, ""));

    /**
     * Validates and copies the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code name} or {@code placeholder} is blank, {@code placeholder} breaks a
     *                                  line, {@code regexps} is empty, a regexp is blank or not a regular expression,
     *                                  {@code valueGroup} is negative or a regexp lacks that group, or {@code escape}
     *                                  is more than one character
     */
    public ParameterTypeSchema {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a parameter type needs a name");
        }
        Objects.requireNonNull(placeholder, "placeholder");
        if (placeholder.isBlank()) {
            throw new IllegalArgumentException("parameter type " + name + " needs a placeholder");
        }
        if (placeholder.indexOf('\n') >= 0 || placeholder.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("the placeholder of parameter type " + name + " breaks a line");
        }
        regexps = List.copyOf(Objects.requireNonNull(regexps, "regexps"));
        if (regexps.isEmpty()) {
            throw new IllegalArgumentException("parameter type " + name + " needs at least one regexp");
        }
        if (valueGroup < 0) {
            throw new IllegalArgumentException("the value group of parameter type " + name + " is negative");
        }
        for (String regexp : regexps) {
            if (regexp.isBlank()) {
                throw new IllegalArgumentException("parameter type " + name + " cannot hold a blank regexp");
            }
            int groups;
            try {
                groups = Pattern.compile(regexp).matcher("").groupCount();
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("parameter type " + name + " has an invalid regexp '" + regexp + "': "
                        + e.getDescription(), e);
            }
            if (valueGroup > groups) {
                throw new IllegalArgumentException("parameter type " + name + " has no group " + valueGroup
                        + " in its regexp '" + regexp + "'");
            }
        }
        Objects.requireNonNull(escape, "escape");
        if (escape.length() > 1) {
            throw new IllegalArgumentException("the escape of parameter type " + name + " is more than one character");
        }
        Objects.requireNonNull(type, "type");
        type = type.isBlank() ? ANY : type;
        Objects.requireNonNull(description, "description");
    }

    /**
     * A parameter type written {@code {name}}, as Cucumber Expressions write them, with one regular expression whose
     * whole match is the value, and no description.
     *
     * @param name   the parameter type's name
     * @param regexp the regular expression its values match
     * @param type   the type its value is meant to become, or {@link #ANY}
     * @return the parameter type
     */
    public static ParameterTypeSchema of(String name, String regexp, String type) {
        return of(name, List.of(Objects.requireNonNull(regexp, "regexp")), type);
    }

    /**
     * A parameter type written {@code {name}}, as Cucumber Expressions write them, whose whole match is the value, with
     * no description.
     *
     * @param name    the parameter type's name
     * @param regexps the regular expressions its values match, as alternatives
     * @param type    the type its value is meant to become, or {@link #ANY}
     * @return the parameter type
     */
    public static ParameterTypeSchema of(String name, List<String> regexps, String type) {
        return new ParameterTypeSchema(name, "{" + Objects.requireNonNull(name, "name") + "}", regexps, 0, "", type, "");
    }

    /**
     * @param value a value this parameter type matched, its {@link #valueGroup() value group}'s text
     * @return it with each {@link #escape() escape} dropped, the character after it kept as itself; a last escape with
     *         nothing after it is kept
     */
    public String unescape(String value) {
        return unescape(Objects.requireNonNull(value, "value"), escape);
    }

    /** {@code value} with each {@code escape} (one character, or none when empty) dropped before the one it escapes. */
    static String unescape(String value, String escape) {
        if (escape.isEmpty() || value.indexOf(escape.charAt(0)) < 0) {
            return value;
        }
        char mark = escape.charAt(0);
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == mark && i + 1 < value.length()) {
                i++;
                c = value.charAt(i);
            }
            out.append(c);
        }
        return out.toString();
    }

    /**
     * The parameter types a vocabulary holds unless told otherwise, written as Cucumber Expressions write them:
     * {@code {int}}, {@code {byte}}, {@code {short}}, {@code {long}}, {@code {biginteger}}, {@code {float}},
     * {@code {double}}, {@code {bigdecimal}}, {@code {word}} (no whitespace), {@code {string}} (in double or single
     * quotes; its value is the text inside them, in which {@code \} escapes the character after it) and {@code {}} (any
     * text, even none, of type {@link #ANY}).
     *
     * @return the default parameter types
     */
    public static List<ParameterTypeSchema> defaults() {
        return DEFAULTS;
    }
}
