package io.pickleflow.cli;

import io.pickleflow.cli.workspace.JsonCodec;
import io.pickleflow.cli.workspace.WorkspaceConfig;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Inspects, refreshes, or checks the workspace vocabulary.
 */
@Command(
        name = "vocabulary",
        mixinStandardHelpOptions = true,
        description = "Inspect, refresh, or check the workspace vocabulary.",
        subcommands = {
                VocabularyCommand.Show.class,
                VocabularyCommand.Refresh.class,
                VocabularyCommand.Check.class
        }
)
public final class VocabularyCommand implements Callable<Integer> {

    /** Output format for vocabulary commands. */
    public enum Format {
        /** Human-readable summary or lines. */
        TEXT,
        /** Machine-readable JSON output. */
        JSON
    }

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the {@code vocabulary} command group for Picocli. */
    public VocabularyCommand() {}

    @Override
    public Integer call() {
        if (spec != null) {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
        return CommandLine.ExitCode.USAGE;
    }

    /** Prints the merged workspace vocabulary as a summary or JSON. */
    @Command(
            name = "show",
            mixinStandardHelpOptions = true,
            description = "Print the merged workspace vocabulary (text or JSON)."
    )
    public static final class Show implements Callable<Integer> {

        @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
        @Option(
                names = "--format",
                defaultValue = "TEXT",
                description = "Output format: text or json (default: text)."
        )
        private Format format = Format.TEXT;

        @Spec
        private @Nullable CommandSpec spec;

        /** Creates the {@code vocabulary show} subcommand for Picocli. */
        public Show() {}

        @Override
        @SuppressWarnings("resource") // writers come from the command line, which owns them
        public Integer call() {
            WorkspaceConfig config = PickleFlowCli.loadConfig(spec, false, false);
            WorkspaceIndex index = new WorkspaceIndex(config);
            WorkspaceIndex.Snapshot snapshot = index.snapshot();
            GherkinVocabulary vocabulary = snapshot.vocabulary();
            PrintWriter out = PickleFlowCli.out(spec);

            if (format == Format.JSON) {
                out.println(JsonCodec.toJson(Vocabularies.write(vocabulary)));
            } else {
                out.println("Sources (" + snapshot.vocabularySources().size() + "):");
                for (var source : snapshot.vocabularySources()) {
                    out.println("  - " + index.relativize(source));
                }
                out.println("Dialects: " + vocabulary.dialects().dialects().size());
                out.println("Tag types: " + vocabulary.tagTypes().size());
                out.println("Step types: " + vocabulary.stepTypes().size());
                out.println("Parameter types: " + vocabulary.parameterTypes().size());
                out.println("DocString types: " + vocabulary.docStringTypes().size());
                out.println("Variables: " + vocabulary.variables().size());
                out.println("Problems: " + snapshot.problems().size());
            }
            return CommandLine.ExitCode.OK;
        }
    }

    /** Runs configured vocabulary producers and reloads the merged vocabulary. */
    @Command(
            name = "refresh",
            mixinStandardHelpOptions = true,
            description = "Run configured producers, then merge their vocabularies."
    )
    public static final class Refresh implements Callable<Integer> {

        @Option(
                names = "--producer",
                paramLabel = "<name>",
                description = "Run only the named producer from pickleflow.json."
        )
        private @Nullable String producerName;

        @Spec
        private @Nullable CommandSpec spec;

        /** Creates the {@code vocabulary refresh} subcommand for Picocli. */
        public Refresh() {}

        @Override
        @SuppressWarnings("resource") // writers come from the command line, which owns them
        public Integer call() {
            WorkspaceConfig config = PickleFlowCli.loadConfig(spec, false, false);
            WorkspaceIndex index = new WorkspaceIndex(config);
            PrintWriter out = PickleFlowCli.out(spec);
            PrintWriter err = PickleFlowCli.err(spec);

            List<WorkspaceIndex.ProducerResult> results = index.runProducers(producerName, err);
            int exitCode = CommandLine.ExitCode.OK;
            for (WorkspaceIndex.ProducerResult result : results) {
                out.println(result.name() + ": exit " + result.exitCode());
                if (result.exitCode() != 0) {
                    exitCode = CommandLine.ExitCode.SOFTWARE;
                }
            }
            WorkspaceIndex.Snapshot snapshot = index.snapshot();
            out.println("Loaded " + snapshot.vocabularySources().size() + " vocabulary file(s): "
                    + snapshot.vocabulary().stepTypes().size() + " step(s), "
                    + snapshot.vocabulary().tagTypes().size() + " tag(s).");
            return exitCode;
        }
    }

    /** Checks vocabulary JSON files for problems. */
    @Command(
            name = "check",
            mixinStandardHelpOptions = true,
            description = "Report vocabulary problems (duplicates, invalid entries, unreadable JSON)."
    )
    public static final class Check implements Callable<Integer> {

        @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
        @Option(
                names = "--format",
                defaultValue = "TEXT",
                description = "Output format: text or json (default: text)."
        )
        private Format format = Format.TEXT;

        @Spec
        private @Nullable CommandSpec spec;

        /** Creates the {@code vocabulary check} subcommand for Picocli. */
        public Check() {}

        @Override
        @SuppressWarnings("resource") // writers come from the command line, which owns them
        public Integer call() {
            WorkspaceConfig config = PickleFlowCli.loadConfig(spec, false, false);
            WorkspaceIndex index = new WorkspaceIndex(config);
            WorkspaceIndex.Snapshot snapshot = index.snapshot();
            PrintWriter out = PickleFlowCli.out(spec);

            List<VocabularyProblem> problems = snapshot.problems();
            if (format == Format.JSON) {
                List<Map<String, Object>> items = problems.stream().map(problem -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("code", problem.code().name());
                    item.put("path", problem.path());
                    item.put("message", problem.message());
                    return item;
                }).toList();
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("valid", problems.isEmpty());
                report.put("sources", snapshot.vocabularySources().stream().map(index::relativize).toList());
                report.put("problemCount", problems.size());
                report.put("problems", items);
                out.println(JsonCodec.toJson(report));
            } else if (problems.isEmpty()) {
                out.println("Checked " + snapshot.vocabularySources().size()
                        + " vocabulary file(s): 0 problems.");
            } else {
                for (VocabularyProblem problem : problems) {
                    out.println(problem.path() + ": " + problem.code().name() + ": " + problem.message());
                }
            }
            return problems.isEmpty() ? CommandLine.ExitCode.OK : CommandLine.ExitCode.SOFTWARE;
        }
    }
}
