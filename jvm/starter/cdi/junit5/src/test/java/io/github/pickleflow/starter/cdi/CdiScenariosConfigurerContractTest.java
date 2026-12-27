package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.cdi.CdiObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

class CdiScenariosConfigurerContractTest extends ConfigurerContract {

    @Override
    protected Lifetime newRunLifetime() {
        return new CdiObjectContainer().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return new CdiScenariosConfigurer(ShelfScenarios.class);
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }

    @Override
    protected Class<? extends ContextGlue> glue() {
        return Clerk.class;
    }

    /** What the container of {@link ShelfScenarios} holds as a bean. */
    @ApplicationScoped
    public static class Shelf {}

    /** The scenarios run in a container holding the shelf alone. */
    @CdiScenarios(discovery = false, beanClasses = Shelf.class)
    public static final class ShelfScenarios {}

    /** Glue taking what only the context gives, which the context does not hold. */
    public static final class Clerk extends ContextGlue {
        /** @param shelf the context's */
        @Inject
        public Clerk(Shelf shelf) {
            super(shelf);
        }
    }
}
