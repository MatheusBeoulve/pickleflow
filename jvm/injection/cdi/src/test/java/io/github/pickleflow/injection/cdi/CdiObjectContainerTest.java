package io.github.pickleflow.injection.cdi;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.se.SeContainerInitializer;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CdiObjectContainerTest {

    static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    @BeforeEach
    void clear() {
        EVENTS.clear();
    }

    private static ObjectContainer container(Class<?>... beans) {
        return new CdiObjectContainer(() -> SeContainerInitializer.newInstance()
                .disableDiscovery()
                .addBeanClasses(beans));
    }

    @Test
    void eachScenarioHasAContainerOfItsOwn() {
        ObjectContainer container = container(Belly.class);
        container.addClass(BellySteps.class);
        try (Lifetime run = container.open("run")) {
            int first;
            try (Lifetime scenario = run.open("scenario")) {
                BellySteps steps = scenario.getInstance(BellySteps.class);
                first = steps.belly.number();
                assertThat(scenario.getInstance(Belly.class).number()).isEqualTo(first);
                assertThat(scenario.getInstance(BellySteps.class).belly.number()).isEqualTo(first);
            }
            assertThat(EVENTS).contains("belly " + first + " destroyed");
            try (Lifetime scenario = run.open("scenario")) {
                assertThat(scenario.getInstance(Belly.class).number()).isNotEqualTo(first);
            }
        }
    }

    @Test
    void scenariosRunningTogetherRunContainersTogether() {
        ObjectContainer container = container(Belly.class);
        try (Lifetime run = container.open("run");
             Lifetime first = run.open("scenario");
             Lifetime second = run.open("scenario")) {
            Belly firstBelly = first.getInstance(Belly.class);
            Belly secondBelly = second.getInstance(Belly.class);
            assertThat(firstBelly.number()).isNotEqualTo(secondBelly.number());
            assertThat(first.getInstance(Belly.class).number()).isEqualTo(firstBelly.number());
        }
    }

    @Test
    void glueThatIsNoBeanIsAddedOneMadeForEachLookup() {
        ObjectContainer container = container(Belly.class);
        container.addClass(WaiterSteps.class);
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            WaiterSteps waiter = scenario.getInstance(WaiterSteps.class);
            assertThat(waiter.belly).isNotNull();
            assertThat(scenario.getInstance(WaiterSteps.class)).isNotSameAs(waiter);
        }
        assertThat(EVENTS).contains("waiter destroyed");
    }

    @Test
    void whatPickleFlowGaveComesFirstAndIsInjected() {
        ObjectContainer container = container(Belly.class); // Weld starts no container without a bean class
        container.addInstance(Settings.class, new Settings("from the run"));
        container.addClass(SettingsSteps.class);
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            Clock clock = new Clock();
            scenario.addInstance(Clock.class, clock);
            assertThat(scenario.getInstance(Settings.class).text()).isEqualTo("from the run");
            SettingsSteps steps = scenario.getInstance(SettingsSteps.class);
            assertThat(steps.settings.text()).isEqualTo("from the run");
            assertThat(steps.clock).isSameAs(clock);
        }
    }

    @Test
    void aTypeThatIsNoBeanIsMadeUnmanagedOnceForTheLifetime() {
        ObjectContainer container = container(Belly.class);
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            Diner diner = scenario.getInstance(Diner.class);
            assertThat(diner.belly).isNotNull();
            assertThat(scenario.getInstance(Diner.class)).isSameAs(diner);
            assertThatThrownBy(() -> scenario.getInstance(Unbound.class))
                    .isInstanceOf(NoSuchElementException.class);
        }
        assertThat(EVENTS).contains("diner made", "diner destroyed");
    }

    @Test
    void findingStartsNoContainerAndAClosedLifetimeLooksNothingUp() {
        ObjectContainer container = container(Belly.class, NamedBean.class);
        Lifetime ended;
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            assertThat(scenario.findInstance(Belly.class)).isEmpty();
            assertThat(EVENTS).isEmpty();
            scenario.getInstance(Belly.class);
            assertThat(scenario.findInstance(Belly.class)).isPresent();
            assertThat(scenario.findInstance("greeter")).isPresent();
            assertThat(scenario.findInstance("nobody")).isEmpty();
            ended = scenario;
        }
        assertThatThrownBy(() -> ended.getInstance(Belly.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> container.addClass(Belly.class)).isInstanceOf(IllegalStateException.class);
    }

    @ApplicationScoped
    public static class Belly {
        private static int made;
        private int number;

        @PostConstruct
        void made() {
            synchronized (Belly.class) {
                number = ++made;
            }
        }

        @PreDestroy
        void destroyed() {
            EVENTS.add("belly " + number + " destroyed");
        }

        public int number() {
            return number;
        }
    }

    public static class BellySteps {
        @Inject
        Belly belly;
    }

    public static class WaiterSteps {
        @Inject
        Belly belly;

        @PreDestroy
        void destroyed() {
            EVENTS.add("waiter destroyed");
        }
    }

    public record Settings(String text) {}

    public static final class Clock {}

    public static class SettingsSteps {
        @Inject
        Settings settings;

        @Inject
        Clock clock;
    }

    public static class Diner {
        @Inject
        Belly belly;

        @PostConstruct
        void made() {
            EVENTS.add("diner made");
        }

        @PreDestroy
        void destroyed() {
            EVENTS.add("diner destroyed");
        }
    }

    public interface Unbound {}

    @Named("greeter")
    @ApplicationScoped
    public static class NamedBean {}
}
