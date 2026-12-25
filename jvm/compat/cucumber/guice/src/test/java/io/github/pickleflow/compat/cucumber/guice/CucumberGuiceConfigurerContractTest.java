package io.github.pickleflow.compat.cucumber.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import io.cucumber.guice.CucumberModules;
import io.cucumber.guice.InjectorSource;
import io.cucumber.guice.ScenarioScoped;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;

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

    /** What only the source's injector gives: an interface Guice cannot build by itself. */
    public interface Shelf {}

    /** The shelf the injector binds. */
    public static final class WoodenShelf implements Shelf {}

    /** An injector binding a shelf for each scenario. */
    public static final class ShelfSource implements InjectorSource {
        @Override
        public Injector getInjector() {
            return Guice.createInjector(CucumberModules.createScenarioModule(), new AbstractModule() {
                @Override
                protected void configure() {
                    bind(Shelf.class).to(WoodenShelf.class).in(ScenarioScoped.class);
                }
            });
        }
    }
}
