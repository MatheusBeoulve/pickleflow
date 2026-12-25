package io.github.pickleflow.interchange.events;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A value of the data a run carries beyond its own shape, as JSON carries it: what a {@link PlanPolicy} declares of
 * itself and what a {@link Published} event tells. There is no null: what has no value is left out.
 *
 * @since 0.1.0
 */
public sealed interface Value permits Value.Text, Value.Decimal, Value.Flag, Value.Items, Value.Fields {

    /**
     * A text.
     *
     * @param value the text
     * @since 0.1.0
     */
    record Text(String value) implements Value {

        /**
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Text {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A number.
     *
     * @param value the number
     * @since 0.1.0
     */
    record Decimal(BigDecimal value) implements Value {

        /**
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Decimal {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A boolean.
     *
     * @param value the boolean
     * @since 0.1.0
     */
    record Flag(boolean value) implements Value {
    }

    /**
     * Values in order.
     *
     * @param values the values
     * @since 0.1.0
     */
    record Items(List<Value> values) implements Value {

        /**
         * @throws NullPointerException if {@code values} or one of them is {@code null}
         */
        public Items {
            values = List.copyOf(values);
        }
    }

    /**
     * Named values, in the order given.
     *
     * @param values the values, by name
     * @since 0.1.0
     */
    record Fields(Map<String, Value> values) implements Value {

        /**
         * @throws NullPointerException     if {@code values}, a name or a value is {@code null}
         * @throws IllegalArgumentException if a name is blank
         */
        public Fields {
            values = Fields.copy(values);
        }

        /**
         * @param values named values
         * @return an unmodifiable copy keeping their order
         * @throws NullPointerException     if {@code values}, a name or a value is {@code null}
         * @throws IllegalArgumentException if a name is blank
         */
        static Map<String, Value> copy(Map<String, Value> values) {
            Map<String, Value> copy = new LinkedHashMap<>();
            values.forEach((name, value) -> {
                Objects.requireNonNull(name, "name");
                if (name.isBlank()) {
                    throw new IllegalArgumentException("a value needs a name");
                }
                copy.put(name, Objects.requireNonNull(value, () -> "value of " + name));
            });
            return Collections.unmodifiableMap(copy);
        }
    }
}
