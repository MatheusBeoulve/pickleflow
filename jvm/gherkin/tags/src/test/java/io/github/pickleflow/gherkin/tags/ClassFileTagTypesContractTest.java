package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.annotation.api.AliasFor;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

import static org.assertj.core.api.Assertions.assertThat;

/** The class-file reader against the shared contract. */
class ClassFileTagTypesContractTest extends TagTypeReaderContract {

    private static final ClassFileTagTypes SCAN = ClassFileTagTypes.scan();

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    private @interface PrivateHiddenTag {}

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface EmptyAliasTag {
        @AliasFor
        String value() default "";
    }

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        return SCAN.tagType(type.getName()).orElseThrow(() -> new AssertionError("not found: " + type.getName()
                + ", unreadable: " + SCAN.unreadable()));
    }

    @Test
    void skipsPrivateMetaAnnotationsWhileReflectionStillReadsThemDirectly() {
        assertThat(SCAN.tagType(PrivateHiddenTag.class.getName())).isEmpty();
        assertThat(TagTypes.of(PrivateHiddenTag.class).name()).isEqualTo("PrivateHiddenTag");
    }

    @Test
    void validatesInvalidAliasForMetaOverridesAndIgnoresEmptyIntraAlias() {
        assertThat(SCAN.unreadable())
                .containsKey(AnnotationSupportTest.UsesBadTarget.class.getName())
                .containsKey(AnnotationSupportTest.UsesBadType.class.getName());
        assertThat(TagTypes.of(EmptyAliasTag.class).attributes()).singleElement()
                .satisfies(attr -> assertThat(attr.aliases()).isEmpty());
        assertThat(read(EmptyAliasTag.class).attributes()).singleElement()
                .satisfies(attr -> assertThat(attr.aliases()).isEmpty());
    }
}
