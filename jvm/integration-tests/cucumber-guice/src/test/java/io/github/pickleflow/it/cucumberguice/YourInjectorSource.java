package io.github.pickleflow.it.cucumberguice;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Scopes;
import com.google.inject.Stage;
import io.cucumber.guice.CucumberModules;
import io.cucumber.guice.InjectorSource;
import io.cucumber.guice.ScenarioScoped;

public class YourInjectorSource implements InjectorSource {

    @Override
    public Injector getInjector() {
        return Guice.createInjector(Stage.PRODUCTION, CucumberModules.createScenarioModule(), new AbstractModule() {
            @Override
            protected void configure() {
                bind(Basket.class).in(ScenarioScoped.class);
                bind(Till.class).in(Scopes.SINGLETON);
                bind(Greeting.class).toInstance(() -> "Welcome to the shop");
            }
        });
    }
}
