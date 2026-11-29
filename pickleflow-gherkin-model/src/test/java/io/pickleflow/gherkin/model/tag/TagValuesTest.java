package io.pickleflow.gherkin.model.tag;

import io.pickleflow.gherkin.model.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TagValuesTest {

    private static final AttributeType MODE = AttributeType.enumOf("Mode", List.of("READ", "WRITE"));

    private static final TagType LOCK = new TagType("Lock", "Lock", List.of(), "", List.of(MetaTarget.values()),
            false, "", List.of(
            TagAttribute.of("mode", MODE, "WRITE"),
            TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), "global")));

    private static final TagType RETRY = new TagType("Retry", "Retry", List.of(), "", List.of(MetaTarget.values()),
            false, "", List.of(TagAttribute.of("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3)));

    @Test
    void aLoneNamedAttributeDoesNotFillValue() {
        Tag tag = Tag.of("Lock", Map.of("mode", "read"));

        assertThat(TagValues.values(LOCK, tag)).containsExactly(Map.entry("mode", "READ"));
        assertThat(TagValues.problems(LOCK, tag)).isEmpty();
    }

    @Test
    void thePositionalValueFillsValueOrTheOnlyAttribute() {
        assertThat(TagValues.values(LOCK, Tag.of("Lock", Map.of("value", "db"))))
                .containsExactly(Map.entry("value", "db"));
        assertThat(TagValues.values(RETRY, Tag.of("Retry", Map.of("value", 2))))
                .containsExactly(Map.entry("maxAttempts", 2));
    }
}
