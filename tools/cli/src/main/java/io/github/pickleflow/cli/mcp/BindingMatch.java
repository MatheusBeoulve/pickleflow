package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.gherkin.model.step.FeatureDirectories;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.interchange.bindings.Bindings;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Whether a producer's binding applies to a scenario: its tag is one the scenario carries, its {@code where} selects
 * it at the binding's scope, and one of its feature directories holds the scenario's file.
 *
 * <p>A feature directory is relative to a features root, which the CLI does not know, so it holds the file when it
 * ends the file's directory; when the file is not known, or a directory is the root itself, the binding cannot be
 * told apart and is taken to apply, not {@link #placed}.</p>
 *
 * @param applies      whether it applies
 * @param placed       whether its feature directories are known to hold the file; {@code false} when that is taken
 * @param invalidQuery its tag or {@code where} query and why it does not parse, as such a query stops the run rather
 *                     than leaving the binding out; {@code null} when both parse
 */
record BindingMatch(boolean applies, boolean placed, @Nullable String invalidQuery) {

    private static final BindingMatch NONE = new BindingMatch(false, true, null);

    /**
     * @param binding a binding
     * @param targets the scenario, its rule and its feature, as queries see them
     * @param path    the scenario's file, relative to the workspace; {@code null} when not known
     * @return whether it applies
     */
    static BindingMatch of(Bindings.Binding binding, ScenarioExplanation.Targets targets, @Nullable String path) {
        String directory = path == null ? null : FeatureDirectories.directoryOf(path);
        List<String> featureDirectories = binding.featureDirectories();
        if (!FeatureDirectories.holds(featureDirectories, directory)) {
            return NONE;
        }
        boolean placed = featureDirectories.isEmpty()
                || (directory != null && FeatureDirectories.places(featureDirectories, directory));
        String invalid = null;
        if (!binding.tag().isEmpty()) {
            Selection tagged = selects("@" + binding.tag(), targets.scenario());
            if (!tagged.selects()) {
                return NONE;
            }
            invalid = tagged.invalid();
        }
        if (!binding.where().isEmpty()) {
            Selection where = selects(binding.where(), filtered(binding, targets));
            if (!where.selects()) {
                return NONE;
            }
            invalid = invalid != null ? invalid : where.invalid();
        }
        return new BindingMatch(true, placed, invalid);
    }

    /** Whether a query selects, and why it does not parse when it does not. */
    private record Selection(boolean selects, @Nullable String invalid) {}

    /**
     * What a binding's {@code where} is evaluated against: a {@code feature} or {@code rule} around's, the feature or
     * the rule it wraps; a {@code run} around's, nothing, as it wraps the whole run; and any other's, the scenario.
     */
    private static @Nullable List<QueryTarget> filtered(Bindings.Binding binding,
                                                        ScenarioExplanation.Targets targets) {
        if (binding.kind() != Bindings.Kind.AROUND) {
            return targets.scenario();
        }
        return switch (binding.scope()) {
            case "run" -> List.of();
            case "feature" -> List.of(targets.feature());
            case "rule" -> {
                QueryTarget rule = targets.rule();
                yield rule == null ? null : List.of(rule);
            }
            default -> targets.scenario();
        };
    }

    /**
     * Whether {@code query} selects any of {@code targets}: all when there is none to evaluate, none when
     * {@code targets} is {@code null}; a query that does not parse selects.
     */
    private static Selection selects(String query, @Nullable List<QueryTarget> targets) {
        if (targets == null) {
            return new Selection(false, null);
        }
        QueryExpression expression;
        try {
            expression = Queries.parse(query);
        } catch (QuerySyntaxException e) {
            return new Selection(true, query + ": " + e.getMessage());
        }
        return new Selection(targets.isEmpty() || targets.stream().anyMatch(expression::matches), null);
    }
}
