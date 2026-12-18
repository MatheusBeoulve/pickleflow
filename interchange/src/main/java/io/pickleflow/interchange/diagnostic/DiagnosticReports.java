package io.pickleflow.interchange.diagnostic;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Writes diagnostics as plain data ({@link Map}s, {@link List}s, text and numbers), the shape
 * {@code diagnostics.schema.json} publishes, for any JSON library to print.
 *
 * @since 0.1.0
 */
public final class DiagnosticReports {

    /** The version of the format written. */
    public static final int FORMAT = 1;

    /** Where the JSON schema of the format is, on the class path of this module. */
    public static final String SCHEMA = "/io/pickleflow/interchange/diagnostic/diagnostics.schema.json";

    private DiagnosticReports() {}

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
