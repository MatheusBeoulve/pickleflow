package io.github.pickleflow.gherkin.model.step;

import io.github.pickleflow.gherkin.model.SourceLocation;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What defines a step parameter, as plain data: how a step pattern writes it, what text it matches, which part of that
 * text is its value, and what type the value is meant to become. Its placeholder is its identity: a vocabulary holds
 * the whole set its step patterns may use, each placeholder once, so a project picks its own notation:
 * {@link #defaults()} writes parameters the way Cucumber Expressions do ({@code {int}}, {@code {string}}), and a
 * JBehave-like set could write them {@code $int} and {@code $string}.
 *
 * <pre>{@code
 * new ParameterTypeSchema("$color", List.of("red|green|blue"), 0, "", "com.example.Color", "a paint color")
 * new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "com.example.Sku", "a product", "ABC-1234")
 * new ParameterTypeSchema("$quoted", List.of("\"((?:[^\"\\\\]|\\\\.)*)\""), 1, "\\", ParameterTypeSchema.ANY, "")
 * }</pre>
 *
 * <p>Matching a step reads its text, nothing else: converting the matched text to {@code type} is a later stage, such
 * as injecting the value into a step's method. {@link #ANY} leaves that type open to the stage.</p>
 *
 * @param placeholder how a step pattern writes it, such as {@code {int}} or {@code $int}, and so what it is known
 *                    by, unique in its vocabulary; non-blank and on one line
 * @param regexps     the regular expressions its text matches, as alternatives; at least one, none blank, with no
 *                    backreference, comments mode or anchor ({@code ^}, {@code $}, {@code \A}, ...), since each
 *                    stands inside step patterns. Their own groups make no arguments
 * @param valueGroup  which capturing group of the alternative that matched holds the value, counting each regexp's
 *                    groups from 1 in order; 0 for the whole match. Every regexp must have that group
 * @param escape      the character that, in the value, stands before a character meant as itself ({@code \} makes
 *                    {@code \"} a {@code "} and {@code \\} a {@code \}), or {@code ""} when the value has no escapes;
 *                    {@link StepMatcher.Argument#valueIn(String)} applies it
 * @param type        the type its value is meant to become, such as {@code int} or {@code com.example.Color}, or
 *                    {@link #ANY}; blank reads as {@link #ANY}
 * @param description what it stands for, for hovers and completions; may be empty
 * @param example     a text it matches, as a step writes it, such as {@code ABC-1234}, that completions fill in and
 *                    problems show as what a value should look like; empty when none is given, and a sample read
 *                    from its regular expressions is shown instead
 * @param source      where it is declared, for going to it and for telling what a change to it affects; {@code null}
 *                    when not known, as for the {@link #defaults()}
 * @param featureDirectories the directories whose feature files alone it applies to ({@link FeatureDirectories}),
 *                    where it is the one its placeholder names; empty when it applies to every feature file
 * @since 0.1.0
 */
public record ParameterTypeSchema(String placeholder, List<String> regexps, int valueGroup, String escape,
                                  String type, String description, String example, @Nullable SourceLocation source,
                                  List<String> featureDirectories) {

    /** The {@link #type()} of a value whose type a later stage decides, from the step's method say. */
    public static final String ANY = "any";

    /** A decimal number, such as {@code -1.5}, {@code .5} or {@code 1e3}. */
    private static final String DECIMAL = "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?";

    private static final List<ParameterTypeSchema> DEFAULTS = List.of(
            new ParameterTypeSchema("{int}", List.of("-?\\d+"), 0, "", "int", ""),
            new ParameterTypeSchema("{byte}", List.of("-?\\d+"), 0, "", "byte", ""),
            new ParameterTypeSchema("{short}", List.of("-?\\d+"), 0, "", "short", ""),
            new ParameterTypeSchema("{long}", List.of("-?\\d+"), 0, "", "long", ""),
            new ParameterTypeSchema("{biginteger}", List.of("-?\\d+"), 0, "", "BigInteger", ""),
            new ParameterTypeSchema("{float}", List.of(DECIMAL), 0, "", "float", ""),
            new ParameterTypeSchema("{double}", List.of(DECIMAL), 0, "", "double", ""),
            new ParameterTypeSchema("{bigdecimal}", List.of(DECIMAL), 0, "", "BigDecimal", ""),
            new ParameterTypeSchema("{word}", List.of("[^\\s]+"), 0, "", "String", ""),
            new ParameterTypeSchema("{string}",
                    List.of("\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"", "'([^'\\\\]*(?:\\\\.[^'\\\\]*)*)'"), 1, "\\",
                    "String", ""),
            new ParameterTypeSchema("{}", List.of(".*"), 0, "", ANY, ""));

    /**
     * Validates and copies the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code placeholder} is blank or breaks a line, {@code regexps} is empty, a
     *                                  regexp is blank or not a regular expression, {@code valueGroup} is negative or
     *                                  a regexp lacks that group, a regexp uses a backreference, comments mode or
     *                                  an anchor (which cannot stand inside a step pattern), or {@code escape} is more
     *                                  than one character
     */
    public ParameterTypeSchema {
        Objects.requireNonNull(placeholder, "placeholder");
        if (placeholder.isBlank()) {
            throw new IllegalArgumentException("a parameter type needs a placeholder");
        }
        if (placeholder.indexOf('\n') >= 0 || placeholder.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("a parameter type's placeholder cannot break a line");
        }
        regexps = List.copyOf(Objects.requireNonNull(regexps, "regexps"));
        if (regexps.isEmpty()) {
            throw new IllegalArgumentException("parameter type " + placeholder + " needs at least one regexp");
        }
        if (valueGroup < 0) {
            throw new IllegalArgumentException("the value group of parameter type " + placeholder + " is negative");
        }
        for (String regexp : regexps) {
            if (regexp.isBlank()) {
                throw new IllegalArgumentException("parameter type " + placeholder + " cannot hold a blank regexp");
            }
            int groups;
            try {
                groups = Pattern.compile(regexp).matcher("").groupCount();
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("parameter type " + placeholder + " has an invalid regexp '" + regexp + "': "
                        + e.getDescription(), e);
            }
            String unsupported = Regexps.unsupported(regexp);
            if (unsupported != null) {
                throw new IllegalArgumentException("parameter type " + placeholder + " cannot use " + unsupported
                        + " in its regexp '" + regexp + "'");
            }
            if (valueGroup > groups) {
                throw new IllegalArgumentException("parameter type " + placeholder + " has no group " + valueGroup
                        + " in its regexp '" + regexp + "'");
            }
        }
        Objects.requireNonNull(escape, "escape");
        if (escape.length() > 1) {
            throw new IllegalArgumentException("the escape of parameter type " + placeholder + " is more than one character");
        }
        Objects.requireNonNull(type, "type");
        type = type.isBlank() ? ANY : type;
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(example, "example");
        if (!example.isEmpty() && regexps.stream().noneMatch(regexp -> Pattern.matches(regexp, example))) {
            throw new IllegalArgumentException("the example '" + example + "' of parameter type " + placeholder
                    + " matches none of its regexps");
        }
        featureDirectories = FeatureDirectories.normalize(
                Objects.requireNonNull(featureDirectories, "featureDirectories"));
    }

    /**
     * A parameter type applying to every feature file.
     *
     * @param placeholder how a step pattern writes it
     * @param regexps     the regular expressions its text matches, as alternatives
     * @param valueGroup  which capturing group holds the value; 0 for the whole match
     * @param escape      the character escaping the next one in the value, or {@code ""}
     * @param type        the type its value is meant to become, or {@link #ANY}
     * @param description what it stands for; may be empty
     * @param example     a text it matches; empty when none is given
     * @param source      where it is declared, or {@code null}
     * @throws IllegalArgumentException as the canonical constructor does
     */
    public ParameterTypeSchema(String placeholder, List<String> regexps, int valueGroup, String escape, String type,
                               String description, String example, @Nullable SourceLocation source) {
        this(placeholder, regexps, valueGroup, escape, type, description, example, source, List.of());
    }

    /**
     * A parameter type with no {@link #source()}.
     *
     * @param placeholder how a step pattern writes it
     * @param regexps     the regular expressions its text matches, as alternatives
     * @param valueGroup  which capturing group holds the value; 0 for the whole match
     * @param escape      the character escaping the next one in the value, or {@code ""}
     * @param type        the type its value is meant to become, or {@link #ANY}
     * @param description what it stands for; may be empty
     * @param example     a text it matches; empty when none is given
     * @throws IllegalArgumentException as the canonical constructor does
     */
    public ParameterTypeSchema(String placeholder, List<String> regexps, int valueGroup, String escape, String type,
                               String description, String example) {
        this(placeholder, regexps, valueGroup, escape, type, description, example, null);
    }

    /**
     * A parameter type with no {@link #example()}.
     *
     * @param placeholder how a step pattern writes it
     * @param regexps     the regular expressions its text matches, as alternatives
     * @param valueGroup  which capturing group holds the value; 0 for the whole match
     * @param escape      the character escaping the next one in the value, or {@code ""}
     * @param type        the type its value is meant to become, or {@link #ANY}
     * @param description what it stands for; may be empty
     * @throws IllegalArgumentException as the canonical constructor does
     */
    public ParameterTypeSchema(String placeholder, List<String> regexps, int valueGroup, String escape, String type,
                               String description) {
        this(placeholder, regexps, valueGroup, escape, type, description, "");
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

    /**
     * @param source where it is declared, or {@code null}
     * @return this parameter type declared there
     */
    public ParameterTypeSchema withSource(@Nullable SourceLocation source) {
        return new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, type, description, example, source,
                featureDirectories);
    }

    /**
     * @param featureDirectories the directories whose feature files alone it applies to; empty for every one
     * @return this parameter type, applying there
     */
    public ParameterTypeSchema withFeatureDirectories(List<String> featureDirectories) {
        return new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, type, description, example, source,
                featureDirectories);
    }
}
