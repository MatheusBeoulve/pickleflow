package io.pickleflow.interchange.diagnostic;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What a producer found wrong, as one document: the diagnostics, and what produced them from which inputs.
 *
 * @param producer    the producer's name, such as {@code pickleflow-processor}; never blank
 * @param fingerprint the fingerprint of the vocabulary the diagnostics were found with, so a tool can tell they are
 *                    stale; empty when not known
 * @param diagnostics the diagnostics, in the order found
 * @since 0.1.0
 */
public record DiagnosticReport(String producer, String fingerprint, List<Diagnostic> diagnostics) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code producer} is blank
     */
    public DiagnosticReport {
        Objects.requireNonNull(producer, "producer");
        if (producer.isBlank()) {
            throw new IllegalArgumentException("a diagnostic report needs a producer");
        }
        Objects.requireNonNull(fingerprint, "fingerprint");
        diagnostics = List.copyOf(diagnostics);
    }

    /** How bad a diagnostic is. */
    public enum Severity {
        /** Something is wrong: what it is in cannot run as written. */
        ERROR,
        /** Something is likely wrong, but runs. */
        WARNING,
        /** Something worth knowing. */
        INFORMATION
    }

    /**
     * One thing found wrong.
     *
     * @param code      what is wrong, as {@code owner/NAME} (such as {@code gherkin/STEP_AMBIGUOUS}): the owner names
     *                  who defines the code, in lowercase words separated by {@code .} or {@code -}, and the name is in
     *                  upper case; stable, so tools act on it
     * @param severity  how bad it is
     * @param message   what is wrong, in words, for people; tools act on {@code code} and {@code arguments} instead
     * @param location  where it is; {@code null} when it is nowhere in particular
     * @param arguments what describes it, by name, as each code documents them; may be empty
     * @param related   other places that explain it, such as the other definition of an ambiguous step
     */
    public record Diagnostic(String code, Severity severity, String message, @Nullable Location location,
                             Map<String, String> arguments, List<Related> related) {

        private static final Pattern CODE =
                Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)*/[A-Z][A-Z0-9_]*");

        /**
         * @throws NullPointerException     if a component, argument name or value is {@code null}
         * @throws IllegalArgumentException if {@code code} is not {@code owner/NAME}, or {@code message} is blank
         */
        public Diagnostic {
            Objects.requireNonNull(code, "code");
            if (!CODE.matcher(code).matches()) {
                throw new IllegalArgumentException("not an owner/NAME diagnostic code: " + code);
            }
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(message, "message");
            if (message.isBlank()) {
                throw new IllegalArgumentException("diagnostic " + code + " needs a message");
            }
            Map<String, String> copy = new LinkedHashMap<>();
            Objects.requireNonNull(arguments, "arguments").forEach((name, value) ->
                    copy.put(Objects.requireNonNull(name, "argument name"), Objects.requireNonNull(value, name)));
            arguments = Collections.unmodifiableMap(copy);
            related = List.copyOf(related);
        }

        /**
         * @return the part of {@link #code()} naming who defines it, such as {@code gherkin}
         */
        public String owner() {
            return code.substring(0, code.indexOf('/'));
        }
    }

    /**
     * A place in a text.
     *
     * @param uri    the text, as a URI reference: a relative one is resolved against the workspace root; {@code null}
     *               for a text that is no file, such as one given inline
     * @param region the part of the text
     */
    public record Location(@Nullable String uri, Region region) {

        /**
         * @throws NullPointerException     if {@code region} is {@code null}
         * @throws IllegalArgumentException if {@code uri} is blank or not a URI reference
         */
        public Location {
            if (uri != null) {
                if (uri.isBlank()) {
                    throw new IllegalArgumentException("a location's uri cannot be blank");
                }
                try {
                    new URI(uri);
                } catch (URISyntaxException e) {
                    throw new IllegalArgumentException("not a URI reference: " + uri, e);
                }
            }
            Objects.requireNonNull(region, "region");
        }
    }

    /**
     * A part of a text, from its start up to, not including, its end. Lines and columns count from 1, and columns count
     * UTF-16 code units, as JSON strings, the Language Server Protocol and SARIF's defaults do. An empty region
     * (start equal to end) marks a position.
     *
     * @param startLine   the line of the first character
     * @param startColumn the column of the first character
     * @param endLine     the line of the end
     * @param endColumn   the column just after the last character
     */
    public record Region(int startLine, int startColumn, int endLine, int endColumn) {

        /**
         * @throws IllegalArgumentException if a line or column is below 1, or the end is before the start
         */
        public Region {
            if (startLine < 1 || startColumn < 1 || endLine < 1 || endColumn < 1) {
                throw new IllegalArgumentException("lines and columns count from 1: " + this);
            }
            if (endLine < startLine || (endLine == startLine && endColumn < startColumn)) {
                throw new IllegalArgumentException("a region cannot end before it starts: " + this);
            }
        }
    }

    /**
     * Another place that explains a diagnostic.
     *
     * @param location where it is
     * @param message  what it is, in words; empty when the diagnostic's message says it
     */
    public record Related(Location location, String message) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Related {
            Objects.requireNonNull(location, "location");
            Objects.requireNonNull(message, "message");
        }
    }
}
