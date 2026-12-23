package io.github.pickleflow.gherkin.model.query;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.PatternSyntaxException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TagObjectFilterTest {

    @Test
    @DisplayName("Combinators simplify around any(), cancel double negation and compare structurally")
    void combinatorAlgebraAndEquality() {
        TagObjectFilter name = TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia");
        TagObjectFilter tier = TagObjectFilter.attribute("tier", TagOperator.LESS_OR_EQUAL, "2");
        TagObjectFilter patternA = TagObjectFilter.attribute("name", TagOperator.MATCHES, "^J.*");
        TagObjectFilter patternB = TagObjectFilter.attribute("name", TagOperator.MATCHES, "^J.*");

        assertThat(TagObjectFilter.any().isAny()).isTrue();
        assertThat(TagObjectFilter.any().matchesObject(Map.of())).isTrue();
        assertThat(TagObjectFilter.any().asString()).isEmpty();

        assertThat(name.and(TagObjectFilter.any())).isSameAs(name);
        assertThat(TagObjectFilter.any().and(name)).isSameAs(name);
        assertThat(name.or(TagObjectFilter.any()).isAny()).isTrue();
        assertThat(TagObjectFilter.any().or(name).isAny()).isTrue();
        assertThat(name.not().not()).isSameAs(name);
        assertThat(TagObjectFilter.not(name)).isEqualTo(name.not());

        assertThat(patternA).isEqualTo(patternB);
        assertThat(patternA.hashCode()).isEqualTo(patternB.hashCode());
        assertThat(name.and(tier)).isEqualTo(TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia").and(tier));
    }

    @Test
    @DisplayName("Evaluates scalar fields, numbers, regexes, default values, dotted paths and nested objects")
    void matchingBehavior() {
        Map<String, Object> owner = Map.of(
                "name", "Julia",
                "tier", 2,
                "access", "LIMITED",
                "roles", List.of("reader", "ops"),
                "meta", Map.of("region", "EU", "env", "prod"),
                "groups", List.of(Map.of("code", "G1"), Map.of("code", "G2")));

        assertThat(TagObjectFilter.attribute("name", TagOperator.EQUALS, "julia").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("tier", TagOperator.EQUALS, "2.0").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("tier", TagOperator.GREATER, "1").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("access", TagOperator.MATCHES, "^LIM").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("roles", TagOperator.EQUALS, "ops").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("roles", TagOperator.NOT_EQUALS, "admin").matchesObject(owner)).isTrue();

        // Dotted paths into maps and across nested object lists
        assertThat(TagObjectFilter.attribute("meta.region", TagOperator.EQUALS, "eu").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("groups.code", TagOperator.EQUALS, "G2").matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.attribute("meta.missing", TagOperator.NOT_EQUALS, "x").matchesObject(owner)).isFalse();
        assertThat(TagObjectFilter.attribute("missing.deep", TagOperator.NOT_EQUALS, "x").matchesObject(owner)).isFalse();

        // Literal dotted key is honored first when present
        assertThat(TagObjectFilter.attribute("env.target", TagOperator.EQUALS, "prod")
                .matchesObject(Map.of("env.target", "prod"))).isTrue();

        // Maps are never stringified as scalars
        assertThat(TagObjectFilter.attribute("meta", TagOperator.NOT_EQUALS, "nope").matchesObject(owner)).isFalse();
        assertThat(TagObjectFilter.attribute("groups", TagOperator.NOT_EQUALS, "nope").matchesObject(owner)).isFalse();
        assertThat(TagObjectFilter.attribute("empty", TagOperator.NOT_EQUALS, "nope")
                .matchesObject(Map.of("empty", List.of()))).isTrue();

        // Nested filter and default value rules
        assertThat(TagObjectFilter.object("meta",
                TagObjectFilter.attribute("region", TagOperator.EQUALS, "EU")
                        .and(TagObjectFilter.attribute("env", TagOperator.EQUALS, "prod")))
                .matchesObject(owner)).isTrue();
        assertThat(TagObjectFilter.value(TagOperator.EQUALS, "101").matchesObject(Map.of("value", "101"))).isTrue();
        assertThat(TagObjectFilter.value(TagOperator.EQUALS, "Julia").matchesObject(Map.of("name", "Julia"))).isTrue();
        assertThat(TagObjectFilter.value(TagOperator.EQUALS, "Julia").matchesObject(owner)).isFalse();
        assertThat(TagObjectFilter.object(TagObjectFilter.attribute("region", TagOperator.EQUALS, "EU"))
                .matchesObject(Map.of("by", Map.of("region", "EU")))).isTrue();

        // Handles null map entries safely without throwing
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("name", null);
        assertThat(TagObjectFilter.attribute("name", TagOperator.NOT_EQUALS, "x").matchesObject(withNull)).isFalse();
    }

    @Test
    @DisplayName("Renders filters cleanly and quotes braces in QueryText")
    void renderingAndValidation() {
        TagObjectFilter complex = TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia")
                .and(TagObjectFilter.attribute("access", TagOperator.EQUALS, "FULL")
                        .or(TagObjectFilter.object("meta", TagObjectFilter.any()).not()));

        assertThat(complex.asString()).isEqualTo("(name = Julia and (access = FULL or not (meta = {})))");
        assertThat(TagObjectFilter.value(TagOperator.EQUALS, "101").asString()).isEqualTo("101");
        assertThat(TagObjectFilter.value(TagOperator.NOT_EQUALS, "101").asString()).isEqualTo("!= 101");
        assertThat(TagObjectFilter.object(TagObjectFilter.any()).asString()).isEqualTo("{}");

        assertThat(QueryText.literal("a{b}")).isEqualTo("\"a{b}\"");
        assertThat(QueryText.literal("a}b")).isEqualTo("\"a}b\"");

        assertThatThrownBy(() -> TagObjectFilter.attribute(" ", TagOperator.EQUALS, "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagObjectFilter.object(" ", TagObjectFilter.any()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagObjectFilter.object("  ", TagObjectFilter.any()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TagObjectFilter.attribute("name", TagOperator.MATCHES, "("))
                .isInstanceOf(PatternSyntaxException.class);
        assertThatThrownBy(() -> TagObjectFilter.not(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("Composite filters compare structurally and expose their parts")
    void compositeFiltersCompareStructurally() {
        TagObjectFilter name = TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia");
        TagObjectFilter access = TagObjectFilter.attribute("access", TagOperator.EQUALS, "FULL");

        assertThat(name.and(access)).isEqualTo(TagObjectFilter.attribute("name", TagOperator.EQUALS, "Julia")
                .and(TagObjectFilter.attribute("access", TagOperator.EQUALS, "FULL")))
                .hasSameHashCodeAs(name.and(access))
                .isNotEqualTo(name.or(access))
                .isNotEqualTo(access.and(name));
        assertThat(name.not()).isEqualTo(TagObjectFilter.not(name)).hasSameHashCodeAs(name.not());
        assertThat(TagObjectFilter.object("owner", name)).isEqualTo(TagObjectFilter.object("owner", name))
                .isNotEqualTo(TagObjectFilter.object(name));

        TagObjectFilter.And and = (TagObjectFilter.And) name.and(access);
        assertThat(and.left()).isSameAs(name);
        assertThat(and.right()).isSameAs(access);
        assertThat(((TagObjectFilter.Not) name.not()).operand()).isSameAs(name);
        TagObjectFilter.Nested nested = (TagObjectFilter.Nested) TagObjectFilter.object("owner", name);
        assertThat(nested.attribute()).contains("owner");
        assertThat(nested.filter()).isSameAs(name);
        assertThat(name.and(access)).hasToString(name.and(access).asString());
    }
}
