package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.MetaTagException;
import io.github.pickleflow.gherkin.tags.TagBinderTest.Audit;
import io.github.pickleflow.gherkin.tags.TagBinderTest.Count;
import io.github.pickleflow.gherkin.tags.TagBinderTest.Owner;
import io.github.pickleflow.gherkin.tags.TagBinderTest.Retry;
import io.github.pickleflow.gherkin.tags.TagBinderTest.User;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An annotation bound from a tag keeps the {@link java.lang.annotation.Annotation} contract: it equals, and hashes
 * like, the annotation javac writes with the same values, whichever side compares.
 */
class BoundAnnotationContractTest {

    @Retry(value = 5, maxAttempts = 5)
    @Owner(team = "payments")
    @Audit(by = @User(id = "ana", role = "admin"), labels = {"pci", "gdpr"})
    private static final class Written {}

    @Retry(value = 2, maxAttempts = 2, delayMs = 10L)
    private static final class Other {}

    private static <A extends java.lang.annotation.Annotation> A written(Class<A> type) {
        return Written.class.getAnnotation(type);
    }

    @Test
    void equalsAndHashesLikeTheWrittenAnnotation() {
        Retry bound = TagBinder.bind(Retry.class, Tag.of("Retry", 5));
        Retry real = written(Retry.class);

        assertThat(bound).isEqualTo(real);
        assertThat(real).as("the JDK's side").isEqualTo(bound);
        assertThat(bound.hashCode()).isEqualTo(real.hashCode());
        assertThat(bound.annotationType()).isEqualTo(Retry.class);
    }

    @Test
    void defaultsTakePartInEquality() {
        Owner bound = TagBinder.bind(Owner.class, Tag.of("Owner", Map.of("team", "payments")));

        assertThat(bound.lead()).isEqualTo("unassigned");
        assertThat(bound).isEqualTo(written(Owner.class));
        assertThat(bound.hashCode()).isEqualTo(written(Owner.class).hashCode());
    }

    @Test
    void nestedAnnotationsAndArraysCompareByContent() {
        Audit bound = TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("id", "ana", "role", "admin"),
                "labels", List.of("pci", "gdpr"))));
        Audit real = written(Audit.class);

        assertThat(bound.by()).isEqualTo(real.by());
        assertThat(bound.labels()).containsExactly("pci", "gdpr");
        assertThat(bound).isEqualTo(real);
        assertThat(real).isEqualTo(bound);
        assertThat(bound.hashCode()).isEqualTo(real.hashCode());
    }

    @Test
    void differentValuesOrTypesAreNotEqual() {
        Retry five = TagBinder.bind(Retry.class, Tag.of("Retry", 5));

        assertThat(five).isNotEqualTo(Other.class.getAnnotation(Retry.class));
        assertThat(five).isNotEqualTo(TagBinder.bind(Retry.class, Tag.of("Retry", 4)));
        assertThat(five).isNotEqualTo(written(Owner.class));
        assertThat(five).isNotEqualTo("@Retry(5)");
    }

    @Test
    void returnedArraysAreCopies() {
        Audit bound = TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("id", "ana"), "labels", List.of("pci"))));

        bound.labels()[0] = "changed";

        assertThat(bound.labels()).containsExactly("pci");
    }

    @Test
    void printsItsTypeAndValues() {
        Audit bound = TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("id", "ana"), "labels", List.of("pci", "gdpr"))));

        assertThat(bound.toString()).startsWith("@" + Audit.class.getName() + "(")
                .contains("labels=[pci, gdpr]").contains("id=ana").contains("role=viewer");
    }

    @Test
    void refusesTagsTheTypeCannotHold() {
        assertThatThrownBy(() -> TagBinder.bind(Count.class, Tag.of("Count", Map.of())))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("missing required attribute 'value'");
        assertThatThrownBy(() -> TagBinder.bind(Retry.class, Tag.of("Retry", Map.of("value", 2, "maxAttempts", 3))))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("aliases of each other");
        assertThatThrownBy(() -> TagBinder.bind(Count.class, Tag.of("Count", Map.of("value", 1, "extra", 2))))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("extra");
        assertThatThrownBy(() -> TagBinder.bind(Count.class, Tag.of("Count", "many")))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("Count");
    }
}
