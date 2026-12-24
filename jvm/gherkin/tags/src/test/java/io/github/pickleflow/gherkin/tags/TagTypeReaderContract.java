package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What every reader of {@link TagType}s must return for a set of reference annotations: reflection, class files, an
 * IDE's index. A reader's test extends this class and implements {@link #read(Class)}; equal records mean the readers
 * agree, so editors, validation and binding see the same tags.
 */
@NullMarked
public abstract class TagTypeReaderContract {

    /**
     * @param type one of this class's reference annotation types
     * @return the tag type the reader under test reads for it
     */
    protected abstract TagType read(Class<? extends Annotation> type);

    /** An enum attribute type. */
    public enum Mode { READ, WRITE }

    /** Description, targets, intra-annotation aliases, numbers and booleans. */
    @Meta(description = "Retries a flaky scenario", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Retry {
        @AliasFor(attribute = "maxAttempts")
        int value() default 3;

        @AliasFor(attribute = "value")
        int maxAttempts() default 3;

        long delayMs() default 200L;

        boolean critical() default false;
    }

    /** A name, aliases, repetition, a required attribute and a character. */
    @Meta(value = "Owner", aliases = {"Dono", " Propietario "}, repeatable = true)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Owner {
        String team();

        int tier() default 2;

        char grade() default 'A';
    }

    /** Deprecation. */
    @Meta(deprecatedReason = "use @Owner")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface OldOwner {
        String value();
    }

    /** Enums, an enum array and a class. */
    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Lock {
        String value();

        Mode mode() default Mode.WRITE;

        Mode[] also() default {};

        Class<?> by() default Object.class;
    }

    /** A tag nested in others. */
    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Issue {
        String value();
    }

    /** An array of nested tags. */
    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Issues {
        Issue[] value();
    }

    /** A nested annotation without {@code @Meta}. */
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Who {
        String id();

        String role() default "user";
    }

    /** Every remaining kind, arrays of primitives and text, and a nested default. */
    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Audit {
        Who by() default @Who(id = "system");

        double ratio() default 0.5;

        float weight() default 1.5f;

        byte level() default 1;

        short rank() default 2;

        String[] labels() default {"a", "b"};

        int[] numbers() default {1, 2};
    }

    /** A tag mandatory on every feature, allowed on features and scenarios. */
    @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO}, required = MetaTarget.FEATURE)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Governed {}

    /** A {@code @Meta} whose attribute overrides {@code @Meta}'s name where it is used. */
    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Named {
        @AliasFor(annotation = Meta.class, attribute = "value")
        String alias() default "";
    }

    /** A composed tag type: its {@code @Meta} comes through {@code @Named}. */
    @Named(alias = "CustomNamed")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Composed {}

    /** A {@code @Meta} with non-empty description overridden only when non-default. */
    @Meta(description = "inherited description")
    @Retention(RetentionPolicy.RUNTIME)
    public @interface DescribedCarrier {
        @AliasFor(annotation = Meta.class, attribute = "description")
        String summary() default "";
    }

    /** Leaves {@code summary()} at default, preserving {@code "inherited description"}. */
    @DescribedCarrier
    @Retention(RetentionPolicy.RUNTIME)
    public @interface ComposedDefaultPreserved {}

    private static final List<MetaTarget> ALL = List.of(MetaTarget.values());

    private static final TagType ISSUE = new TagType(Issue.class.getName(), "Issue", List.of(), "", ALL, false, "",
            List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));

    private static final TagType WHO = new TagType(Who.class.getName(), "Who", List.of(), "", ALL, false, "", List.of(
            TagAttribute.of("id", AttributeType.of(AttributeType.Kind.STRING), null),
            TagAttribute.of("role", AttributeType.of(AttributeType.Kind.STRING), "user")));

    private static final AttributeType MODE = AttributeType.enumOf("Mode", List.of("READ", "WRITE"));

    @Test
    void readsDescriptionTargetsAliasesNumbersAndBooleans() {
        assertThat(read(Retry.class)).isEqualTo(new TagType(Retry.class.getName(), "Retry", List.of(),
                "Retries a flaky scenario", List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "", List.of(
                TagAttribute.of("critical", AttributeType.of(AttributeType.Kind.BOOLEAN), false),
                TagAttribute.of("delayMs", AttributeType.of(AttributeType.Kind.LONG), 200L),
                new TagAttribute("maxAttempts", AttributeType.of(AttributeType.Kind.INT), 3, List.of("value")),
                new TagAttribute("value", AttributeType.of(AttributeType.Kind.INT), 3, List.of("maxAttempts")))));
    }

    @Test
    void readsNamesRepetitionRequiredAttributesAndCharacters() {
        assertThat(read(Owner.class)).isEqualTo(new TagType(Owner.class.getName(), "Owner",
                List.of("Dono", "Propietario"), "", ALL, true, "",
                List.of(TagAttribute.of("grade", AttributeType.of(AttributeType.Kind.CHAR), 'A'),
                        TagAttribute.of("team", AttributeType.of(AttributeType.Kind.STRING), null),
                        TagAttribute.of("tier", AttributeType.of(AttributeType.Kind.INT), 2))));
    }

    @Test
    void readsWhereTheTagIsRequired() {
        assertThat(read(Governed.class)).isEqualTo(new TagType(Governed.class.getName(), "Governed", List.of(), "",
                List.of(MetaTarget.FEATURE, MetaTarget.SCENARIO), false, "", List.of(), List.of(MetaTarget.FEATURE)));
        assertThat(read(Retry.class).required()).isEmpty();
    }

    @Test
    void readsDeprecation() {
        assertThat(read(OldOwner.class).deprecatedReason()).isEqualTo("use @Owner");
    }

    @Test
    void readsEnumsAndClasses() {
        assertThat(read(Lock.class)).isEqualTo(new TagType(Lock.class.getName(), "Lock", List.of(), "", ALL, false, "",
                List.of(
                TagAttribute.of("also", MODE.arrayOf(), List.of()),
                TagAttribute.of("by", AttributeType.of(AttributeType.Kind.CLASS), "java.lang.Object"),
                TagAttribute.of("mode", MODE, "WRITE"),
                TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null))));
    }

    @Test
    void readsNestedTags() {
        assertThat(read(Issues.class)).isEqualTo(new TagType(Issues.class.getName(), "Issues", List.of(), "", ALL,
                false, "", List.of(
                TagAttribute.of("value", AttributeType.tagOf("Issue", ISSUE).arrayOf(), null))));
    }

    @Test
    void readsEveryKindArraysAndNestedDefaults() {
        assertThat(read(Audit.class)).isEqualTo(new TagType(Audit.class.getName(), "Audit", List.of(), "", ALL, false,
                "", List.of(
                TagAttribute.of("by", AttributeType.tagOf("Who", WHO), Map.of("id", "system", "role", "user")),
                TagAttribute.of("labels", AttributeType.of(AttributeType.Kind.STRING).arrayOf(), List.of("a", "b")),
                TagAttribute.of("level", AttributeType.of(AttributeType.Kind.BYTE), (byte) 1),
                TagAttribute.of("numbers", AttributeType.of(AttributeType.Kind.INT).arrayOf(), List.of(1, 2)),
                TagAttribute.of("rank", AttributeType.of(AttributeType.Kind.SHORT), (short) 2),
                TagAttribute.of("ratio", AttributeType.of(AttributeType.Kind.DOUBLE), 0.5),
                TagAttribute.of("weight", AttributeType.of(AttributeType.Kind.FLOAT), 1.5f))));
    }

    @Test
    void readsTagTypesThatSurviveVocabularyData() {
        List<TagType> types = List.of(read(Retry.class), read(Owner.class), read(OldOwner.class), read(Lock.class),
                read(Issues.class), read(Audit.class), read(Composed.class), read(Governed.class));
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().tagTypes(types).build();

        Vocabularies.Reading reading = Vocabularies.read(Vocabularies.write(vocabulary));

        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().tagTypes()).isEqualTo(types);
    }

    @Test
    void readsComposedTagTypesWithTheirOverrides() {
        assertThat(read(Named.class)).isEqualTo(new TagType(Named.class.getName(), "Named", List.of(), "", ALL, false,
                "", List.of(TagAttribute.of("alias", AttributeType.of(AttributeType.Kind.STRING), ""))));
        assertThat(read(Composed.class)).isEqualTo(new TagType(Composed.class.getName(), "CustomNamed", List.of(), "",
                ALL, false, "", List.of()));
        assertThat(read(ComposedDefaultPreserved.class).description()).isEqualTo("inherited description");
    }
}
