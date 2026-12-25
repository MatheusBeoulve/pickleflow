package io.github.pickleflow.starter.micronauttest;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import io.github.pickleflow.starter.micronaut.test.MicronautTestConfigurer;
import io.github.pickleflow.starter.micronauttest.specs.Shelf;
import io.github.pickleflow.starter.micronauttest.specs.ShelfTest;
import org.junit.jupiter.api.AfterEach;

class MicronautTestConfigurerContractTest extends ConfigurerContract {

    @AfterEach
    void clearContexts() {
        MicronautTestConfigurer.clearCache();
    }

    @Override
    protected Lifetime newRunLifetime() {
        return MicronautObjectContainer.standalone().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return MicronautTestConfigurer.of(ShelfTest.class);
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }
}
