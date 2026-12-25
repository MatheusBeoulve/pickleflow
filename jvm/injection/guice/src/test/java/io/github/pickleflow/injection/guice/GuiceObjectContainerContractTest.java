package io.github.pickleflow.injection.guice;

import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.tck.InjectionContract;

class GuiceObjectContainerContractTest extends InjectionContract {

    @Override
    protected ObjectContainer newContainer() {
        return new GuiceObjectContainer();
    }
}
