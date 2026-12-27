package io.github.pickleflow.compat.cucumber.guice;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.google.inject.Scopes;
import io.cucumber.guice.CucumberModules;
import io.cucumber.guice.InjectorSource;
import io.cucumber.guice.ScenarioScoped;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Status;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CucumberGuiceConfigurerTest {

    @Test
    void aScopesGlueComesFromTheSourcesInjectorInsideCucumbersScenarioScope() {
        try (Lifetime run = new GuiceObjectContainer().open("run")) {
            Basket first;
            Lifetime ended;
            try (Lifetime scenario = run.open("scenario")) {
                Lifetime configured = configure(new CucumberGuiceConfigurer(ShopSource.class), scenario);
                ShopSteps steps = configured.getInstance(ShopSteps.class);
                first = steps.basket.get();
                assertThat(configured.getInstance(ShopSteps.class)).isSameAs(steps);
                assertThat(steps.basket.get()).isSameAs(first);
                ended = configured;
            }
            assertThatThrownBy(() -> ended.getInstance(ShopSteps.class)).isInstanceOf(IllegalStateException.class);
            try (Lifetime scenario = run.open("scenario")) {
                Lifetime configured = configure(new CucumberGuiceConfigurer(ShopSource.class), scenario);
                assertThat(configured.getInstance(ShopSteps.class).basket.get()).isNotSameAs(first);
            }
        }
    }

    @Test
    void scopesRunningTogetherEachHaveAnInjectorAndThoseThatEndedGiveTheirsOn() {
        try (Lifetime run = new GuiceObjectContainer().open("run")) {
            Till firstTill;
            Till secondTill;
            Lifetime first = run.open("scenario");
            Lifetime second = run.open("scenario");
            try (first; second) {
                firstTill = configure(new CucumberGuiceConfigurer(TillSource.class), first).getInstance(Till.class);
                secondTill = configure(new CucumberGuiceConfigurer(TillSource.class), second).getInstance(Till.class);
                assertThat(secondTill).isNotSameAs(firstTill);
            }
            try (Lifetime third = run.open("scenario")) {
                Till thirdTill = configure(new CucumberGuiceConfigurer(TillSource.class), third).getInstance(Till.class);
                assertThat(thirdTill).isIn(firstTill, secondTill);
            }
        }
    }

    @Test
    void whatPickleFlowGivesTheScopeComesBeforeTheInjector() {
        try (Lifetime run = new GuiceObjectContainer().open("run")) {
            Basket given = new Basket();
            run.addInstance(Basket.class, given);
            try (Lifetime scenario = run.open("scenario")) {
                Lifetime configured = configure(new CucumberGuiceConfigurer(ShopSource.class), scenario);
                assertThat(configured.getInstance(Basket.class)).isSameAs(given);
                Basket own = new Basket();
                configured.addInstance(Basket.class, own);
                assertThat(configured.getInstance(Basket.class)).isSameAs(own);
                assertThat(configured.findInstance(Unbound.class)).isEmpty();
            }
        }
    }

    interface Greeting {}

    static final class English implements Greeting {}

    static final class French implements Greeting {}

    @Test
    void addedInstanceSupportsAssignableLookupAndRejectsAmbiguity() {
        try (Lifetime run = new GuiceObjectContainer().open("run");
             Lifetime scenario = run.open("scenario")) {
            Lifetime configured = configure(new CucumberGuiceConfigurer(ShopSource.class), scenario);
            English english = new English();
            configured.addInstance(English.class, english);

            assertThat(configured.getInstance(Greeting.class)).isSameAs(english);
            assertThat(configured.findInstance(Greeting.class)).containsSame(english);

            configured.addInstance(French.class, new French());
            assertThatThrownBy(() -> configured.getInstance(Greeting.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Multiple instances match");
            assertThatThrownBy(() -> configured.findInstance(Greeting.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Multiple instances match");
        }
    }

    @Test
    void anInjectorWithoutCucumbersScenarioScopeIsRefused() {
        try (Lifetime run = new GuiceObjectContainer().open("run");
             Lifetime scenario = run.open("scenario")) {
            assertThatThrownBy(() -> configure(new CucumberGuiceConfigurer(PlainSource.class), scenario))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("CucumberModules.createScenarioModule()");
        }
        assertThatThrownBy(() -> new CucumberGuiceConfigurer(Basket.class))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cucumbersScenarioScopeIsPickleFlowsScenarioWithoutAnInjectorSource() {
        GuiceObjectContainer container = new GuiceObjectContainer(List.of(new CucumberScenarioScopeModule()));
        container.addClass(ScopedSteps.class);
        try (Lifetime run = container.open("run")) {
            ScopedSteps first;
            try (Lifetime scenario = run.open("scenario")) {
                first = scenario.getInstance(ScopedSteps.class);
                assertThat(scenario.getInstance(ScopedSteps.class)).isSameAs(first);
            }
            try (Lifetime scenario = run.open("scenario")) {
                assertThat(scenario.getInstance(ScopedSteps.class)).isNotSameAs(first);
            }
        }
    }

    @Test
    void theStandaloneStarterFindsTheScopeModuleAsAGuiceModule() {
        assertThat(ServiceLoader.load(Module.class).stream()
                .anyMatch(provider -> provider.type() == CucumberScenarioScopeModule.class)).isTrue();
    }

    private static Lifetime configure(CucumberGuiceConfigurer configurer, Lifetime lifetime) {
        FakeScope scope = new FakeScope(lifetime);
        configurer.configure(scope);
        assertThat(scope.replaced).isNotNull();
        return scope.lifetime();
    }

    private static final class FakeScope implements ConfigurationScope {
        private final Lifetime original;
        @Nullable Lifetime replaced;

        FakeScope(Lifetime original) {
            this.original = original;
        }

        @Override
        public Node node() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Lifetime lifetime() {
            return replaced != null ? replaced : original;
        }

        @Override
        public @Nullable Status status() {
            return null;
        }

        @Override
        public @Nullable Throwable failure() {
            return null;
        }

        @Override
        public void onRunEnd(AutoCloseable resource) {
            // configured directly, with no run to end
        }

        @Override
        public void runIn(Lifetime lifetime) {
            original.onClose(lifetime);
            replaced = lifetime;
        }
    }

    public static final class Basket {
        public Basket() {}
    }

    public static final class Till {
        public Till() {}
    }

    public interface Unbound {}

    @ScenarioScoped
    public static final class ShopSteps {
        final Provider<Basket> basket;

        @Inject
        public ShopSteps(Provider<Basket> basket) {
            this.basket = basket;
        }
    }

    @ScenarioScoped
    public static final class ScopedSteps {
        @Inject
        public ScopedSteps() {}
    }

    public static final class ShopSource implements InjectorSource {
        @Override
        public Injector getInjector() {
            return Guice.createInjector(CucumberModules.createScenarioModule(), new AbstractModule() {
                @Override
                protected void configure() {
                    bind(Basket.class).in(ScenarioScoped.class);
                }
            });
        }
    }

    public static final class TillSource implements InjectorSource {
        @Override
        public Injector getInjector() {
            return Guice.createInjector(CucumberModules.createScenarioModule(), new AbstractModule() {
                @Override
                protected void configure() {
                    bind(Till.class).in(Scopes.SINGLETON);
                }
            });
        }
    }

    public static final class PlainSource implements InjectorSource {
        @Override
        public Injector getInjector() {
            return Guice.createInjector();
        }
    }
}
