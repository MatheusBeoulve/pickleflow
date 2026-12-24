package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.model.tag.MetaTagException;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TagBinderTest {

    enum Tier { FAST, SLOW }

    @Meta(description = "Retries a scenario", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Retry {
        @AliasFor(attribute = "maxAttempts")
        int value() default 3;

        @AliasFor(attribute = "value")
        int maxAttempts() default 3;

        long delayMs() default 0L;
    }

    @Meta(value = "Owner", description = "Assigns team ownership", targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Owner {
        String team();
        String lead() default "unassigned";
    }

    @Meta("EnvTag")
    @Retention(RetentionPolicy.RUNTIME)
    @interface EnvTag {
        Tier value() default Tier.FAST;
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Count {
        int value();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface User {
        String id();
        String role() default "viewer";
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audit {
        User by();
        String[] labels() default {};
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Plain {}

    @Meta
    @Target(ElementType.ANNOTATION_TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @SuppressWarnings("exports") // test-only annotation; its @AliasFor need not reach the module's readers
    public @interface NamedMeta {
        @AliasFor(annotation = Meta.class, attribute = "value")
        String alias() default "";
    }

    @NamedMeta(alias = "CustomNamed")
    @Retention(RetentionPolicy.RUNTIME)
    @interface ComposedNamed {}

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Formatted {
        String prefix();
        char delimiter() default ',';
        Tier tier() default Tier.FAST;
    }

    @Test
    @DisplayName("isMeta and tagName read @Meta, falling back to the simple name")
    void recognizesAndNamesMetaAnnotations() {
        assertThat(TagTypes.isMeta(Owner.class)).isTrue();
        assertThat(TagTypes.isMeta(Retry.class)).isTrue();
        assertThat(TagTypes.isMeta(ComposedNamed.class)).isTrue();
        assertThat(TagTypes.isMeta(Plain.class)).isFalse();

        assertThat(TagTypes.ofAnnotation(Owner.class).name()).isEqualTo("Owner");
        assertThat(TagTypes.ofAnnotation(ComposedNamed.class).name()).isEqualTo("CustomNamed");
        assertThat(TagTypes.ofAnnotation(Count.class).name()).isEqualTo("Count");
        assertThat(TagTypes.ofAnnotation(Plain.class).name()).isEqualTo("Plain");
    }

    @Test
    @DisplayName("bind fills named attributes, value shortcuts and defaults, and rejects missing required ones")
    void bindsNamedValueAndDefaultAttributes() {
        Owner owner = TagBinder.bind(Owner.class, Tag.of("Owner", Map.of("team", "Core")));
        assertThat(owner.team()).isEqualTo("Core");
        assertThat(owner.lead()).isEqualTo("unassigned");

        EnvTag env = TagBinder.bind(EnvTag.class, Tag.of("EnvTag", "SLOW"));
        assertThat(env.value()).isEqualTo(Tier.SLOW);
        assertThat(TagBinder.bind(EnvTag.class, Tag.of("EnvTag")).value()).isEqualTo(Tier.FAST);

        assertThat(TagBinder.bind(Count.class, Tag.of("Count", "7")).value()).isEqualTo(7);

        assertThatThrownBy(() -> TagBinder.bind(Owner.class, Tag.of("Owner")))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("missing required attribute 'team'");
    }

    @Test
    @DisplayName("bind converts nested object maps to annotations and lists to arrays, rejecting Tag values")
    void bindsNestedAnnotationsAndArrays() {
        Tag tag = Tag.of("Audit", Map.of(
                "by", Map.of("id", "U100", "role", "admin"),
                "labels", List.of("pci", "gdpr")));

        Audit audit = TagBinder.bind(Audit.class, tag);

        assertThat(audit.by().id()).isEqualTo("U100");
        assertThat(audit.by().role()).isEqualTo("admin");
        assertThat(audit.labels()).containsExactly("pci", "gdpr");

        assertThatThrownBy(() -> TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Tag.of("User", Map.of("id", "U100"))))))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("{ ... }");
    }

    @Test
    @DisplayName("bind resolves @AliasFor aliases of the bound annotation")
    void bindsAliasedAttributes() {
        Retry retry = TagBinder.bind(Retry.class, Tag.of("Retry", 5));

        assertThat(retry.value()).isEqualTo(5);
        assertThat(retry.maxAttempts()).isEqualTo(5);
        assertThat(retry.delayMs()).isZero();
    }

    @Test
    @DisplayName("bind reports values that cannot be converted to the attribute type")
    void rejectsUnconvertibleValues() {
        assertThatThrownBy(() -> TagBinder.bind(Count.class, Tag.of("Count", "many")))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("Cannot bind attribute 'value' of tag @Count to int");
    }

    @Test
    @DisplayName("bind preserves whitespace in String and char attributes and binds unquoted Word values")
    void preservesWhitespaceAndBindsWords() {
        Formatted bound = TagBinder.bind(Formatted.class, Tag.of("Formatted", Map.of(
                "prefix", "  hello  ",
                "delimiter", " ",
                "tier", new Word("SLOW"))));

        assertThat(bound.prefix()).isEqualTo("  hello  ");
        assertThat(bound.delimiter()).isEqualTo(' ');
        assertThat(bound.tier()).isEqualTo(Tier.SLOW);

        Formatted wordAsString = TagBinder.bind(Formatted.class, Tag.of("Formatted", Map.of(
                "prefix", new Word("Env"))));
        assertThat(wordAsString.prefix()).isEqualTo("Env");
    }

    @Test
    @DisplayName("bind converts implicit maps to nested annotations and rejects invalid map fields")
    void bindsImplicitObjectsAndRejectsInvalidOnes() {
        Audit implicit = TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("id", new Word("Julia")),
                "labels", List.of("sec"))));
        assertThat(implicit.by().id()).isEqualTo("Julia");
        assertThat(implicit.by().role()).isEqualTo("viewer");
        assertThat(implicit.labels()).containsExactly("sec");

        assertThatThrownBy(() -> TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("role", "admin")))))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("missing required attribute 'id'");

        assertThatThrownBy(() -> TagBinder.bind(Audit.class, Tag.of("Audit", Map.of(
                "by", Map.of("id", "Julia", "extra", 1)))))
                .isInstanceOf(MetaTagException.class)
                .hasMessageContaining("no attribute extra");
    }
}
