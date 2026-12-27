package io.github.pickleflow.starter.standalone;

import com.google.inject.AbstractModule;
import com.google.inject.Singleton;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import org.junit.jupiter.api.AfterEach;

class GuiceScenariosConfigurerContractTest extends ConfigurerContract {

    @AfterEach
    void clearInjectors() {
        GuiceScenariosConfigurer.clearCache();
    }

    @Override
    protected Lifetime newRunLifetime() {
        return new GuiceObjectContainer().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return new GuiceScenariosConfigurer(ShelfScenarios.class);
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }

    @Override
    protected Class<? extends ContextGlue> glue() {
        return Clerk.class;
    }

    /** What only the injector of {@link ShelfScenarios} gives: the run's cannot make an interface. */
    public interface Shelf {}

    /** The shelf the module binds. */
    @Singleton
    public static final class WoodenShelf implements Shelf {}

    /** Binds the shelf. */
    public static final class ShelfModule extends AbstractModule {
        @Override
        protected void configure() {
            bind(Shelf.class).to(WoodenShelf.class);
        }
    }

    /** The scenarios run with the shelf's injector. */
    @GuiceScenarios(modules = ShelfModule.class)
    public static final class ShelfScenarios {}

    /** Glue taking what only the context gives, which the context does not hold. */
    public static final class Clerk extends ContextGlue {
        /** @param shelf the context's */
        public Clerk(Shelf shelf) {
            super(shelf);
        }
    }
}
