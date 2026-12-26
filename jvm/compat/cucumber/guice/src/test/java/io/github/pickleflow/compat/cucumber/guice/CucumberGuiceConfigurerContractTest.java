package io.github.pickleflow.compat.cucumber.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Scopes;
import io.cucumber.guice.CucumberModules;
import io.cucumber.guice.InjectorSource;
import io.cucumber.guice.ScenarioScoped;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import jakarta.inject.Inject;

class CucumberGuiceConfigurerContractTest extends ConfigurerContract {

    @Override
    protected Lifetime newRunLifetime() {
        return new GuiceObjectContainer().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return new CucumberGuiceConfigurer(ShelfSource.class);
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }

    @Override
    protected Class<? extends ContextGlue> glue() {
        return Clerk.class;
    }

    @Override
    protected boolean disposesGlue() {
        return false;
    }

    /** Glue taking what only the context gives, scenario scoped, as cucumber-guice has glue live for a scenario. */
    @ScenarioScoped
    public static final class Clerk extends ContextGlue {
        /** @param shelf the context's */
        @Inject
        public Clerk(Shelf shelf) {
            super(shelf);
        }
    }

    /** What only the source's injector gives: an interface Guice cannot build by itself. */
    public interface Shelf {}

    /** The shelf the injector binds. */
    public static final class WoodenShelf implements Shelf {}

    /** An injector binding one shelf. */
    public static final class ShelfSource implements InjectorSource {
        @Override
        public Injector getInjector() {
            return Guice.createInjector(CucumberModules.createScenarioModule(), new AbstractModule() {
                @Override
                protected void configure() {
                    bind(Shelf.class).to(WoodenShelf.class).in(Scopes.SINGLETON);
                }
            });
        }
    }
}
