package io.github.pickleflow.interchange.catalog;

import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The codes one owner defines, as {@code owner/NAME} in diagnostics: what each means and the arguments its
 * diagnostics carry, so that a tool can explain a diagnostic it never saw without knowing the language it came from.
 *
 * @param owner the owner, as in {@code gherkin/STEP_AMBIGUOUS}
 * @param codes its codes
 * @since 0.1.0
 */
public record CodeCatalog(String owner, List<Code> codes) {

    private static final Pattern OWNER = Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)*");
    private static final Pattern NAME = Pattern.compile("[A-Z][A-Z0-9_]*");

    /**
     * @throws IllegalArgumentException if the owner is not one, or two codes share a name
     */
    public CodeCatalog {
        if (!OWNER.matcher(Objects.requireNonNull(owner, "owner")).matches()) {
            throw new IllegalArgumentException("not an owner: " + owner);
        }
        codes = List.copyOf(codes);
        Set<String> names = new HashSet<>();
        for (Code code : codes) {
            if (!names.add(code.name())) {
                throw new IllegalArgumentException("code " + code.name() + " is given twice");
            }
        }
    }

    /**
     * @param name a code's name, such as {@code STEP_AMBIGUOUS}
     * @return the code of that name
     */
    public Optional<Code> code(String name) {
        return codes.stream().filter(code -> code.name().equals(name)).findFirst();
    }

    /**
     * A code.
     *
     * @param name      its name, such as {@code STEP_AMBIGUOUS}
     * @param severity  how bad its diagnostics are
     * @param summary   what it means, in a line
     * @param related   what its diagnostics' related places are; empty when they have none
     * @param arguments the arguments its diagnostics carry, in order
     */
    public record Code(String name, DiagnosticReport.Severity severity, String summary, String related,
                       List<Argument> arguments) {

        /**
         * @throws IllegalArgumentException if the name is not one, the summary is blank, or two arguments share a name
         */
        public Code {
            if (!NAME.matcher(Objects.requireNonNull(name, "name")).matches()) {
                throw new IllegalArgumentException("not a code name: " + name);
            }
            Objects.requireNonNull(severity, "severity");
            if (Objects.requireNonNull(summary, "summary").isBlank()) {
                throw new IllegalArgumentException("code " + name + " has no summary");
            }
            Objects.requireNonNull(related, "related");
            arguments = List.copyOf(arguments);
            Set<String> names = new HashSet<>();
            for (Argument argument : arguments) {
                if (!names.add(argument.name())) {
                    throw new IllegalArgumentException("argument " + argument.name() + " of " + name
                            + " is given twice");
                }
            }
        }
    }

    /**
     * An argument a code's diagnostics carry.
     *
     * @param name        its name
     * @param list        whether it is a list of texts (a JSON array), not a text
     * @param description what it is
     */
    public record Argument(String name, boolean list, String description) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Argument {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }
}
