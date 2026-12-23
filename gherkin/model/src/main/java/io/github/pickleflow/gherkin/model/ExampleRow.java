package io.github.pickleflow.gherkin.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Where a scenario expanded from a Scenario Outline comes from: one row of one of its
 * Examples, so that reports can say "row 2 of Examples: Members of Discount for &lt;kind&gt;".
 *
 * @param outline  the Scenario Outline, as written
 * @param examples the Examples holding the row
 * @param index    the 0-based index of the row among the Examples' rows
 * @param values   the row's values by column, in column order
 * @param location where the row was read from, or {@link Location#UNKNOWN}
 * @since 0.1.0
 */
public record ExampleRow(Scenario outline, Examples examples, int index, Map<String, String> values, Location location) {

    /**
     * @throws IllegalArgumentException if {@code index} is not a row of {@code examples}
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public ExampleRow {
        Objects.requireNonNull(outline, "outline");
        Objects.requireNonNull(examples, "examples");
        if (index < 0 || index >= examples.rows().size()) {
            throw new IllegalArgumentException("Row " + index + " is not one of the " + examples.rows().size()
                    + " rows of the Examples");
        }
        values = values != null ? Collections.unmodifiableMap(new LinkedHashMap<>(values)) : Map.of();
        if (location == null) {
            location = Location.UNKNOWN;
        }
    }

    /**
     * @return the 1-based number of the row among the Examples' rows
     */
    public int number() {
        return index + 1;
    }
}
