package io.github.pickleflow.compat.cucumber.guice;

import com.google.inject.AbstractModule;
import io.cucumber.guice.ScenarioScoped;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;

/**
 * Keeps what cucumber-guice's {@link ScenarioScoped} marks to PickleFlow's scenario, as cucumber-guice keeps it to
 * Cucumber's, where glue comes from PickleFlow's Guice container: a run with no {@code InjectorSource}. Found by
 * {@link java.util.ServiceLoader} as a Guice module.
 */
public final class CucumberScenarioScopeModule extends AbstractModule {

    /** Creates the module, for {@link java.util.ServiceLoader}. */
    public CucumberScenarioScopeModule() {}

    @Override
    protected void configure() {
        bindScope(ScenarioScoped.class, GuiceObjectContainer.lifetimeScope("scenario"));
    }
}
