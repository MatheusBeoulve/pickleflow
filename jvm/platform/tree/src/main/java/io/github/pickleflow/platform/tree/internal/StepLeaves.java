package io.github.pickleflow.platform.tree.internal;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.StepProblems;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.tree.BuildProblem;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The leaves of a scenario's steps: each runs the step definition its text matches, with what it captured and its
 * table or DocString, and one no definition matches is pending, with why.
 */
final class StepLeaves {

    private final Definitions definitions;
    private final FileBuild file;
    private final Map<String, StepDefinition> byId;
    private final String path;
    private final String featurePackage;
    private final boolean checked;
    private final Set<Class<?>> glue;
    private final List<BuildProblem> errors;
    private final List<BuildProblem> warnings;
    private final BindingResolver bindings;

    StepLeaves(Definitions definitions, FileBuild file) {
        this.definitions = definitions;
        this.file = file;
        this.byId = definitions.byId;
        this.path = file.path;
        this.featurePackage = file.featurePackage;
        this.checked = file.checked;
        this.glue = file.glue;
        this.errors = file.errors;
        this.warnings = file.warnings;
        this.bindings = file.bindings;
    }

    /** Adds the leaves of {@code stepNodes}, run in {@code scenario}, their keywords continuing as Gherkin says. */
    void steps(List<StepNode> stepNodes, boolean background, Scenario scenario, QueryTarget target,
                       List<Tag> tags, List<Around> stepArounds, List<Node> leaves) {
        StepKeyword effective = null;
        for (StepNode step : stepNodes) {
            StepKeyword keyword = step.keyword();
            if (keyword == StepKeyword.GIVEN || keyword == StepKeyword.WHEN || keyword == StepKeyword.THEN) {
                effective = keyword;
            }
            StepKeyword passed = keyword == StepKeyword.AND || keyword == StepKeyword.BUT ? effective
                    : keyword == StepKeyword.STAR ? null : keyword;
            leaves.add(leaf(step, passed, background, scenario, target, tags, stepArounds));
        }
    }

    private Leaf leaf(StepNode step, @Nullable StepKeyword keyword, boolean background, Scenario scenario,
                      QueryTarget target, List<Tag> tags, List<Around> stepArounds) {
        String keywordText = step.rawKeyword() != null ? step.rawKeyword().strip() : step.keyword().getValue();
        String name = keywordText + " " + step.text();
        StepMatcher.Match match = match(step, keyword, target);
        Action action;
        Descriptor.Match matched = null;
        if (match == null) {
            String message = unmatched(step, target, "").message();
            action = lifetime -> {
                throw new PendingException(message);
            };
        } else {
            StepDefinition definition = Objects.requireNonNull(byId.get(match.stepType().id()),
                    match.stepType().id());
            glue.addAll(definition.glue());
            List<@Nullable String> values = new ArrayList<>();
            List<Descriptor.Argument> took = new ArrayList<>();
            for (StepMatcher.Argument argument : match.arguments()) {
                values.add(argument.valueIn(step.text()));
                StepMatcher.Span text = argument.text();
                took.add(text == null ? new Descriptor.Argument(null, -1)
                        : new Descriptor.Argument(step.text().substring(text.offset(), text.end()), text.offset()));
            }
            matched = new Descriptor.Match(definition.location(), took);
            List<@Nullable String> captured = Collections.unmodifiableList(values);
            Object block = definition.type().argument() == StepType.Argument.NONE ? null
                    : block(step, definition);
            action = lifetime -> definition.action().run(lifetime, captured, block);
        }
        String id = file.uniqueId(path + ":" + step.line() + "@" + scenario.line());
        // a step opens no scope: its arounds, selected by its scenario, run in the scenario's lifetime
        Descriptor.Source source = new Descriptor.Source(keywordText, "", List.of(), step.docString(), step.dataTable(),
                background, null);
        return new Leaf(file.descriptor(id, Descriptor.Kind.STEP, name, null, step.line(), step.column(), tags, source,
                matched), List.of(), stepArounds, List.of(), action);
    }

    /**
     * The step definition {@code step} runs: the one its text matches, else, of several, the ones narrowed to its
     * scenario by {@code @Where} or tags over those that apply everywhere, then the one taking what follows the
     * step (a table, a DocString or nothing); {@code null} when none matches or binding fails.
     */
    private StepMatcher.@Nullable Match match(StepNode step, @Nullable StepKeyword keyword, QueryTarget target) {
        StepMatcher matcher = definitions.matcher(featurePackage);
        StepMatcher.Resolution resolution = matcher.resolve(keyword, step.text(), 0, false, applies(target));
        List<StepMatcher.Match> matches = resolution.matches();
        if (matches.isEmpty()) {
            // a checked file had its unmatched steps told of as editors tell them
            if (checked) {
                return null;
            }
            List<StepMatcher.Match> filteredOut = matcher.resolve(keyword, step.text(), 0, false,
                    stepType -> true).matches();
            if (!filteredOut.isEmpty()) {
                Map<String, List<String>> lists = Map.of(
                        "definitions", filteredOut.stream().map(candidate -> candidate.stepType().id()).toList(),
                        "filters", filteredOut.stream().map(candidate -> candidate.stepType().where()).toList());
                warnings.add(BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_FILTERED_OUT, path,
                        step.line(), Problem.STEP_FILTERED_OUT.message(Map.of("text", step.text()), lists)
                                + "; it runs as pending", Map.of("text", step.text()), lists));
            } else {
                warnings.add(unmatched(step, target, "; it runs as pending"));
            }
            return null;
        }
        matches = StepMatcher.specialized(matches, stepType ->
                !Objects.requireNonNull(byId.get(stepType.id())).filter().equals(GlueFilter.NONE));
        StepMatcher.Match match = matches.get(0);
        if (matches.size() > 1) {
            StepType.Argument found = step.dataTable() != null ? StepType.Argument.DATA_TABLE
                    : step.docString() != null ? StepType.Argument.DOC_STRING : StepType.Argument.NONE;
            List<StepMatcher.Match> taking = matches.stream()
                    .filter(candidate -> candidate.stepType().argument() == found
                            || (candidate.stepType().argument() == StepType.Argument.ANY
                            && found != StepType.Argument.NONE))
                    .toList();
            if (taking.size() != 1) {
                List<String> patterns = matches.stream().map(candidate -> candidate.stepType().pattern()).toList();
                errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, Problem.STEP_AMBIGUOUS, path, step.line(),
                        "step '" + step.text() + "' matches more than one step definition: "
                                + String.join(", ", patterns),
                        Map.of("text", step.text()),
                        Map.of("definitions", matches.stream().map(candidate -> candidate.stepType().id())
                                .toList(), "patterns", patterns)));
                return null;
            }
            match = taking.get(0);
        }
        if (resolution.otherKeyword() && keyword != null && !checked) {
            Map<String, String> arguments = StepProblems.keywordMismatch(step.text(), match.stepType(), keyword);
            warnings.add(BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_KEYWORD_MISMATCH, path,
                    step.line(), Problem.STEP_KEYWORD_MISMATCH.message(arguments) + "; it runs with it",
                    arguments, Map.of()));
        }
        return match;
    }

    /** Whether a step definition's {@code @Where} and tags take {@code target}. */
    private Predicate<StepType> applies(QueryTarget target) {
        return stepType -> bindings.matches(Objects.requireNonNull(byId.get(stepType.id())).filter(), target);
    }

    /**
     * Why {@code step} matches no definition, worded and coded as editors word and code it: the first value that
     * the parameter types of a definition it nearly matches reject (naming all of them), or that none matches.
     */
    private BuildProblem unmatched(StepNode step, QueryTarget target, String then) {
        List<StepMatcher.NearMiss> nearMisses =
                definitions.matcher(featurePackage).nearMisses(step.text(), 0, applies(target));
        if (nearMisses.isEmpty()) {
            Map<String, String> arguments = Map.of("text", step.text());
            return BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_UNIMPLEMENTED, path, step.line(),
                    Problem.STEP_UNIMPLEMENTED.message(arguments) + then, arguments, Map.of());
        }
        List<String> rejected = new ArrayList<>();
        StepProblems.Arguments first = null;
        for (StepMatcher.Rejected value : nearMisses.get(0).rejected()) {
            StepProblems.Arguments arguments = StepProblems.invalidValue(step.text(),
                    nearMisses.get(0).stepType(), value);
            rejected.add(arguments.message(Problem.STEP_ARGUMENT_INVALID));
            if (first == null) {
                first = arguments;
            }
        }
        Objects.requireNonNull(first, "a near miss rejects a value");
        return BuildProblem.of(BuildProblem.Kind.WARNING, Problem.STEP_ARGUMENT_INVALID, path, step.line(),
                String.join("; ", rejected) + then, first.texts(), first.lists());
    }

    /** The table or DocString {@code step} passes {@code definition}, or {@code null} when incompatible. */
    private @Nullable Object block(StepNode step, StepDefinition definition) {
        DataTable table = step.dataTable();
        DocString docString = step.docString();
        StepType.Argument argument = definition.type().argument();
        if (table != null && (argument == StepType.Argument.DATA_TABLE || argument == StepType.Argument.ANY)) {
            return table;
        }
        if (docString != null && (argument == StepType.Argument.DOC_STRING
                || argument == StepType.Argument.ANY)) {
            List<String> types = definition.docStringTypes();
            String contentType = docString.contentType() == null ? ""
                    : docString.contentType().strip().toLowerCase(Locale.ROOT);
            if (types != null && !types.contains(contentType)) {
                errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, JvmProblem.DOCSTRING_TYPE_UNCONVERTED, path,
                        step.line(), "step '" + step.text() + "' gives a DocString of type '"
                                + Objects.requireNonNullElse(docString.contentType(), "") + "', which no "
                                + "@DocStringType of its definition converts"));
                return null;
            }
            return docString;
        }
        String expected = switch (argument) {
            case DATA_TABLE -> "table";
            case DOC_STRING -> "docString";
            case NONE -> "none";
            case ANY -> "any";
        };
        errors.add(BuildProblem.of(BuildProblem.Kind.ERROR, Problem.STEP_ARGUMENT_MISMATCH, path, step.line(),
                "step '" + step.text() + "' needs " + (argument == StepType.Argument.DATA_TABLE ? "a table"
                        : argument == StepType.Argument.DOC_STRING ? "a DocString" : "a table or a DocString"),
                Map.of("pattern", definition.type().pattern(), "expected", expected,
                        "found", table != null ? "table" : docString != null ? "docString" : "none"),
                Map.of()));
        return null;
    }
}
