package io.github.pickleflow.injection.cdi;

import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.tck.InjectionContract;

class CdiObjectContainerContractTest extends InjectionContract {

    @Override
    protected ObjectContainer newContainer() {
        return new CdiObjectContainer();
    }
}
