package io.github.pickleflow.interchange.diagnostic;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes and reads diagnostics as plain data ({@link Map}s, {@link List}s, text and numbers), the shape
 * {@code diagnostics.schema.json} publishes, for any JSON library to print and parse.
 *
 * @since 0.1.0
 */
public final class DiagnosticReports {

    /** The version of the format written. */
    public static final int FORMAT = 1;

    /** Where the JSON schema of the format is, on the class path of this module. */
    public static final String SCHEMA = "/io/github/pickleflow/interchange/diagnostic/diagnostics.schema.json";

    private DiagnosticReports() {}

    /**
     * What reading a report gave: the report, and what in it could not be read.
     *
     * @param report   the report, holding the diagnostics that could be read
     * @param problems what could not be read, each naming where in the report; empty when all was read
     */
    public record Reading(DiagnosticReport report, List<String> problems) {

        /**
         * Copies the problems.
         */
        public Reading {
            Objects.requireNonNull(report, "report");
            problems = List.copyOf(problems);
        }
    }

    /**
     * Reads a report as a tool does: fields it does not know are ignored, as a later version of the same
     * {@value #FORMAT} format may add them, and a diagnostic that cannot be read is left out and told of, so that one
     * bad entry does not hide the others.
     *
     * @param data the report as plain data, as a JSON library parses it
     * @return the report read, and what could not be
     * @throws IllegalArgumentException if it is no report of format {@value #FORMAT}
     */
    public static Reading read(@Nullable Object data) {
        if (!(data instanceof Map<?, ?> report)) {
            throw new IllegalArgumentException("a report is an object");
        }
        if (!(report.get("format") instanceof Number format) || format.intValue() != FORMAT
                || format.doubleValue() != FORMAT) {
            throw new IllegalArgumentException("not a report of format " + FORMAT + ": " + report.get("format"));
        }
        String producer = text(report.get("producer"), "producer");
        String fingerprint = report.get("fingerprint") instanceof String text ? text : "";
        List<DiagnosticReport.Diagnostic> diagnostics = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        if (!(report.get("diagnostics") instanceof List<?> entries)) {
            throw new IllegalArgumentException("a report has its diagnostics, as an array");
        }
        for (int i = 0; i < entries.size(); i++) {
            try {
                diagnostics.add(diagnostic(entries.get(i)));
            } catch (IllegalArgumentException | NullPointerException | ClassCastException e) {
                problems.add("diagnostics[" + i + "]: " + e.getMessage());
            }
        }
        return new Reading(new DiagnosticReport(producer, fingerprint, diagnostics), problems);
    }

    private static DiagnosticReport.Diagnostic diagnostic(@Nullable Object data) {
        Map<?, ?> entry = object(data, "a diagnostic");
        Map<String, String> texts = new LinkedHashMap<>();
        Map<String, List<String>> lists = new LinkedHashMap<>();
        if (entry.get("arguments") != null) {
            for (Map.Entry<?, ?> argument : object(entry.get("arguments"), "arguments").entrySet()) {
                String name = text(argument.getKey(), "an argument's name");
                if (argument.getValue() instanceof List<?> items) {
                    List<String> list = new ArrayList<>(items.size());
                    for (Object item : items) {
                        list.add(text(item, "argument '" + name + "'"));
                    }
                    lists.put(name, list);
                } else {
                    texts.put(name, text(argument.getValue(), "argument '" + name + "'"));
                }
            }
        }
        List<DiagnosticReport.Related> related = new ArrayList<>();
        if (entry.get("related") instanceof List<?> places) {
            for (Object place : places) {
                Map<?, ?> item = object(place, "a related place");
                related.add(new DiagnosticReport.Related(location(item.get("location")),
                        item.get("message") instanceof String message ? message : ""));
            }
        }
        String severity = text(entry.get("severity"), "severity");
        return new DiagnosticReport.Diagnostic(text(entry.get("code"), "code"),
                DiagnosticReport.Severity.valueOf(severity), text(entry.get("message"), "message"),
                entry.get("location") == null ? null : location(entry.get("location")), texts, related, lists);
    }

    private static DiagnosticReport.Location location(@Nullable Object data) {
        Map<?, ?> location = object(data, "a location");
        DiagnosticReport.Region region = null;
        if (location.get("region") != null) {
            Map<?, ?> at = object(location.get("region"), "a region");
            region = new DiagnosticReport.Region(number(at.get("startLine"), "startLine"),
                    number(at.get("startColumn"), "startColumn"), number(at.get("endLine"), "endLine"),
                    number(at.get("endColumn"), "endColumn"));
        }
        return new DiagnosticReport.Location(location.get("uri") == null ? null : text(location.get("uri"), "uri"),
                region);
    }

    private static Map<?, ?> object(@Nullable Object data, String what) {
        if (data instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException(what + " is an object");
    }

    private static String text(@Nullable Object data, String what) {
        if (data instanceof String text) {
            return text;
        }
        throw new IllegalArgumentException(what + " is a text");
    }

    private static int number(@Nullable Object data, String what) {
        if (data instanceof Number number && number.doubleValue() == number.intValue()) {
            return number.intValue();
        }
        throw new IllegalArgumentException(what + " is a whole number");
    }

    /**
     * @param report a report
     * @return it as plain data, with the current {@value #FORMAT} format version
     */
    public static Map<String, Object> write(DiagnosticReport report) {
        Objects.requireNonNull(report, "report");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("format", FORMAT);
        data.put("producer", report.producer());
        if (!report.fingerprint().isEmpty()) {
            data.put("fingerprint", report.fingerprint());
        }
        data.put("diagnostics", write(report.diagnostics()));
        return data;
    }

    /**
     * @param diagnostics diagnostics
     * @return them as plain data, each as {@link #write(DiagnosticReport.Diagnostic)} gives it
     */
    public static List<Map<String, Object>> write(List<DiagnosticReport.Diagnostic> diagnostics) {
        return diagnostics.stream().map(DiagnosticReports::write).toList();
    }

    /**
     * @param diagnostic a diagnostic
     * @return it as plain data, leaving out what it does not have
     */
    public static Map<String, Object> write(DiagnosticReport.Diagnostic diagnostic) {
        Objects.requireNonNull(diagnostic, "diagnostic");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", diagnostic.code());
        data.put("severity", diagnostic.severity().name());
        data.put("message", diagnostic.message());
        DiagnosticReport.Location location = diagnostic.location();
        if (location != null) {
            data.put("location", write(location));
        }
        if (!diagnostic.arguments().isEmpty() || !diagnostic.lists().isEmpty()) {
            Map<String, Object> arguments = new LinkedHashMap<>(diagnostic.arguments());
            arguments.putAll(diagnostic.lists());
            data.put("arguments", arguments);
        }
        if (!diagnostic.related().isEmpty()) {
            data.put("related", diagnostic.related().stream().map(related -> {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("location", write(related.location()));
                if (!related.message().isEmpty()) {
                    entry.put("message", related.message());
                }
                return entry;
            }).toList());
        }
        return data;
    }

    private static Map<String, Object> write(DiagnosticReport.Location location) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (location.uri() != null) {
            data.put("uri", location.uri());
        }
        DiagnosticReport.Region region = location.region();
        if (region != null) {
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("startLine", region.startLine());
            at.put("startColumn", region.startColumn());
            at.put("endLine", region.endLine());
            at.put("endColumn", region.endColumn());
            data.put("region", at);
        }
        return data;
    }
}
