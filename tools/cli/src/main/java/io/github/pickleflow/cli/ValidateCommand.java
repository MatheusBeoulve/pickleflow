package io.github.pickleflow.cli;

import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import io.github.pickleflow.interchange.sarif.Sarif;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Validates {@code .feature} files against the workspace vocabulary.
 */
@Command(
        name = "validate",
        mixinStandardHelpOptions = true,
        description = "Validate .feature files against the workspace vocabulary."
)
public final class ValidateCommand implements Callable<Integer> {

    /** Output format for validation results. */
    public enum Format {
        /** Human-readable compiler-style lines. */
        TEXT,
        /** Machine-readable JSON report. */
        JSON,
        /**
         * A SARIF 2.1.0 log, for code scanning: the features' diagnostics, then each producer report's that is not
         * stale, a run each, their rules described by the code catalogs.
         */
        SARIF
    }

    @Option(
            names = "--strict-tags",
            description = "Report unknown tags as strict-tag validation errors."
    )
    private boolean strictTags;

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
    @Option(
            names = "--format",
            defaultValue = "TEXT",
            description = "Output format: text, json or sarif (default: text)."
    )
    private Format format = Format.TEXT;

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
    @Parameters(arity = "0..*", paramLabel = "<path>", description = "Feature files or directories to validate.")
    private List<String> paths = List.of();

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the {@code validate} subcommand for Picocli. */
    public ValidateCommand() {}

    @Override
    @SuppressWarnings("resource") // writers come from the command line, which owns them
    public Integer call() throws IOException {
        WorkspaceConfig config = PickleFlowCli.loadConfig(spec, strictTags, false);
        WorkspaceIndex index = new WorkspaceIndex(config);
        WorkspaceIndex.Snapshot snapshot = index.snapshot();
        List<Path> files = index.discoverFeatureFiles(paths);

        int errorCount = 0;
        int warningCount = 0;
        List<Map<String, Object>> jsonFiles = new ArrayList<>();
        List<DiagnosticReport.Diagnostic> found = new ArrayList<>();
        PrintWriter out = PickleFlowCli.out(spec);

        for (Path file : files) {
            String rel = index.relativize(file);
            String text = Files.readString(file, StandardCharsets.UTF_8);
            GherkinLanguage language = snapshot.language(rel);
            SyntaxTree tree = language.parse(text);
            List<Diagnostic> diagnostics = language.diagnostics(tree);

            List<Map<String, Object>> jsonDiagnostics = new ArrayList<>();
            for (Diagnostic diagnostic : diagnostics) {
                int line = tree.line(diagnostic.offset());
                int column = tree.column(diagnostic.offset());
                if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
                    errorCount++;
                } else {
                    warningCount++;
                }
                if (format == Format.TEXT) {
                    out.println(rel + ":" + line + ":" + column + ": "
                            + diagnostic.severity().name() + " [" + InterchangeDiagnostics.OWNER + "/"
                            + diagnostic.problem().name() + "] " + diagnostic.message());
                } else {
                    DiagnosticReport.Diagnostic written = InterchangeDiagnostics.of(diagnostic, tree,
                            InterchangeDiagnostics.uri(rel), snapshot.vocabulary());
                    found.add(written);
                    jsonDiagnostics.add(DiagnosticReports.write(written));
                }
            }
            if (format == Format.JSON) {
                Map<String, Object> fileEntry = new LinkedHashMap<>();
                fileEntry.put("file", rel);
                fileEntry.put("diagnostics", jsonDiagnostics);
                jsonFiles.add(fileEntry);
            }
        }

        if (format == Format.SARIF) {
            List<Sarif.Run> runs = new ArrayList<>();
            runs.add(new Sarif.Run("PickleFlow", snapshot.catalogs(), found));
            for (ProducerReport report : snapshot.reports()) {
                // a stale report tells of code as it was, not as it is
                if (report.freshness() != ProducerReport.Freshness.STALE) {
                    runs.add(new Sarif.Run(report.producer().isEmpty() ? index.relativize(report.file())
                            : report.producer(), snapshot.catalogs(), report.diagnostics()));
                }
            }
            String base = config.workspaceRoot().toUri().toASCIIString();
            out.println(JsonCodec.toJson(Sarif.log(base.endsWith("/") ? base : base + "/", runs)));
        } else if (format == Format.JSON) {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("valid", errorCount == 0);
            report.put("fileCount", files.size());
            report.put("errorCount", errorCount);
            report.put("warningCount", warningCount);
            report.put("files", jsonFiles);
            out.println(JsonCodec.toJson(report));
        } else if (errorCount == 0 && warningCount == 0) {
            out.println("Validated " + files.size() + " feature file(s): 0 errors, 0 warnings.");
        }
        return errorCount == 0 ? CommandLine.ExitCode.OK : CommandLine.ExitCode.SOFTWARE;
    }
}
