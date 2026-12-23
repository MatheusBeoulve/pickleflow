package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class QueryTextTest {

    private static final TagType SMOKE = new TagType("tags.Smoke", "Smoke", List.of(), "",
            List.of(MetaTarget.values()), false, "", List.of());

    private static final TagType ROLE = new TagType("tags.Role", "Role", List.of("Papel"), "",
            List.of(MetaTarget.values()), false, "",
            List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));

    private static final TagType RETRY = new TagType("tags.Retry", "Retry", List.of(), "",
            List.of(MetaTarget.values()), false, "",
            List.of(
                    TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3),
                    TagAttribute.of("on", AttributeType.of(AttributeType.Kind.STRING).arrayOf(), List.of())));

    @Test
    void tagQueryFormatsPresentAliasesAndSingleValueShorthand() {
        assertThat(QueryText.tagQuery(SMOKE, Map.of())).isEqualTo("@Smoke");
        assertThat(QueryText.tagQuery(ROLE, Map.of())).isEqualTo("(@Role or @Papel)");
        assertThat(QueryText.tagQuery(ROLE, Map.of("value", "admin \"1\"\\2")))
                .isEqualTo("(@Role(\"admin \\\"1\\\"\\\\2\") or @Papel(\"admin \\\"1\\\"\\\\2\"))");
    }

    @Test
    void tagQueryFormatsNamedListsMapsBooleansAndNumbers() {
        Map<String, Object> explicit = new LinkedHashMap<>();
        explicit.put("maxAttempts", 5);
        explicit.put("on", List.of("IOException", "TimeoutException"));

        assertThat(QueryText.tagQuery(RETRY, explicit))
                .isEqualTo("@Retry(maxAttempts = 5, on = \"IOException\", on = \"TimeoutException\")");

        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("enabled", true);
        nested.put("count", 2);
        Map<String, Object> withMap = Map.of("cfg", nested);

        TagType cfgTag = new TagType("tags.Cfg", "Cfg", List.of(), "", List.of(MetaTarget.values()), false, "",
                List.of(
                        TagAttribute.of("cfg", AttributeType.of(AttributeType.Kind.STRING), null),
                        TagAttribute.of("extra", AttributeType.of(AttributeType.Kind.STRING), "")));
        assertThat(QueryText.tagQuery(cfgTag, withMap))
                .isEqualTo("@Cfg(cfg = { enabled = true, count = 2 })");
    }

    @Test
    void andAllAndParenthesizeSkipBlankParts() {
        assertThat(QueryText.parenthesize("   ")).isEmpty();
        assertThat(QueryText.parenthesize(" @smoke and not @wip ")).isEqualTo("(@smoke and not @wip)");
        assertThat(QueryText.andAll(List.of("", "  ", "(@a)", "@b"))).isEqualTo("(@a) and @b");
        assertThat(QueryText.andAll(List.of("", "   "))).isEmpty();
    }
}
