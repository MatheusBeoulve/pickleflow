package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.api.tag.contract.TagTypeReaderContract;
import io.pickleflow.gherkin.model.tag.TagType;

import java.lang.annotation.Annotation;

/** The reflection reader against the shared contract. */
class TagTypesContractTest extends TagTypeReaderContract {

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        return TagTypes.of(type);
    }
}
