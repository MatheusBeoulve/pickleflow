package io.github.pickleflow.injection.tck;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The injection contract: what every {@link ObjectContainer} and its {@link Lifetime}s do, whatever framework is
 * behind them. An implementation's test extends this class and gives a new, empty container for each test; the
 * framework then constructs the fixture glue nested here, which takes its dependencies through an {@link Inject}
 * constructor and is disposed of through {@link PreDestroy} or {@link AutoCloseable}.
 *
 * <pre>{@code
 * class CdiObjectContainerContractTest extends InjectionContract {
 *     @Override
 *     protected ObjectContainer newContainer() {
 *         return new CdiObjectContainer();
 *     }
 * }
 * }</pre>
 *
 * <p>Lifetimes are opened as a run opens them: {@code run}, then {@code feature}, then {@code scenario}. Which scope
 * an object of the framework's own lives in is the framework's decision, so the contract checks no sharing of
 * objects the framework makes, only of objects it was given.</p>
 */
public abstract class InjectionContract {

    /**
     * @return a new container, told nothing yet
     */
    protected abstract ObjectContainer newContainer();

    // ------------------------------------------------------------------------------------------------------------
    // What the container is given
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void anInstanceGivenToTheContainerIsFoundInEveryLifetime() {
        ObjectContainer container = newContainer();
        Settings settings = new Settings("shop");
        container.addInstance(Settings.class, settings);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             Lifetime scenario = feature.open("scenario")) {
            assertThat(run.getInstance(Settings.class)).isSameAs(settings);
            assertThat(feature.getInstance(Settings.class)).isSameAs(settings);
            assertThat(scenario.getInstance(Settings.class)).isSameAs(settings);
            assertThat(scenario.findInstance(Settings.class)).containsSame(settings);
        }
    }

    @Test
    void theContainerIsToldNothingOnceALifetimeIsOpen() {
        ObjectContainer container = newContainer();
        Lifetime run = container.open("run");
        try {
            assertThatThrownBy(() -> container.addClass(Counter.class)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> container.addInstance(Settings.class, new Settings("late")))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            run.close();
        }
    }

    @Test
    void aGivenInstanceIsFoundByATypeItIsAssignableTo() {
        ObjectContainer container = newContainer();
        English english = new English();
        container.addInstance(English.class, english);

        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            assertThat(scenario.getInstance(Greeting.class)).isSameAs(english);
            assertThat(scenario.findInstance(Greeting.class)).containsSame(english);
        }
    }

    @Test
    void aGivenInstanceIsFoundByATypeItIsAssignableToInTheLifetimeItWasGiven() {
        ObjectContainer container = newContainer();
        English english = new English();

        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            scenario.addInstance(English.class, english);

            assertThat(scenario.getInstance(Greeting.class)).isSameAs(english);
            assertThat(scenario.findInstance(Greeting.class)).containsSame(english);
        }
    }

    @Test
    void twoGivenInstancesOfAWantedTypeAreAmbiguous() {
        ObjectContainer container = newContainer();
        container.addInstance(English.class, new English());
        container.addInstance(French.class, new French());

        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            assertThatThrownBy(() -> scenario.getInstance(Greeting.class)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> scenario.findInstance(Greeting.class))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void aTypeNothingGivesIsNotFound() {
        ObjectContainer container = newContainer();
        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            assertThatThrownBy(() -> scenario.getInstance(Greeting.class))
                    .isInstanceOf(NoSuchElementException.class);
            assertThat(scenario.findInstance(Greeting.class)).isEmpty();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // What a lifetime is given
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void anInstanceGivenToALifetimeHidesAnEnclosingOneAndIsSeenOnlyFromItAndWithinIt() {
        ObjectContainer container = newContainer();
        Settings everywhere = new Settings("everywhere");
        Settings ownFeature = new Settings("feature");
        container.addInstance(Settings.class, everywhere);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             Lifetime sibling = run.open("feature")) {
            feature.addInstance(Settings.class, ownFeature);
            try (Lifetime scenario = feature.open("scenario"); Lifetime other = sibling.open("scenario")) {
                assertThat(scenario.getInstance(Settings.class)).isSameAs(ownFeature);
                assertThat(feature.getInstance(Settings.class)).isSameAs(ownFeature);
                assertThat(run.getInstance(Settings.class)).isSameAs(everywhere);
                assertThat(other.getInstance(Settings.class)).isSameAs(everywhere);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // What the framework makes
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void theFrameworkMakesGlueWithWhatItWasGiven() {
        ObjectContainer container = newContainer();
        Settings settings = new Settings("shop");
        container.addClass(Steps.class);
        container.addInstance(Settings.class, settings);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             Lifetime scenario = feature.open("scenario")) {
            assertThat(scenario.getInstance(Steps.class).settings).isSameAs(settings);
        }
    }

    @Test
    void glueGetsWhatItsLifetimeWouldGiveNotWhatAnEnclosingOneWasGiven() {
        ObjectContainer container = newContainer();
        Settings everywhere = new Settings("everywhere");
        Settings own = new Settings("scenario");
        container.addClass(Steps.class);
        container.addInstance(Settings.class, everywhere);

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             Lifetime scenario = feature.open("scenario")) {
            scenario.addInstance(Settings.class, own);
            Lifetime.Scope entered = scenario.enter();
            try {
                assertThat(scenario.getInstance(Steps.class).settings).isSameAs(own);
            } finally {
                entered.close();
            }
        }
    }

    @Test
    void findingMakesNoGlue() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        container.addClass(Made.class);
        container.addInstance(Journal.class, journal);

        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            scenario.findInstance(Made.class);

            assertThat(journal.entries()).doesNotContain("made");
        }
    }

    @Test
    void resourcesCloseAfterTheObjectsTheFrameworkMadeForTheLifetime() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        container.addClass(Session.class);
        container.addInstance(Journal.class, journal);

        try (Lifetime run = container.open("run")) {
            Lifetime scenario = run.open("scenario");
            scenario.onClose(() -> journal.add("resource closed"));
            scenario.getInstance(Session.class);
            scenario.close();

            assertThat(journal.entries()).containsExactly("session disposed", "resource closed");
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Closing
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void resourcesCloseInTheReverseOrderTheyWereHandedOver() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        Lifetime run = container.open("run");
        run.onClose(() -> journal.add("first"));
        run.onClose(() -> journal.add("second"));

        run.close();

        assertThat(journal.entries()).containsExactly("second", "first");
    }

    @Test
    void closingALifetimeClosesTheLifetimesOpenedFromItFirst() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        Lifetime run = container.open("run");
        Lifetime feature = run.open("feature");
        Lifetime scenario = feature.open("scenario");
        run.onClose(() -> journal.add("run"));
        feature.onClose(() -> journal.add("feature"));
        scenario.onClose(() -> journal.add("scenario"));

        run.close();

        assertThat(journal.entries()).containsExactly("scenario", "feature", "run");
    }

    @Test
    void closingAgainDoesNothing() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        Lifetime run = container.open("run");
        run.onClose(() -> journal.add("closed"));

        run.close();
        run.close();

        assertThat(journal.entries()).containsExactly("closed");
    }

    @Test
    void anInstanceGivenToALifetimeIsNotClosedWithIt() {
        ObjectContainer container = newContainer();
        Journal journal = new Journal();
        Lifetime run = container.open("run");
        run.addInstance(Resource.class, new Resource(journal));

        run.close();

        assertThat(journal.entries()).isEmpty();
    }

    @Test
    void aClosedLifetimeRefusesEverything() {
        ObjectContainer container = newContainer();
        container.addInstance(Settings.class, new Settings("shop"));
        Lifetime run = container.open("run");
        Lifetime scenario = run.open("scenario");
        scenario.close();

        assertThatThrownBy(() -> scenario.getInstance(Settings.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> scenario.findInstance(Settings.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> scenario.addInstance(Settings.class, new Settings("late")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> scenario.onClose(() -> { })).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> scenario.open("scenario")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(scenario::enter).isInstanceOf(IllegalStateException.class);
        run.close();
    }

    @Test
    void enteringALifetimeGivesAGuardThatClosesMoreThanOnce() {
        ObjectContainer container = newContainer();
        try (Lifetime run = container.open("run"); Lifetime scenario = run.open("scenario")) {
            Lifetime.Scope entered = scenario.enter();
            entered.close();
            entered.close();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Lifetimes side by side
    // ------------------------------------------------------------------------------------------------------------

    @Test
    void lifetimesOpenedFromOneLifetimeRunSideBySide()
            throws InterruptedException, ExecutionException, TimeoutException {
        ObjectContainer container = newContainer();
        container.addClass(Steps.class);
        int scenarios = 16;

        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature");
             ExecutorService threads = Executors.newFixedThreadPool(scenarios)) {
            CountDownLatch together = new CountDownLatch(scenarios);
            List<Future<Boolean>> seen = new ArrayList<>();
            for (int i = 0; i < scenarios; i++) {
                Settings own = new Settings("scenario " + i);
                seen.add(threads.submit(() -> {
                    together.countDown();
                    if (!together.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("the scenarios never ran together");
                    }
                    try (Lifetime scenario = feature.open("scenario")) {
                        Lifetime.Scope entered = scenario.enter();
                        try {
                            scenario.addInstance(Settings.class, own);
                            return scenario.getInstance(Settings.class) == own
                                    && scenario.getInstance(Steps.class).settings == own;
                        } finally {
                            entered.close();
                        }
                    }
                }));
            }
            for (Future<Boolean> each : seen) {
                assertThat(each.get(30, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Fixtures: public, for the framework to make
    // ------------------------------------------------------------------------------------------------------------

    /** Settings a run gives. */
    public static final class Settings {
        private final String name;

        /** @param name what tells one from another */
        public Settings(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return "Settings(" + name + ")";
        }
    }

    /** A type two given instances are assignable to. */
    public interface Greeting {
        /** @return the greeting */
        String text();
    }

    /** A greeting. */
    public static final class English implements Greeting {
        @Override
        public String text() {
            return "hello";
        }
    }

    /** Another greeting. */
    public static final class French implements Greeting {
        @Override
        public String text() {
            return "bonjour";
        }
    }

    /** What happened, in order: given to the container, and so to glue. */
    public static final class Journal {
        private final List<String> entries = new ArrayList<>();

        /** @param entry what happened */
        public synchronized void add(String entry) {
            entries.add(entry);
        }

        /** @return what happened, in order */
        public synchronized List<String> entries() {
            return List.copyOf(entries);
        }
    }

    /** Glue taking no dependency. */
    public static final class Counter {
        /** Made by the framework. */
        public Counter() {
            // nothing to take
        }
    }

    /** Glue taking what the run gives. */
    public static final class Steps {
        final Settings settings;

        /** @param settings given by the run */
        @Inject
        public Steps(Settings settings) {
            this.settings = settings;
        }
    }

    /** Glue telling the journal it was made. */
    public static final class Made {
        /** @param journal told it was made */
        @Inject
        public Made(Journal journal) {
            journal.add("made");
        }
    }

    /** Glue the framework disposes of, telling the journal once. */
    public static final class Session implements AutoCloseable {
        private final Journal journal;
        private boolean disposed;

        /** @param journal told it was disposed of */
        @Inject
        public Session(Journal journal) {
            this.journal = journal;
        }

        @Override
        @PreDestroy
        public synchronized void close() {
            if (!disposed) {
                disposed = true;
                journal.add("session disposed");
            }
        }
    }

    /** A closeable given to a lifetime, telling the journal when closed. */
    public static final class Resource implements AutoCloseable {
        private final Journal journal;

        /** @param journal told it was closed */
        public Resource(Journal journal) {
            this.journal = journal;
        }

        @Override
        public void close() {
            journal.add("resource closed");
        }
    }
}
