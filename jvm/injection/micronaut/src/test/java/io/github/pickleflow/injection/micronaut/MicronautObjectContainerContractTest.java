package io.github.pickleflow.injection.micronaut;

import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.tck.InjectionContract;

class MicronautObjectContainerContractTest extends InjectionContract {

    @Override
    protected ObjectContainer newContainer() {
        return MicronautObjectContainer.standalone();
    }
}
