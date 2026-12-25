package io.github.pickleflow.injection.spring;

import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.tck.InjectionContract;

class SpringObjectContainerContractTest extends InjectionContract {

    @Override
    protected ObjectContainer newContainer() {
        return SpringObjectContainer.standalone();
    }
}
