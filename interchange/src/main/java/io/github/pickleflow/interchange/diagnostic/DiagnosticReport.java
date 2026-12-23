package io.github.pickleflow.interchange.diagnostic;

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
 * @param producer    the producer's name, such as {@code pickleflow-indexer}; never blank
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
     * @param arguments what describes it that is a text, by name, as each code documents them; may be empty
     * @param related   other places that explain it, such as the other definition of an ambiguous step
     * @param lists     what describes it that is a list of texts, by name, as each code documents them; no name is
     *                  in both {@code arguments} and {@code lists}
     */
    public record Diagnostic(String code, Severity severity, String message, @Nullable Location location,
                             Map<String, String> arguments, List<Related> related, Map<String, List<String>> lists) {

        private static final Pattern CODE =
                Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)*/[A-Z][A-Z0-9_]*");

        /**
         * @throws NullPointerException     if a component, argument name or value is {@code null}
         * @throws IllegalArgumentException if {@code code} is not {@code owner/NAME}, {@code message} is blank, or an
         *                                  argument is both a text and a list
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
            Map<String, List<String>> listCopy = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> list : Objects.requireNonNull(lists, "lists").entrySet()) {
                String name = Objects.requireNonNull(list.getKey(), "argument name");
                if (copy.containsKey(name)) {
                    throw new IllegalArgumentException("argument '" + name + "' is both a text and a list");
                }
                listCopy.put(name, List.copyOf(list.getValue()));
            }
            lists = Collections.unmodifiableMap(listCopy);
        }

        /**
         * A diagnostic whose arguments are all texts.
         *
         * @param code      what is wrong, as {@code owner/NAME}
         * @param severity  how bad it is
         * @param message   what is wrong, in words
         * @param location  where it is, or {@code null}
         * @param arguments what describes it
         * @param related   other places that explain it
         */
        public Diagnostic(String code, Severity severity, String message, @Nullable Location location,
                          Map<String, String> arguments, List<Related> related) {
            this(code, severity, message, location, arguments, related, Map.of());
        }

        /**
         * @return the part of {@link #code()} naming who defines it, such as {@code gherkin}
         */
        public String owner() {
            return code.substring(0, code.indexOf('/'));
        }
    }

    /**
     * A place: a part of a text, a whole file, or both.
     *
     * @param uri    the text, as a URI reference: a relative one is resolved against the file holding it, or the
     *               workspace root in a reply that is no file; {@code null}
     *               for a text that is no file, such as one given inline
     * @param region the part of the text; {@code null} for the whole file, when where in it is not known
     */
    public record Location(@Nullable String uri, @Nullable Region region) {

        /**
         * @throws IllegalArgumentException if both are {@code null}, or {@code uri} is blank or not a URI reference
         */
        public Location {
            if (uri == null && region == null) {
                throw new IllegalArgumentException("a location needs a uri, a region or both");
            }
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
