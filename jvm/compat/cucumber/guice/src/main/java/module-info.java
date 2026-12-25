import com.google.inject.Module;
import io.github.pickleflow.compat.cucumber.guice.CucumberScenarioScopeModule;

/**
 * cucumber-guice compatibility: every scenario's glue from the injector an {@code InjectorSource} gives, and
 * {@code @ScenarioScoped} kept to PickleFlow's scenario.
 */
module io.github.pickleflow.compat.cucumber.guice {
    requires transitive io.github.pickleflow.compat.cucumber.runtime;
    requires transitive io.github.pickleflow.injection.guice;
    requires transitive io.cucumber.guice;
    requires io.github.pickleflow.platform.api;

    exports io.github.pickleflow.compat.cucumber.guice;

    provides Module with CucumberScenarioScopeModule;
}
