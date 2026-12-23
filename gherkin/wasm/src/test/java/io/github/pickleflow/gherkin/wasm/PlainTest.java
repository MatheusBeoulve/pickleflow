package io.github.pickleflow.gherkin.wasm;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlainTest {

    @Test
    void anObjectKeepsTheOrderItsPropertiesArePutIn() {
        Map<String, Object> object = Plain.object();
        object.put("z", 1);
        object.put("a", 2);
        object.put("m", 3);

        assertThat(object.keySet()).containsExactly("z", "a", "m");
    }

    @Test
    void readsPropertiesOfTheirType() {
        Map<String, Object> object = Map.of("name", "cart", "count", 3, "on", true);

        assertThat(Plain.getString(object, "name")).isEqualTo("cart");
        assertThat(Plain.requireString(object, "name")).isEqualTo("cart");
        assertThat(Plain.getInt(object, "count")).isEqualTo(3);
        assertThat(Plain.requireInt(object, "count")).isEqualTo(3);
        assertThat(Plain.getBoolean(object, "on", false)).isTrue();
    }

    @Test
    void aMissingPropertyIsNullOrItsDefaultUnlessRequired() {
        Map<String, Object> object = Map.of();

        assertThat(Plain.getString(object, "name")).isNull();
        assertThat(Plain.getInt(object, "count")).isNull();
        assertThat(Plain.getBoolean(object, "on", true)).isTrue();
        assertThat(Plain.getObject(object, "doc")).isNull();
        assertThat(Plain.getTable(object, "rows")).isNull();
        assertThat(Plain.property("not an object", "name")).isNull();
        assertThatThrownBy(() -> Plain.requireString(object, "name"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing required string property 'name'");
        assertThatThrownBy(() -> Plain.requireInt(object, "count"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Missing required integer property 'count'");
    }

    @Test
    void aPropertyOfTheWrongTypeSaysWhichAndWhatWasExpected() {
        Map<String, Object> object = Map.of("name", 1, "count", "3", "on", "yes", "doc", List.of());

        assertThatThrownBy(() -> Plain.getString(object, "name")).hasMessage("Expected string for 'name'");
        assertThatThrownBy(() -> Plain.getInt(object, "count")).hasMessage("Expected number for 'count'");
        assertThatThrownBy(() -> Plain.getBoolean(object, "on", false)).hasMessage("Expected boolean for 'on'");
        assertThatThrownBy(() -> Plain.getObject(object, "doc")).hasMessage("Expected object for 'doc'");
    }

    @Test
    void anIntegerIsAWholeNumberInRange() {
        assertThat(Plain.asInt(7)).isEqualTo(7);
        assertThat(Plain.asInt(7.0)).isEqualTo(7);
        assertThat(Plain.asInt(-0.0)).isZero();
        assertThat(Plain.asInt(7.5)).isNull();
        assertThat(Plain.asInt(Double.NaN)).isNull();
        assertThat(Plain.asInt(Double.POSITIVE_INFINITY)).isNull();
        assertThat(Plain.asInt(3_000_000_000L)).isNull();
        assertThatThrownBy(() -> Plain.getInt(Map.of("count", 1.5), "count"))
                .hasMessage("Expected integer for 'count'");
    }

    @Test
    void readsStringListsAndTables() {
        assertThat(Plain.asStringList(List.of("a", "b"), "'cells'")).containsExactly("a", "b");
        assertThat(Plain.getTable(Map.of("rows", List.of(List.of("a", "b"), List.of("c", "d"))), "rows"))
                .containsExactly(List.of("a", "b"), List.of("c", "d"));
    }

    @Test
    void aBadStringListOrTableSaysWhere() {
        assertThatThrownBy(() -> Plain.asStringList("a", "'cells'"))
                .hasMessage("Expected array of strings for 'cells'");
        assertThatThrownBy(() -> Plain.asStringList(Arrays.asList("a", null), "'cells'"))
                .hasMessage("Expected string at 'cells'[1]");
        assertThatThrownBy(() -> Plain.getTable(Map.of("rows", "a"), "rows"))
                .hasMessage("Expected array of rows for 'rows'");
        assertThatThrownBy(() -> Plain.getTable(Map.of("rows", List.of("a")), "rows"))
                .hasMessage("Expected array row at 'rows[0]'");
        assertThatThrownBy(() -> Plain.getTable(Map.of("rows", List.of(List.of("a"), List.of("b", 2))), "rows"))
                .hasMessage("Expected string cell at 'rows[1][1]'");
    }

    @Test
    void aNullValueReadsAsMissing() {
        Map<String, Object> object = new HashMap<>();
        object.put("name", null);

        assertThat(Plain.getString(object, "name")).isNull();
        assertThat(Plain.isObject(object)).isTrue();
        assertThat(Plain.isArray(List.of())).isTrue();
        assertThat(Plain.isObject(null)).isFalse();
    }
}
