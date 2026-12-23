package io.github.pickleflow.cli;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;
import picocli.CommandLine.Spec;

import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Main entry point for the language-agnostic PickleFlow platform CLI.
 */
@Command(
        name = "pickleflow",
        mixinStandardHelpOptions = true,
        description = "PickleFlow platform CLI for Extended Gherkin, vocabularies, and AI tooling.",
        subcommands = {
                McpCommand.class,
                ValidateCommand.class,
                QueryCommand.class,
                FormatCommand.class,
                VocabularyCommand.class
        }
)
public final class PickleFlowCli implements Callable<Integer> {

    @Option(
            names = {"-C", "--directory"},
            scope = ScopeType.INHERIT,
            paramLabel = "<dir>",
            description = "Run as if started in <dir> (default: .)."
    )
    private @Nullable Path directory;

    @Option(
            names = "--config",
            scope = ScopeType.INHERIT,
            paramLabel = "<file>",
            description = "Config file (default: pickleflow.json)."
    )
    private @Nullable Path configFile;

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the root CLI command instance for Picocli. */
    public PickleFlowCli() {}

    /**
     * CLI entry point.
     *
     * @param args command-line arguments
     */
    public static void main(String[] args) {
        int exitCode = execute(args);
        System.exit(exitCode);
    }

    /**
     * Executes the CLI against standard output and standard error without calling {@link System#exit}.
     *
     * @param args command-line arguments
     * @return process exit code
     */
    public static int execute(String... args) {
        return newCommandLine().execute(args);
    }

    /**
     * Executes the CLI using explicit output and error writers.
     *
     * @param out  output writer
     * @param err  error writer
     * @param args command-line arguments
     * @return process exit code
     */
    public static int execute(PrintWriter out, PrintWriter err, String... args) {
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");
        return newCommandLine()
                .setOut(out)
                .setErr(err)
                .execute(args);
    }

    private static CommandLine newCommandLine() {
        CommandLine commandLine = new CommandLine(new PickleFlowCli())
                .setCaseInsensitiveEnumValuesAllowed(true);
        commandLine.getCommandSpec().version(PickleFlowVersion.current());
        return commandLine;
    }

    @Override
    public Integer call() {
        if (spec != null) {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
        return CommandLine.ExitCode.USAGE;
    }

    WorkspaceConfig loadConfig(boolean strictTagsOverride, boolean watch) {
        Path root = directory != null ? directory : Path.of("").toAbsolutePath().normalize();
        return WorkspaceConfig.load(root, configFile, strictTagsOverride, watch);
    }

    static WorkspaceConfig loadConfig(@Nullable CommandSpec spec, boolean strictTagsOverride, boolean watch) {
        if (spec != null && spec.root().userObject() instanceof PickleFlowCli root) {
            return root.loadConfig(strictTagsOverride, watch);
        }
        return WorkspaceConfig.load(Path.of("").toAbsolutePath().normalize(), null, strictTagsOverride, watch);
    }

    static PrintWriter out(@Nullable CommandSpec spec) {
        return spec != null
                ? spec.commandLine().getOut()
                : new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), true);
    }

    static PrintWriter err(@Nullable CommandSpec spec) {
        return spec != null
                ? spec.commandLine().getErr()
                : new PrintWriter(new OutputStreamWriter(System.err, StandardCharsets.UTF_8), true);
    }
}
