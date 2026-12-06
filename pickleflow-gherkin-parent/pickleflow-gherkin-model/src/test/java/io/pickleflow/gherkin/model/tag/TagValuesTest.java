package io.pickleflow.gherkin.model.tag;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Word;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void aCharacterIsExactlyOneCharacter() {
        AttributeType character = AttributeType.of(AttributeType.Kind.CHAR);

        assertThat(TagValues.plain('x', character)).isEqualTo('x');
        assertThat(TagValues.plain("x", character)).isEqualTo('x');
        assertThat(TagValues.plain(new Word("y"), character)).isEqualTo('y');
        assertThat(TagValues.plain(" ", character)).isEqualTo(' ');
        assertThat(TagValues.plain(7, character)).isEqualTo('7');
        assertThatThrownBy(() -> TagValues.plain("xy", character))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("expected single character, got 'xy'");
        assertThatThrownBy(() -> TagValues.plain(" x ", character)).as("spaces are characters too")
                .hasMessage("expected single character, got ' x '");
        assertThatThrownBy(() -> TagValues.plain("", character)).hasMessage("expected single character, got ''");
    }

    @Test
    void aBooleanIsTrueOrFalseInAnyCase() {
        AttributeType bool = AttributeType.of(AttributeType.Kind.BOOLEAN);

        assertThat(TagValues.plain(true, bool)).isEqualTo(true);
        assertThat(TagValues.plain("TRUE", bool)).isEqualTo(true);
        assertThat(TagValues.plain(" False ", bool)).isEqualTo(false);
        assertThatThrownBy(() -> TagValues.plain("yes", bool))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("invalid boolean 'yes'");
    }

    @Test
    void anEnumConstantMayBeQualifiedByItsEnumOnly() {
        assertThat(TagValues.plain(new Word("write"), MODE)).isEqualTo("WRITE");
        assertThat(TagValues.plain(new Word("Mode.READ"), MODE)).isEqualTo("READ");
        assertThat(TagValues.plain("com.example.Locks.Mode.READ", MODE)).isEqualTo("READ");
        assertThatThrownBy(() -> TagValues.plain(new Word("Other.READ"), MODE))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("No enum constant Mode.READ in Other");
        assertThatThrownBy(() -> TagValues.plain(new Word("com.example.XMode.READ"), MODE))
                .hasMessage("No enum constant Mode.READ in com.example.XMode");
        assertThatThrownBy(() -> TagValues.plain(new Word("NONE"), MODE)).hasMessage("No enum constant Mode.NONE");
    }

    @Test
    void numbersAreExactForTheirKind() {
        assertThat(TagValues.plain("250", AttributeType.of(AttributeType.Kind.INT))).isEqualTo(250);
        assertThat(TagValues.plain(new BigDecimal("2.0"), AttributeType.of(AttributeType.Kind.LONG))).isEqualTo(2L);
        assertThat(TagValues.plain(-128, AttributeType.of(AttributeType.Kind.BYTE))).isEqualTo((byte) -128);
        assertThat(TagValues.plain(1.5, AttributeType.of(AttributeType.Kind.FLOAT))).isEqualTo(1.5f);
        assertThat(TagValues.plain(" 0.25 ", AttributeType.of(AttributeType.Kind.DOUBLE))).isEqualTo(0.25);
        assertThatThrownBy(() -> TagValues.plain(1.5, AttributeType.of(AttributeType.Kind.INT)))
                .hasMessage("'1.5' is not a whole number in the range of int");
        assertThatThrownBy(() -> TagValues.plain(40_000, AttributeType.of(AttributeType.Kind.SHORT)))
                .hasMessage("'40000' is not a whole number in the range of short");
        assertThatThrownBy(() -> TagValues.plain("many", AttributeType.of(AttributeType.Kind.INT)))
                .hasMessage("'many' is not a number");
        assertThatThrownBy(() -> TagValues.plain("1e39", AttributeType.of(AttributeType.Kind.FLOAT)))
                .hasMessage("'1e39' is out of the range of float");
        assertThatThrownBy(() -> TagValues.plain("1e309", AttributeType.of(AttributeType.Kind.DOUBLE)))
                .hasMessage("'1e309' is out of the range of double");
    }

    @Test
    void textAndClassNamesTakeAnySingleValue() {
        assertThat(TagValues.plain(new Word("Julia"), AttributeType.of(AttributeType.Kind.STRING))).isEqualTo("Julia");
        assertThat(TagValues.plain(3, AttributeType.of(AttributeType.Kind.STRING))).isEqualTo("3");
        assertThat(TagValues.plain(" a b ", AttributeType.of(AttributeType.Kind.STRING))).isEqualTo(" a b ");
        assertThat(TagValues.plain(" java.util.List ", AttributeType.of(AttributeType.Kind.CLASS)))
                .isEqualTo("java.util.List");
    }

    @Test
    void arraysTakeOneValueOrAListAndSingleValuesNoList() {
        AttributeType ints = new AttributeType(AttributeType.Kind.INT, true, "int", List.of(), null);
        AttributeType one = AttributeType.of(AttributeType.Kind.INT);

        assertThat(TagValues.plain(4, ints)).isEqualTo(List.of(4));
        assertThat(TagValues.plain(List.of(1, "2"), ints)).isEqualTo(List.of(1, 2));
        assertThatThrownBy(() -> TagValues.plain(List.of(1), one))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("expected a single int, got an array");
        assertThatThrownBy(() -> TagValues.plain(Map.of("a", 1), one)).hasMessage("expected int, got an object");
        assertThatThrownBy(() -> TagValues.plain(Arrays.asList(1, null), ints)).hasMessage("an array holds no null");
    }

    @Test
    void aNestedObjectFollowsItsOwnTagType() {
        TagType who = new TagType("Who", "Who", List.of(), "", List.of(MetaTarget.values()), false, "", List.of(
                TagAttribute.of("id", AttributeType.of(AttributeType.Kind.STRING), null),
                TagAttribute.of("role", AttributeType.of(AttributeType.Kind.STRING), "viewer")));
        AttributeType by = AttributeType.tagOf("Who", who);

        assertThat(TagValues.plain(Map.of("id", "ana"), by)).isEqualTo(Map.of("id", "ana"));
        assertThatThrownBy(() -> TagValues.plain("ana", by))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("expected a { ... } object for Who");
        assertThatThrownBy(() -> TagValues.plain(Map.of(1, "ana"), by))
                .hasMessage("expected String attribute name in @Who object");
        Map<String, Object> nullRole = new HashMap<>(Map.of("id", "ana"));
        nullRole.put("role", null);
        assertThatThrownBy(() -> TagValues.plain(nullRole, by)).hasMessage("attribute 'role' of @Who cannot be null");
        assertThatThrownBy(() -> TagValues.plain(Map.of("role", "x"), by))
                .isInstanceOf(MetaTagException.class).hasMessage("Meta tag @Who is missing required attribute 'id'");
        assertThatThrownBy(() -> TagValues.plain(Map.of("id", "a", "x", 1, "y", 2), by))
                .isInstanceOf(MetaTagException.class).hasMessageStartingWith("Meta tag @Who has no attributes ");
    }

    @Test
    void valuesNameTheAttributeThatDoesNotFit() {
        assertThatThrownBy(() -> TagValues.values(LOCK, Tag.of("Lock", Map.of("mode", "OPEN"))))
                .isInstanceOf(MetaTagException.class)
                .hasMessage("Cannot bind attribute 'mode' of tag @Lock to Mode: No enum constant Mode.OPEN");
        assertThatThrownBy(() -> TagValues.values(LOCK, Tag.of("Lock", Map.of("color", "red"))))
                .hasMessage("Meta tag @Lock has no attribute color");
    }

    @Test
    void problemsShowWhatWasWrittenAndWhatIsAllowed() {
        TagType audit = new TagType("Audit", "Audit", List.of(), "", List.of(MetaTarget.values()), false, "", List.of(
                TagAttribute.of("mode", MODE, null),
                TagAttribute.of("tries", AttributeType.of(AttributeType.Kind.INT), null)));
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("mode", List.of(new Word("READ"), Map.of("a", 1)));

        assertThat(TagValues.problems(audit, Tag.of("Audit", attributes))).containsExactly(
                new TagValues.AttributeProblem("mode", "mode", false, "Mode", List.of("READ", "WRITE"),
                        "[READ, {a = 1}]", "expected a single Mode, got an array"),
                new TagValues.AttributeProblem("tries", "tries", true, "int", List.of(), "",
                        "missing required attribute 'tries'"));
    }

    @Test
    void runtimeExpressionsDeferStaticChecksAndConflictingAliasesReportError() {
        TagType retry = new TagType("Retry", "Retry", List.of(), "", List.of(MetaTarget.values()), false, "", List.of(
                new TagAttribute("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3, List.of("value")),
                new TagAttribute("value", AttributeType.of(AttributeType.Kind.INT), 3, List.of("maxAttempts"))));
        TagType audit = new TagType("Audit", "Audit", List.of(), "", List.of(MetaTarget.values()), false, "", List.of(
                TagAttribute.of("by", AttributeType.tagOf("Who", new TagType("Who", "Who", List.of(), "",
                        List.of(MetaTarget.values()), false, "",
                        List.of(TagAttribute.of("id", AttributeType.of(AttributeType.Kind.INT), null)))), null)));

        assertThat(TagValues.problems(retry, Tag.of("Retry", Map.of("value", "#{#max}")), ValueSyntax.DEFAULT))
                .isEmpty();
        assertThat(TagValues.problems(audit, Tag.of("Audit", Map.of("by", "#{#who}")), ValueSyntax.DEFAULT))
                .isEmpty();
        assertThat(TagValues.problems(audit, Tag.of("Audit", Map.of("by", Map.of("id", "${id}"))), ValueSyntax.DEFAULT))
                .isEmpty();
        assertThat(TagValues.problems(audit, Tag.of("Audit", Map.of("by", "user-${id}")), ValueSyntax.DEFAULT))
                .hasSize(1);

        assertThat(TagValues.aliasConflict(retry, Tag.of("Retry", Map.of("value", 2, "maxAttempts", 5)),
                ValueSyntax.DEFAULT))
                .contains("Attributes 'maxAttempts' and 'value' of @Retry are aliases of each other"
                        + " but declare different values");
        assertThat(TagValues.aliasConflict(retry, Tag.of("Retry", Map.of("value", 2, "maxAttempts", 2)),
                ValueSyntax.DEFAULT)).isEmpty();
        assertThatThrownBy(() -> TagValues.values(retry, Tag.of("Retry", Map.of("value", 2, "maxAttempts", 5))))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("are aliases of each other but declare different values");
    }
}
