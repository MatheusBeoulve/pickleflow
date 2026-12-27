package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable representation of a Background section in a Gherkin feature or rule.
 *
 * <p>A background defines steps executed before each scenario in its enclosing container.</p>
 *
 * @param name        background title (defaults to empty string)
 * @param description the description lines under its header as Gherkin keeps them: as written, indentation
 *                    included, from its first text line to its last (defaults to empty string)
 * @param steps       unmodifiable list of {@link StepNode} steps
 * @param line        1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @param rawKeyword  its keyword as written, such as {@code Contexto}, or {@code null} when not known
 * @since 0.1.0
 */
public record Background(
        String name,
        String description,
        List<StepNode> steps,
        int line,
        int column,
        @Nullable String rawKeyword
) implements Located {

    /**
     * Fills what is missing: a {@code null} name, description or step list becomes empty, a line below 1 becomes 1 and
     * a negative column 0.
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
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
     * A background whose keyword as written is not known.
     *
     * @param name see the component
     * @param description see the component
     * @param steps see the component
     * @param line see the component
     * @param column see the component
     */
    public Background(
            String name,
            String description,
            List<StepNode> steps,
            int line,
            int column) {
        this(name, description, steps, line, column, null);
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
                .column(column)
                .rawKeyword(rawKeyword);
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
        private @Nullable String rawKeyword;

        private Builder() {}

        /**
         * @param name the background's name, empty for none
         * @return this builder
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * @param description the description lines under the header
         * @return this builder
         */
        public Builder description(String description) {
            this.description = description;
            return this;
        }

        /**
         * @param steps the steps, replacing any given before; {@code null} ones are left out
         * @return this builder
         */
        public Builder steps(@Nullable List<? extends @Nullable StepNode> steps) {
            this.steps.clear();
            if (steps != null) {
                for (StepNode step : steps) {
                    if (step != null) {
                        this.steps.add(step);
                    }
                }
            }
            return this;
        }

        /**
         * @param step a step to add after the others; {@code null} adds nothing
         * @return this builder
         */
        public Builder addStep(@Nullable StepNode step) {
            if (step != null) {
                this.steps.add(step);
            }
            return this;
        }

        /**
         * @param line the 1-based line of the header
         * @return this builder
         */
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

        /**
         * @param rawKeyword the keyword as written, such as {@code Contexto}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /** @return the background */
        public Background build() {
            return new Background(name, description, steps, line, column, rawKeyword);
        }
    }
}
