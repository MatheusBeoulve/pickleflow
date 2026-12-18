package io.pickleflow.cli;

import io.pickleflow.cli.workspace.JsonCodec;
import io.pickleflow.cli.workspace.WorkspaceConfig;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.SyntaxTree;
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
        JSON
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
            description = "Output format: text or json (default: text)."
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
        GherkinLanguage language = snapshot.language();
        List<Path> files = index.discoverFeatureFiles(paths);

        int errorCount = 0;
        int warningCount = 0;
        List<Map<String, Object>> jsonFiles = new ArrayList<>();
        PrintWriter out = PickleFlowCli.out(spec);

        for (Path file : files) {
            String rel = index.relativize(file);
            String text = Files.readString(file, StandardCharsets.UTF_8);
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
                            + diagnostic.severity().name() + " [" + diagnostic.problem().name() + "] "
                            + diagnostic.message());
                } else {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("line", line);
                    item.put("column", column);
                    item.put("severity", diagnostic.severity().name());
                    item.put("problem", diagnostic.problem().name());
                    item.put("message", diagnostic.message());
                    jsonDiagnostics.add(item);
                }
            }
            if (format == Format.JSON) {
                Map<String, Object> fileEntry = new LinkedHashMap<>();
                fileEntry.put("file", rel);
                fileEntry.put("diagnostics", jsonDiagnostics);
                jsonFiles.add(fileEntry);
            }
        }

        if (format == Format.JSON) {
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
