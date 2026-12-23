package io.github.pickleflow.starter.springboot;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.runner.core.ObjectContainerProvider;

import java.util.Objects;

/**
 * Spring Boot {@link ObjectContainerProvider} overriding standalone defaults at priority {@value #PRIORITY}.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class SpringBootObjectContainerProvider implements ObjectContainerProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Spring Boot object container provider for {@link java.util.ServiceLoader}. */
    public SpringBootObjectContainerProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        if (configuration instanceof SpringBootConfiguration bootConfig) {
            return new SpringObjectContainer(bootConfig.context(), true);
        }
        return SpringObjectContainer.standalone();
    }
}
