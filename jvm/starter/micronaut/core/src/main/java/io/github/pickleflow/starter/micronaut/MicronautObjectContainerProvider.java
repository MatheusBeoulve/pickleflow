package io.github.pickleflow.starter.micronaut;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.runner.ObjectContainerProvider;

import java.util.Objects;

/**
 * Micronaut {@link ObjectContainerProvider} overriding standalone defaults at priority {@value #PRIORITY}: the run's
 * glue comes from a plain Micronaut context of its own. Scenarios get the application context their
 * {@code @MicronautTest} annotation describes from the class carrying {@code @MicronautScenarios}, of
 * {@code pickleflow-starter-micronaut-test}.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class MicronautObjectContainerProvider implements ObjectContainerProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Micronaut object container provider for {@link java.util.ServiceLoader}. */
    public MicronautObjectContainerProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        return MicronautObjectContainer.standalone();
    }
}
