package io.pickleflow.gherkin.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable representation of a Background section in a Gherkin feature or rule.
 *
 * <p>A background defines steps executed before each scenario in its enclosing container.</p>
 *
 * @param name        background title (defaults to empty string)
 * @param description background description (defaults to empty string)
 * @param steps       unmodifiable list of {@link StepNode} steps
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @since 1.0.0
 */
public record Background(
        String name,
        String description,
        List<StepNode> steps,
        int line,
        int column
) implements Located {

    public Background {
        name = name != null ? name : "";
        description = description != null ? description : "";
        steps = steps != null ? List.copyOf(steps) : List.of();
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs a background with line number defaulted to {@code 1}.
     *
     * @param name        background name
     * @param description background description
     * @param steps       list of background steps
     */
    public Background(String name, String description, List<StepNode> steps) {
        this(name, description, steps, 1, 0);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Background} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this background's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .name(name)
                .description(description)
                .steps(steps)
                .line(line)
                .column(column);
    }

    /**
     * Fluent builder for constructing {@link Background} instances.
     */
    public static final class Builder {

        private String name = "";
        private String description = "";
        private final List<StepNode> steps = new ArrayList<>();
        private int line = 1;
        private int column;

        private Builder() {}

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder steps(List<StepNode> steps) {
            this.steps.clear();
            if (steps != null) {
                steps.stream().filter(Objects::nonNull).forEach(this.steps::add);
            }
            return this;
        }

        public Builder addStep(StepNode step) {
            if (step != null) {
                this.steps.add(step);
            }
            return this;
        }

        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /**
         * @param column the 1-based column of the keyword, or {@code 0} if unknown
         * @return this builder
         */
        public Builder column(int column) {
            this.column = column;
            return this;
        }

        public Background build() {
            return new Background(name, description, steps, line, column);
        }
    }
}
