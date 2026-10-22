package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.api.tag.contract.TagTypeReaderContract;
import io.pickleflow.gherkin.model.tag.TagType;

import java.lang.annotation.Annotation;

/** The class-file reader against the shared contract. */
class ClassFileTagTypesContractTest extends TagTypeReaderContract {

    private static final ClassFileTagTypes SCAN = ClassFileTagTypes.scan();

    @Override
    protected TagType read(Class<? extends Annotation> type) {
        return SCAN.tagType(type.getName()).orElseThrow(() -> new AssertionError("not found: " + type.getName()
                + ", unreadable: " + SCAN.unreadable()));
    }
}
