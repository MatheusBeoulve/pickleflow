package io.github.pickleflow.runner.junit5.internal;

import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.ClassSource;

/** Class-backed JUnit container descriptor grouping features for an explicitly selected specification class. */
public final class PickleFlowSpecificationDescriptor extends AbstractTestDescriptor {

    PickleFlowSpecificationDescriptor(UniqueId uniqueId, Class<?> specificationClass) {
        super(uniqueId, specificationClass.getSimpleName(), ClassSource.from(specificationClass));
    }

    @Override
    public Type getType() {
        return Type.CONTAINER;
    }
}
