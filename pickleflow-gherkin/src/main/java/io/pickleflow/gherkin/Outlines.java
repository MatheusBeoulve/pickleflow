package io.pickleflow.gherkin;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.ExampleRow;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Expands Scenario Outlines into one scenario per row of their Examples: the first step of resolving a scenario's
 * values, before {@code ${...}} placeholders and {@code #{...}} expressions
 * ({@link io.pickleflow.gherkin.api.value.Interpolator}).
 *
 * <p>In each scenario, {@code <column>} is replaced by the row's value in the name, step text, table cells and
 * DocString content, so a column can feed a placeholder key ({@code ${<env>.url}}). A parameter naming no column stays
 * as written. The scenario carries the outline's tags followed by those of its Examples, has no Examples itself, keeps
 * the outline's description and source, and is located at its row (the outline's line when the row's is unknown, as
 * for Examples built in code). Its {@link Scenario#origin() origin} says which outline, Examples and row it comes
 * from.</p>
 *
 * @since 1.0.0
 */
public final class Outlines {

    private Outlines() {}

    /**
     * @param scenario a scenario
     * @return one scenario per Examples row of an outline, in order (none for an outline without rows); the scenario
     *         itself otherwise
     */
    public static List<Scenario> expand(Scenario scenario) {
        if (!scenario.isOutline()) {
            return List.of(scenario);
        }
        List<Scenario> expanded = new ArrayList<>();
        for (Examples examples : scenario.examples()) {
            for (int index = 0; index < examples.rows().size(); index++) {
                Map<String, String> values = row(examples.headers(), examples.rows().get(index));
                expanded.add(expand(scenario, new ExampleRow(scenario, examples, index, values,
                        examples.rowLocation(index))));
            }
        }
        return List.copyOf(expanded);
    }

    /**
     * @param feature a feature
     * @return the feature with each outline, at the top level and in rules, replaced by its expanded scenarios
     */
    public static Feature expand(Feature feature) {
        return feature.toBuilder()
                .scenarios(expandAll(feature.scenarios()))
                .rules(feature.rules().stream()
                        .map(rule -> rule.toBuilder().scenarios(expandAll(rule.scenarios())).build())
                        .toList())
                .build();
    }

    /**
     * @param text   a text
     * @param values the values of the row, by column
     * @return the text with each {@code <column>} replaced by its value
     */
    public static String substitute(String text, Map<String, String> values) {
        if (text == null || values.isEmpty() || text.indexOf('<') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (OutlineParameter parameter : OutlineParameter.find(text)) {
            String value = values.get(parameter.name());
            out.append(text, at, parameter.offset()).append(value != null ? value : text.substring(parameter.offset(),
                    parameter.end()));
            at = parameter.end();
        }
        return out.append(text, at, text.length()).toString();
    }

    private static List<Scenario> expandAll(List<Scenario> scenarios) {
        List<Scenario> expanded = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            expanded.addAll(expand(scenario));
        }
        return expanded;
    }

    private static Scenario expand(Scenario outline, ExampleRow origin) {
        Map<String, String> row = origin.values();
        List<Tag> tags = new ArrayList<>(outline.tags());
        tags.addAll(origin.examples().tags());
        Scenario.Builder expanded = outline.toBuilder()
                .name(substitute(outline.name(), row))
                .tags(tags)
                .steps(outline.steps().stream().map(step -> step(step, row)).toList())
                .examples(List.of())
                .origin(origin);
        if (origin.location().isKnown()) {
            expanded.line(origin.location().line()).column(origin.location().column());
        }
        return expanded.build();
    }

    private static StepNode step(StepNode step, Map<String, String> row) {
        StepNode.Builder expanded = step.toBuilder().text(substitute(step.text(), row));
        DataTable table = step.dataTable();
        if (table != null) {
            expanded.dataTable(DataTable.of(table.rows().stream()
                    .map(cells -> cells.stream().map(cell -> substitute(cell, row)).toList())
                    .toList()));
        }
        DocString docString = step.docString();
        if (docString != null) {
            expanded.docString(docString.toBuilder().content(substitute(docString.content(), row)).build());
        }
        return expanded.build();
    }

    private static Map<String, String> row(List<String> headers, List<String> cells) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < headers.size() && i < cells.size(); i++) {
            values.put(headers.get(i), cells.get(i));
        }
        return values;
    }
}
