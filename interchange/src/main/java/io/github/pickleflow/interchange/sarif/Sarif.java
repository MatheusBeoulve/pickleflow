package io.github.pickleflow.interchange.sarif;

import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Converts diagnostics in the interchange format to SARIF 2.1.0, for code scanning and CI annotations: one run a
 * tool, a rule for each code its results use, described by the code's catalog when one is given.
 *
 * <p>The interchange regions are SARIF's: 1-based lines, UTF-16 columns, the end exclusive. A relative URI is given
 * against the base {@value #BASE}, which {@link #log} defines as the directory the places are relative to.</p>
 *
 * @since 0.1.0
 */
public final class Sarif {

    /** The SARIF version written. */
    public static final String VERSION = "2.1.0";

    /** Where the SARIF 2.1.0 schema is published. */
    public static final String SCHEMA = "https://json.schemastore.org/sarif-2.1.0.json";

    /** The base id relative URIs are given against. */
    public static final String BASE = "WORKSPACE";

    private Sarif() {}

    /**
     * A tool's results.
     *
     * @param tool        the tool's name, such as {@code PickleFlow} or a producer's
     * @param catalogs    catalogs describing its codes; a code none describes gets a rule of its code alone
     * @param diagnostics its diagnostics, their relative places against the same directory
     */
    public record Run(String tool, List<CodeCatalog> catalogs, List<DiagnosticReport.Diagnostic> diagnostics) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Run {
            Objects.requireNonNull(tool, "tool");
            catalogs = List.copyOf(catalogs);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    /**
     * @param base the directory relative places are against, as an absolute URI ending with {@code /}
     * @param runs the runs
     * @return the SARIF log, as plain data
     */
    public static Map<String, Object> log(String base, List<Run> runs) {
        Objects.requireNonNull(base, "base");
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("$schema", SCHEMA);
        log.put("version", VERSION);
        List<Map<String, Object>> written = new ArrayList<>();
        for (Run run : runs) {
            written.add(run(base, run));
        }
        log.put("runs", written);
        return log;
    }

    private static Map<String, Object> run(String base, Run run) {
        List<String> codes = new ArrayList<>();
        List<Map<String, Object>> rules = new ArrayList<>();
        List<Map<String, Object>> results = new ArrayList<>();
        for (DiagnosticReport.Diagnostic diagnostic : run.diagnostics()) {
            int index = codes.indexOf(diagnostic.code());
            if (index < 0) {
                index = codes.size();
                codes.add(diagnostic.code());
                rules.add(rule(diagnostic, run.catalogs()));
            }
            results.add(result(diagnostic, index));
        }
        Map<String, Object> driver = new LinkedHashMap<>();
        driver.put("name", run.tool());
        driver.put("rules", rules);
        Map<String, Object> written = new LinkedHashMap<>();
        written.put("tool", Map.of("driver", driver));
        written.put("originalUriBaseIds", Map.of(BASE, Map.of("uri", base)));
        written.put("columnKind", "utf16CodeUnits");
        written.put("results", results);
        return written;
    }

    private static Map<String, Object> rule(DiagnosticReport.Diagnostic diagnostic, List<CodeCatalog> catalogs) {
        String name = diagnostic.code().substring(diagnostic.code().indexOf('/') + 1);
        Optional<CodeCatalog.Code> code = catalogs.stream()
                .filter(catalog -> catalog.owner().equals(diagnostic.owner()))
                .flatMap(catalog -> catalog.code(name).stream()).findFirst();
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("id", diagnostic.code());
        rule.put("name", name);
        code.ifPresent(entry -> {
            rule.put("shortDescription", Map.of("text", entry.summary()));
            rule.put("defaultConfiguration", Map.of("level", level(entry.severity())));
        });
        return rule;
    }

    private static Map<String, Object> result(DiagnosticReport.Diagnostic diagnostic, int ruleIndex) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ruleId", diagnostic.code());
        result.put("ruleIndex", ruleIndex);
        result.put("level", level(diagnostic.severity()));
        result.put("message", Map.of("text", diagnostic.message()));
        DiagnosticReport.Location location = diagnostic.location();
        Map<String, Object> physical = location == null ? null : physical(location);
        if (physical != null) {
            result.put("locations", List.of(Map.of("physicalLocation", physical)));
        }
        List<Map<String, Object>> related = new ArrayList<>();
        for (DiagnosticReport.Related place : diagnostic.related()) {
            Map<String, Object> where = physical(place.location());
            if (where != null) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", related.size());
                item.put("physicalLocation", where);
                if (!place.message().isEmpty()) {
                    item.put("message", Map.of("text", place.message()));
                }
                related.add(item);
            }
        }
        if (!related.isEmpty()) {
            result.put("relatedLocations", related);
        }
        if (!diagnostic.arguments().isEmpty() || !diagnostic.lists().isEmpty()) {
            Map<String, Object> arguments = new LinkedHashMap<>(diagnostic.arguments());
            arguments.putAll(diagnostic.lists());
            result.put("properties", Map.of("arguments", arguments));
        }
        return result;
    }

    /** A place in a file; none for a text that is no file. */
    private static @Nullable Map<String, Object> physical(DiagnosticReport.Location location) {
        String uri = location.uri();
        if (uri == null) {
            return null;
        }
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("uri", uri);
        if (!uri.startsWith("/") && !hasScheme(uri)) {
            artifact.put("uriBaseId", BASE);
        }
        Map<String, Object> physical = new LinkedHashMap<>();
        physical.put("artifactLocation", artifact);
        DiagnosticReport.Region region = location.region();
        if (region != null) {
            Map<String, Object> written = new LinkedHashMap<>();
            written.put("startLine", region.startLine());
            written.put("startColumn", region.startColumn());
            written.put("endLine", region.endLine());
            written.put("endColumn", region.endColumn());
            physical.put("region", written);
        }
        return physical;
    }

    private static boolean hasScheme(String uri) {
        int colon = uri.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        for (int i = 0; i < colon; i++) {
            char c = uri.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                return false;
            }
            if (i == 0 ? !Character.isLetter(c)
                    : !(Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.')) {
                return false;
            }
        }
        return true;
    }

    private static String level(DiagnosticReport.Severity severity) {
        return switch (severity) {
            case ERROR -> "error";
            case WARNING -> "warning";
            case INFORMATION -> "note";
        };
    }
}
