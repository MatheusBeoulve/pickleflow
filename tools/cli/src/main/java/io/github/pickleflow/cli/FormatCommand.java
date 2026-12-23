package io.github.pickleflow.cli;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;
import picocli.CommandLine.ArgGroup;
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
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Formats {@code .feature} files using PickleFlow's formatter.
 */
@Command(
        name = "format",
        mixinStandardHelpOptions = true,
        description = "Format .feature files."
)
public final class FormatCommand implements Callable<Integer> {

    static final class Mode {
        @Option(names = "--check", description = "Check whether files are formatted; exit 1 if changes are needed.")
        boolean check;

        @Option(names = "--write", description = "Rewrite changed .feature files in place.")
        boolean write;
    }

    @ArgGroup
    private @Nullable Mode mode;

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
    @Parameters(arity = "0..*", paramLabel = "<path>", description = "Feature files or directories to format.")
    private List<String> paths = List.of();

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the {@code format} subcommand for Picocli. */
    public FormatCommand() {}

    @Override
    @SuppressWarnings("resource") // writers come from the command line, which owns them
    public Integer call() throws IOException {
        boolean check = mode != null && mode.check;
        boolean write = mode != null && mode.write;

        WorkspaceConfig config = PickleFlowCli.loadConfig(spec, false, false);
        WorkspaceIndex index = new WorkspaceIndex(config);
        WorkspaceIndex.Snapshot snapshot = index.snapshot();
        List<Path> files = index.discoverFeatureFiles(paths);

        PrintWriter out = PickleFlowCli.out(spec);
        int changedCount = 0;

        for (Path file : files) {
            String original = Files.readString(file, StandardCharsets.UTF_8);
            GherkinLanguage language = snapshot.language(index.relativize(file));
            SyntaxTree tree = language.parse(original);
            String formatted = language.format(tree);
            boolean changed = !formatted.equals(original);
            if (changed) {
                changedCount++;
            }
            if (check) {
                if (changed) {
                    out.println(index.relativize(file));
                }
            } else if (write) {
                if (changed) {
                    Files.writeString(file, formatted, StandardCharsets.UTF_8);
                    out.println("formatted " + index.relativize(file));
                }
            } else {
                out.print(formatted);
                out.flush();
            }
        }

        if (check && changedCount > 0) {
            return CommandLine.ExitCode.SOFTWARE;
        }
        return CommandLine.ExitCode.OK;
    }
}
