package io.pickleflow.platform;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.processor.api.Specification;
import io.pickleflow.processor.api.SpecificationProvider;

import java.util.Objects;

/**
 * {@link SpecificationProvider} registered via {@link java.util.ServiceLoader} returning
 * {@link DefaultSpecificationBuilder} instances.
 */
@ServiceProvider(SpecificationProvider.class)
public final class DefaultSpecificationProvider implements SpecificationProvider {

    /**
     * Public no-arg constructor required by {@link java.util.ServiceLoader}.
     */
    public DefaultSpecificationProvider() {}

    @Override
    public Specification.Builder builder(String name) {
        return new DefaultSpecificationBuilder(Objects.requireNonNull(name, "name"));
    }
}
