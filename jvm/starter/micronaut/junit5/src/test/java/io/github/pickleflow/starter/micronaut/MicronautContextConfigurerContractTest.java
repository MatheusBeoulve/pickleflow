package io.github.pickleflow.starter.micronaut;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.AfterEach;

class MicronautContextConfigurerContractTest extends ConfigurerContract {

    @AfterEach
    void clearContexts() {
        MicronautContextConfigurer.clearCache();
    }

    @Override
    protected Lifetime newRunLifetime() {
        return MicronautObjectContainer.standalone().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return MicronautContextConfigurer.builder().property("contract.shelf", "on").build();
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }

    /** What only the configured context gives: the run's context lacks the property it requires. */
    @Singleton
    @Requires(property = "contract.shelf")
    static class Shelf {}
}
