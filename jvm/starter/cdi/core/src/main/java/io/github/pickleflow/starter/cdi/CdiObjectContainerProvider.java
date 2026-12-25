package io.github.pickleflow.starter.cdi;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.cdi.CdiObjectContainer;
import io.github.pickleflow.runner.ObjectContainerProvider;

import java.util.Objects;

/**
 * CDI {@link ObjectContainerProvider} overriding standalone defaults at priority {@value #PRIORITY}: each scenario's
 * glue comes from a CDI SE container of its own, as under cucumber-jakarta-cdi.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class CdiObjectContainerProvider implements ObjectContainerProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new CDI object container provider for {@link java.util.ServiceLoader}. */
    public CdiObjectContainerProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        return new CdiObjectContainer();
    }
}
