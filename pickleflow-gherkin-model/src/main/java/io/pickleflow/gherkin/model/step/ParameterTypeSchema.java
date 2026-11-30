package io.pickleflow.gherkin.model.step;

import java.util.List;
import java.util.Objects;

/**
 * A custom Cucumber Expression parameter type, as plain data: its placeholder name (written as {@code {name}} in
 * step expressions), regular expressions matching its values, target type name for hover/completion display, and
 * human-readable description.
 *
 * @param name        the parameter type name used inside {@code {name}}, non-blank
 * @param regexps     one or more non-blank regular expression alternatives matching this type
 * @param typeName    display name of the bound type (for example {@code Color} or {@code int}); may be empty
 * @param description human-readable explanation for editor hovers and completions; may be empty
 * @since 1.0.0
 */
public record ParameterTypeSchema(String name, List<String> regexps, String typeName, String description) {

    /**
     * Validates and defensively copies the parameter type components.
     *
     * @throws NullPointerException     if any component is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank, {@code regexps} is empty, or any regexp is blank
     */
    public ParameterTypeSchema {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a parameter type needs a name");
        }
        regexps = List.copyOf(Objects.requireNonNull(regexps, "regexps"));
        if (regexps.isEmpty()) {
            throw new IllegalArgumentException("parameter type {" + name + "} needs at least one regexp");
        }
        for (String regexp : regexps) {
            if (regexp == null || regexp.isBlank()) {
                throw new IllegalArgumentException("parameter type {" + name + "} cannot hold a blank regexp");
            }
        }
        Objects.requireNonNull(typeName, "typeName");
        Objects.requireNonNull(description, "description");
    }

    /**
     * Creates a parameter type backed by a single regular expression and empty description.
     *
     * @param name     the parameter type name
     * @param regexp   the matching regular expression
     * @param typeName display name of the bound type
     * @return the parameter type
     */
    public static ParameterTypeSchema of(String name, String regexp, String typeName) {
        return new ParameterTypeSchema(name, List.of(Objects.requireNonNull(regexp, "regexp")), typeName, "");
    }

    /**
     * Creates a parameter type backed by multiple regular expression alternatives and empty description.
     *
     * @param name     the parameter type name
     * @param regexps  the matching regular expressions
     * @param typeName display name of the bound type
     * @return the parameter type
     */
    public static ParameterTypeSchema of(String name, List<String> regexps, String typeName) {
        return new ParameterTypeSchema(name, regexps, typeName, "");
    }
}
