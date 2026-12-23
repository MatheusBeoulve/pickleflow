package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.ProducerBindings;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryText;
import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.interchange.bindings.Bindings;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The scenarios changed lines can change the outcome of, from what the workspace knows without a host language: a
 * changed feature file line affects its scenario, or every scenario of the rule or feature whose header it is in; a
 * changed line of a producer's source affects what the declaration owning it applies to. A declaration owns the lines
 * from where it is declared to the next declaration of the same file; the lines before a file's first declaration,
 * such as its imports, affect them all. A step definition affects the scenarios it runs a step of, or is a candidate
 * of an ambiguous one in; a tag type, the scenarios carrying its tag; a binding, the scenarios it applies to.
 */
final class AffectedScenarios {

    /** How many reasons are given for one scenario at most. */
    private static final int MAX_REASONS = 5;

    private AffectedScenarios() {}

    /** Changed lines of a workspace file; no lines for the whole file. */
    private record Change(String path, List<WorkspaceScenarios.Lines> lines) {}

    /**
     * Something declared in a producer's source, with what it applies to.
     *
     * @param kind    what it is: {@code step}, {@code tag}, {@code parameterType}, {@code converter}, or a binding's
     *                kind
     * @param id      its id
     * @param path    its file, relative to the workspace
     * @param line    where it is declared
     * @param affects which scenarios it applies to
     */
    private record Declaration(String kind, String id, String path, int line,
                               Predicate<WorkspaceScenarios.Scenario> affects) {}

    /** Why a scenario is affected. */
    private record Reason(String kind, String id, String path, int line) {

        Map<String, Object> write() {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", kind);
            if (!id.isEmpty()) {
                item.put("id", id);
            }
            item.put("file", path);
            item.put("line", line);
            return item;
        }
    }

    /**
     * @param index     the workspace
     * @param snapshot  what it knows
     * @param arguments {@code changes}: each a {@code path} and the {@code lines} changed in it
     * @return the scenarios affected, why, a query selecting them, and the changes nothing was found to own
     * @throws IOException if a feature file cannot be read
     */
    static Map<String, Object> call(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                    Map<String, @Nullable Object> arguments) throws IOException {
        List<Change> changes = changes(index, arguments.get("changes"));
        List<WorkspaceScenarios.Scenario> scenarios = WorkspaceScenarios.of(index, snapshot, null);
        IdentityHashMap<WorkspaceScenarios.Scenario, Set<Reason>> affected = new IdentityHashMap<>();
        List<Map<String, Object>> owners = new ArrayList<>();
        List<Map<String, Object>> unmapped = new ArrayList<>();
        Map<String, List<Declaration>> declarations = declarations(snapshot);

        for (Change change : changes) {
            List<WorkspaceScenarios.Scenario> inFile = scenarios.stream()
                    .filter(scenario -> scenario.path().equals(change.path())).toList();
            List<Declaration> declared = declarations.getOrDefault(change.path(), List.of());
            if (!inFile.isEmpty()) {
                featureChange(change, inFile, affected);
            } else if (!declared.isEmpty()) {
                for (Declaration declaration : owning(change, declared)) {
                    Reason reason = new Reason(declaration.kind(), declaration.id(), declaration.path(),
                            declaration.line());
                    int count = 0;
                    for (WorkspaceScenarios.Scenario scenario : scenarios) {
                        if (declaration.affects().test(scenario)) {
                            affected.computeIfAbsent(scenario, key -> new LinkedHashSet<>()).add(reason);
                            count++;
                        }
                    }
                    Map<String, Object> owner = new LinkedHashMap<>(reason.write());
                    owner.put("scenarioCount", count);
                    owners.add(owner);
                }
            } else {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("path", change.path());
                if (!change.lines().isEmpty()) {
                    item.put("lines", change.lines().stream()
                            .map(lines -> Map.of("start", lines.start(), "end", lines.end())).toList());
                }
                unmapped.add(item);
            }
        }

        List<WorkspaceScenarios.Scenario> ordered = scenarios.stream().filter(affected::containsKey).toList();
        List<Map<String, Object>> written = new ArrayList<>();
        for (WorkspaceScenarios.Scenario scenario : ordered) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", scenario.path());
            item.put("name", scenario.explanation().name());
            item.put("line", scenario.line());
            List<Reason> reasons = List.copyOf(Objects.requireNonNull(affected.get(scenario)));
            item.put("because", reasons.stream().limit(MAX_REASONS).map(Reason::write).toList());
            if (reasons.size() > MAX_REASONS) {
                item.put("moreReasons", reasons.size() - MAX_REASONS);
            }
            written.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", ordered.size());
        result.put("of", scenarios.size());
        result.put("scenarios", written);
        if (!ordered.isEmpty()) {
            result.put("query", ordered.size() == scenarios.size() ? "" : query(ordered, scenarios));
        }
        result.put("attributedTo", owners);
        result.put("unmapped", unmapped);
        return result;
    }

    /**
     * A feature file's changed lines: one in a scenario affects it; one in a rule's own lines, every scenario of the
     * rule; any other, such as the feature's tags or Background, every scenario of the file, but a blank line or a
     * comment after the file's header, which change nothing.
     */
    private static void featureChange(Change change, List<WorkspaceScenarios.Scenario> inFile,
                                      IdentityHashMap<WorkspaceScenarios.Scenario, Set<Reason>> affected) {
        if (change.lines().isEmpty()) {
            inFile.forEach(scenario -> reason(affected, scenario, "feature", scenario.feature().start()));
            return;
        }
        List<String> text = inFile.getFirst().tree().text().lines().toList();
        int featureStart = inFile.getFirst().feature().start();
        for (WorkspaceScenarios.Lines lines : change.lines()) {
            // a line past the file's end has nothing in it, and stopping there keeps the count from overflowing
            int last = Math.min(lines.end(), text.size());
            for (int line = lines.start(); line <= last; line++) {
                int at = line;
                List<WorkspaceScenarios.Scenario> owning = inFile.stream()
                        .filter(scenario -> scenario.lines().contains(at)).toList();
                if (!owning.isEmpty()) {
                    owning.forEach(scenario -> reason(affected, scenario, "scenario", scenario.lines().start()));
                    continue;
                }
                String content = line - 1 < text.size() ? text.get(line - 1).strip() : "";
                if (content.isEmpty() || (content.startsWith("#") && line > featureStart)) {
                    continue;
                }
                List<WorkspaceScenarios.Scenario> inRule = inFile.stream()
                        .filter(scenario -> scenario.rule() != null
                                && Objects.requireNonNull(scenario.rule()).contains(at)).toList();
                if (!inRule.isEmpty()) {
                    inRule.forEach(scenario -> reason(affected, scenario, "rule",
                            Objects.requireNonNull(scenario.rule()).start()));
                } else {
                    inFile.forEach(scenario -> reason(affected, scenario, "feature", featureStart));
                }
            }
        }
    }

    private static void reason(IdentityHashMap<WorkspaceScenarios.Scenario, Set<Reason>> affected,
                               WorkspaceScenarios.Scenario scenario, String kind, int line) {
        affected.computeIfAbsent(scenario, key -> new LinkedHashSet<>())
                .add(new Reason(kind, "", scenario.path(), line));
    }

    /** The declarations owning a change's lines: all of the file's for its header or the whole file. */
    private static List<Declaration> owning(Change change, List<Declaration> declared) {
        if (change.lines().isEmpty()) {
            return declared;
        }
        Set<Declaration> owning = new LinkedHashSet<>();
        int first = declared.getFirst().line();
        for (WorkspaceScenarios.Lines lines : change.lines()) {
            if (lines.start() < first) {
                return declared;
            }
            for (Declaration declaration : declared) {
                int from = declaration.line();
                // declarations of one line, such as two annotations on one method, own its lines together
                int next = declared.stream().mapToInt(Declaration::line).filter(line -> line > from).min()
                        .orElse(Integer.MAX_VALUE);
                if (lines.overlaps(new WorkspaceScenarios.Lines(from, next - 1))) {
                    owning.add(declaration);
                }
            }
        }
        return List.copyOf(owning);
    }

    /** What the producers declare, by file, in line order. */
    private static Map<String, List<Declaration>> declarations(WorkspaceIndex.Snapshot snapshot) {
        List<Declaration> all = new ArrayList<>();
        for (StepType stepType : snapshot.vocabulary().stepTypes()) {
            SourceLocation source = stepType.source();
            if (source != null && source.at().line() > 0) {
                all.add(new Declaration("step", stepType.id(), source.uri(), source.at().line(),
                        scenario -> runs(scenario, Set.of(stepType.id()))));
            }
        }
        GherkinVocabulary vocabulary = snapshot.vocabulary();
        for (ParameterTypeSchema parameterType : vocabulary.parameterTypes()) {
            SourceLocation source = parameterType.source();
            if (source != null && source.at().line() > 0) {
                Set<String> using = using(vocabulary, parameterType.placeholder());
                all.add(new Declaration("parameterType", parameterType.placeholder(), source.uri(),
                        source.at().line(), scenario -> runs(scenario, using)
                        && meant(vocabulary, parameterType, scenario.path())));
            }
        }
        for (GherkinVocabulary.Converter converter : vocabulary.converters()) {
            SourceLocation source = converter.source();
            if (source != null && source.at().line() > 0) {
                Set<String> served = Set.copyOf(converter.steps());
                all.add(new Declaration("converter", converter.type(), source.uri(), source.at().line(),
                        scenario -> runs(scenario, served)));
            }
        }
        for (TagType tagType : snapshot.vocabulary().tagTypes()) {
            SourceLocation source = tagType.source();
            if (source != null && source.at().line() > 0) {
                QueryExpression carries = query(QueryText.tagQuery(tagType, Map.of()));
                all.add(new Declaration("tag", tagType.name(), source.uri(), source.at().line(),
                        scenario -> carries == null || scenario.explanation().targets().scenario().stream()
                                .anyMatch(carries::matches)));
            }
        }
        for (ProducerBindings document : snapshot.bindings()) {
            for (Bindings.Binding binding : document.bindings()) {
                Bindings.Source source = binding.source();
                if (source != null && source.line() > 0) {
                    all.add(new Declaration(binding.kind().name().toLowerCase(Locale.ROOT), binding.id(), source.uri(),
                            source.line(), scenario -> snapshot.applies(document, scenario.path())
                            && BindingMatch.of(binding, scenario.explanation().targets(), scenario.path()).applies()));
                }
            }
        }
        Map<String, List<Declaration>> byFile = new LinkedHashMap<>();
        all.sort(Comparator.comparing(Declaration::path).thenComparingInt(Declaration::line));
        for (Declaration declaration : all) {
            byFile.computeIfAbsent(declaration.path(), key -> new ArrayList<>()).add(declaration);
        }
        return byFile;
    }

    /** Whether {@code parameterType} is the one its placeholder names in the feature file at {@code path}. */
    private static boolean meant(GherkinVocabulary vocabulary, ParameterTypeSchema parameterType, String path) {
        return vocabulary.forFeature(FeatureDirectories.directoryOf(path)).parameterTypes().contains(parameterType);
    }

    /** The ids of the step definitions whose patterns take the parameter type written {@code placeholder}. */
    private static Set<String> using(GherkinVocabulary vocabulary, String placeholder) {
        Set<String> ids = new HashSet<>();
        // what a pattern captures is told by placeholders alone, whichever parameter type each names
        List<ParameterTypeSchema> parameterTypes = vocabulary.forFeature(null).parameterTypes();
        for (StepType stepType : vocabulary.stepTypes()) {
            try {
                if (StepMatcher.captures(stepType, parameterTypes).contains(placeholder)) {
                    ids.add(stepType.id());
                }
            } catch (IllegalArgumentException e) {
                // a pattern that does not compile matches no step
            }
        }
        return ids;
    }

    /** Whether a step of the scenario runs with one of the definitions, or names one as an ambiguous candidate. */
    private static boolean runs(WorkspaceScenarios.Scenario scenario, Set<String> ids) {
        if (ids.isEmpty()) {
            return false;
        }
        for (ScenarioExplanation.Step step : scenario.explanation().steps()) {
            StepMatcher.Match match = step.match();
            if (match != null && ids.contains(match.stepType().id())) {
                return true;
            }
            if (step.diagnostics().stream().anyMatch(diagnostic -> diagnostic.list("definitions").stream()
                    .anyMatch(ids::contains))) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable QueryExpression query(String text) {
        try {
            return Queries.parse(text);
        } catch (QuerySyntaxException e) {
            return null; // a tag no query names is taken to be anywhere
        }
    }

    /**
     * A PickleFlow query selecting at least the affected scenarios, for a runner: by file name, and by scenario name
     * when not all of a file's are affected. Names match as substrings, and an outline's up to its first
     * {@code <placeholder>}, so it may select more.
     */
    private static String query(List<WorkspaceScenarios.Scenario> affected, List<WorkspaceScenarios.Scenario> all) {
        Map<String, List<WorkspaceScenarios.Scenario>> byFile = new LinkedHashMap<>();
        affected.forEach(scenario -> byFile.computeIfAbsent(scenario.path(), key -> new ArrayList<>()).add(scenario));
        List<String> parts = new ArrayList<>();
        byFile.forEach((path, scenarios) -> {
            String file = "file:" + QueryText.quoted(path.substring(path.lastIndexOf('/') + 1));
            long inFile = all.stream().filter(scenario -> scenario.path().equals(path)).count();
            Set<String> names = new LinkedHashSet<>();
            for (WorkspaceScenarios.Scenario scenario : scenarios) {
                String name = scenario.explanation().name();
                int placeholder = name.indexOf('<');
                names.add((placeholder < 0 ? name : name.substring(0, placeholder)).strip());
            }
            if (scenarios.size() == inFile || names.contains("")) {
                parts.add(file);
            } else {
                parts.add(file + " and " + QueryText.parenthesize(String.join(" or ",
                        names.stream().map(name -> "scenario:" + QueryText.quoted(name)).toList())));
            }
        });
        return parts.size() == 1 ? parts.getFirst()
                : String.join(" or ", parts.stream().map(QueryText::parenthesize).toList());
    }

    /** The changes asked about, each path relative to the workspace. */
    private static List<Change> changes(WorkspaceIndex index, @Nullable Object data) {
        if (!(data instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("Provide 'changes': each a path and, optionally, the lines changed");
        }
        List<Change> changes = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> change) || !(change.get("path") instanceof String path) || path.isBlank()) {
                throw new IllegalArgumentException("Each change needs a 'path'");
            }
            List<WorkspaceScenarios.Lines> lines = new ArrayList<>();
            if (change.get("lines") instanceof List<?> ranges) {
                for (Object range : ranges) {
                    lines.add(lines(range));
                }
            }
            changes.add(new Change(index.relativize(index.resolveWorkspacePath(path)), lines));
        }
        return changes;
    }

    private static WorkspaceScenarios.Lines lines(@Nullable Object range) {
        if (range instanceof Number line) {
            int number = lineNumber(line, range);
            return new WorkspaceScenarios.Lines(number, number);
        }
        if (range instanceof Map<?, ?> map && map.get("start") instanceof Number start) {
            int first = lineNumber(start, map);
            int end = map.get("end") instanceof Number last ? lineNumber(last, map) : first;
            if (end < first) {
                throw new IllegalArgumentException("Lines run from 'start' to 'end', 1-based: " + map);
            }
            return new WorkspaceScenarios.Lines(first, end);
        }
        throw new IllegalArgumentException("A line is a number or {start, end}: " + range);
    }

    /** @return {@code number} as a line number: a whole number from 1 */
    private static int lineNumber(Number number, Object range) {
        double value = number.doubleValue();
        if (value < 1 || value > Integer.MAX_VALUE || value != Math.rint(value)) {
            throw new IllegalArgumentException("A line is a whole number from 1: " + range);
        }
        return (int) value;
    }
}
