package io.github.pickleflow.cli;

import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QueryExpressions;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.tag.TagSyntax;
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
 * Evaluates a PickleFlow Query Language expression across workspace {@code .feature} files.
 */
@Command(
        name = "query",
        mixinStandardHelpOptions = true,
        description = "List scenarios matching a PickleFlow Query Language expression."
)
public final class QueryCommand implements Callable<Integer> {

    /** Output format for query results. */
    public enum Format {
        /** Human-readable lines. */
        TEXT,
        /** Machine-readable JSON payload. */
        JSON
    }

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
    @Option(
            names = "--format",
            defaultValue = "TEXT",
            description = "Output format: text or json (default: text)."
    )
    private Format format = Format.TEXT;

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal", "FieldCanBeLocal"}) // populated reflectively by Picocli
    @Parameters(index = "0", paramLabel = "<expression>", description = "PickleFlow Query Language expression.")
    private String expression = "";

    @SuppressWarnings({"FieldCanBeFinal", "FieldMayBeFinal"}) // populated reflectively by Picocli
    @Parameters(index = "1..*", arity = "0..*", paramLabel = "<path>",
            description = "Optional feature files or directories to search.")
    private List<String> paths = List.of();

    @Spec
    private @Nullable CommandSpec spec;

    /** Creates the {@code query} subcommand for Picocli. */
    public QueryCommand() {}

    @Override
    @SuppressWarnings("resource") // writers come from the command line, which owns them
    public Integer call() throws IOException {
        PrintWriter out = PickleFlowCli.out(spec);
        PrintWriter err = PickleFlowCli.err(spec);

        WorkspaceConfig config = PickleFlowCli.loadConfig(spec, false, false);
        WorkspaceIndex index = new WorkspaceIndex(config);
        WorkspaceIndex.Snapshot snapshot = index.snapshot();
        GherkinLanguage language = snapshot.language();
        QueryExpression query;
        try {
            query = QueryExpressions.withTagAliases(Queries.parse(expression), language.tagTypes());
        } catch (QuerySyntaxException e) {
            err.println("Invalid query: " + e.getMessage());
            return CommandLine.ExitCode.USAGE;
        }
        List<Path> files = index.discoverFeatureFiles(paths);

        List<Map<String, @Nullable Object>> matches = new ArrayList<>();
        List<Map<String, Object>> parseErrors = new ArrayList<>();

        for (Path file : files) {
            String rel = index.relativize(file);
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = snapshot.language(rel).parse(text);
            List<Feature> features;
            try {
                features = GherkinParser.features(tree, file.toUri());
            } catch (GherkinSyntaxException e) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("file", rel);
                error.put("message", e.getMessage());
                parseErrors.add(error);
                if (format == Format.TEXT) {
                    err.println(rel + ": syntax error: " + error.get("message"));
                }
                continue;
            }
            for (Feature feature : features) {
                for (ModelQueryTarget target : ModelQueryTarget.scenariosOf(feature)) {
                    if (query.matches(target)) {
                        Scenario scenario = target.scenario().orElseThrow();
                        List<String> tags = target.tags().stream().map(TagSyntax::print).toList();
                        if (format == Format.TEXT) {
                            String rulePart = target.rule().map(rule -> rule.name() + " :: ").orElse("");
                            String tagPart = tags.isEmpty() ? "" : "  " + String.join(" ", tags);
                            out.println(rel + ":" + scenario.line() + "  "
                                    + feature.name() + " :: " + rulePart + scenario.name() + tagPart);
                        } else {
                            Map<String, @Nullable Object> match = new LinkedHashMap<>();
                            match.put("file", rel);
                            match.put("feature", feature.name());
                            match.put("rule", target.rule().map(Rule::name).orElse(null));
                            match.put("scenario", scenario.name());
                            match.put("line", scenario.line());
                            match.put("tags", tags);
                            matches.add(match);
                        }
                    }
                }
            }
        }

        if (format == Format.JSON) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", expression);
            payload.put("count", matches.size());
            payload.put("matches", matches);
            if (!parseErrors.isEmpty()) {
                payload.put("parseErrors", parseErrors);
            }
            out.println(JsonCodec.toJson(payload));
        }
        return parseErrors.isEmpty() ? CommandLine.ExitCode.OK : CommandLine.ExitCode.SOFTWARE;
    }
}
