package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The reflection reader against the shared contract. */
class TagTypesContractTest extends TagTypeReaderContract {

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        return TagTypes.of(type);
    }

    @Test
    void refusesAnAnnotationThatIsNotATagType() {
        assertThat(TagTypes.isMeta(Retention.class)).isFalse();
        assertThatThrownBy(() -> TagTypes.of(Retention.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("java.lang.annotation.Retention is not a @Meta annotation");
    }
}
