package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.ApplicationContext;
import io.micronaut.runtime.event.annotation.EventListener;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * How {@link MicronautObjectContainer} delivers Micronaut events to glue, and how its lifetimes report what goes wrong
 * making glue: what a step class relies on when it listens for the events of its own scenario.
 */
class MicronautGlueEventsTest {

    /** An event the tests publish. */
    public record Ping(String text) {}

    /** Glue made for a lifetime other than by it, as a starter makes step classes, listening for pings. */
    public static final class Listening {
        final List<String> heard = Collections.synchronizedList(new ArrayList<>());

        @EventListener
        public void on(Ping ping) {
            heard.add(ping.text());
        }
    }

    /** Glue whose listener fails on a ping it cannot take. */
    public static final class FailingListener {
        final List<String> heard = new ArrayList<>();

        @EventListener
        public void on(Ping ping) {
            if (ping.text().startsWith("boom")) {
                throw new IllegalStateException("listener failed on " + ping.text());
            }
            heard.add(ping.text());
        }
    }

    /** Glue without listeners. */
    public static final class Silent {}

    @Test
    @SuppressWarnings("try") // entering a lifetime binds it to the publishing thread
    void glueHearsTheEventsPublishedWhileItsLifetimeOrOneItEnclosesRuns() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        ApplicationContext context;
        Listening featureGlue = new Listening();
        Listening scenarioGlue = new Listening();
        try (Lifetime run = container.open("run");
             Lifetime feature = run.open("feature")) {
            context = run.getInstance(ApplicationContext.class);
            MicronautObjectContainer.listen(feature, featureGlue);
            try (Lifetime scenario = feature.open("scenario")) {
                MicronautObjectContainer.listen(scenario, scenarioGlue);

                context.publishEvent(new Ping("outside"));
                try (Lifetime.Scope ignored = scenario.enter()) {
                    context.publishEvent(new Ping("in scenario"));
                }
                try (Lifetime.Scope ignored = feature.enter()) {
                    context.publishEvent(new Ping("in feature"));
                }
            }
            try (Lifetime.Scope ignored = feature.enter()) {
                context.publishEvent(new Ping("after the scenario"));
            }
        }

        assertThat(scenarioGlue.heard).containsExactly("in scenario");
        assertThat(featureGlue.heard).containsExactly("in scenario", "in feature", "after the scenario");
    }

    @Test
    @SuppressWarnings("try") // entering a lifetime binds it to the publishing thread
    void aLifetimeOnAnotherThreadDoesNotHearThisThreadsEvents() throws Exception {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        Listening glue = new Listening();
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            ApplicationContext context = run.getInstance(ApplicationContext.class);
            MicronautObjectContainer.listen(scenario, glue);
            try (Lifetime.Scope ignored = scenario.enter()) {
                Thread other = new Thread(() -> context.publishEvent(new Ping("other thread")));
                other.start();
                other.join();
                context.publishEvent(new Ping("this thread"));
            }
        }

        assertThat(glue.heard).containsExactly("this thread");
    }

    @Test
    @SuppressWarnings("try") // entering a lifetime binds it to the publishing thread
    void aFailingListenerFailsThePublisherWithItsOwnException() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            ApplicationContext context = run.getInstance(ApplicationContext.class);
            FailingListener glue = new FailingListener();
            MicronautObjectContainer.listen(scenario, glue);
            try (Lifetime.Scope ignored = scenario.enter()) {
                context.publishEvent(new Ping("fine"));
                assertThat(glue.heard).containsExactly("fine");
                assertThatThrownBy(() -> context.publishEvent(new Ping("boom")))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("listener failed on boom");
            }
        }
    }

    @Test
    void listenRefusesAClosedOrForeignLifetimeAndIgnoresGlueWithoutListeners() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        Lifetime closed;
        try (Lifetime run = container.open("run")) {
            MicronautObjectContainer.listen(run, new Silent());
            closed = run.open("scenario");
            closed.close();
            assertThatThrownBy(() -> MicronautObjectContainer.listen(closed, new Listening()))
                    .isInstanceOf(IllegalStateException.class);
        }

        Lifetime foreign = new ForeignContainer().open("run");
        assertThatThrownBy(() -> MicronautObjectContainer.listen(foreign, new Listening()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not a lifetime of a MicronautObjectContainer");
    }

    /** Two singletons of one type, neither primary. */
    public interface Clock {}

    @Singleton
    public static final class SystemClock implements Clock {}

    @Singleton
    public static final class FixedClock implements Clock {}

    /** Glue whose constructor fails. */
    public static final class Exploding {
        public Exploding() {
            throw new IllegalArgumentException("cannot make this glue");
        }
    }

    /** Glue whose constructor fails with a checked exception. */
    public static final class CheckedExploding {
        public CheckedExploding() throws Exception {
            throw new Exception("checked failure");
        }
    }

    @Test
    void reportsAmbiguousBeansAndGlueConstructorFailuresAsTheyHappened() {
        MicronautObjectContainer container = MicronautObjectContainer.standalone("test");
        container.addClass(Exploding.class);
        container.addClass(CheckedExploding.class);
        try (Lifetime run = container.open("run");
             Lifetime scenario = run.open("scenario")) {
            assertThatThrownBy(() -> scenario.getInstance(Clock.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Multiple Micronaut")
                    .hasMessageContaining(Clock.class.getName());
            assertThatThrownBy(() -> scenario.getInstance(Exploding.class))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("cannot make this glue");
            assertThatThrownBy(() -> scenario.getInstance(CheckedExploding.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(CheckedExploding.class.getName())
                    .hasRootCauseMessage("checked failure");
        }
    }

    /** A container of another framework, whose lifetimes {@link MicronautObjectContainer#listen} refuses. */
    private static final class ForeignContainer implements ObjectContainer {
        @Override
        public void addClass(Class<?> glueClass) {}

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public Lifetime open(String scope) {
            return new Lifetime() {
                @Override
                public <T> T getInstance(Class<T> type) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public <T> Optional<T> findInstance(Class<T> type) {
                    return Optional.empty();
                }

                @Override
                public <T> void addInstance(Class<T> type, T instance) {}

                @Override
                public void onClose(AutoCloseable resource) {}

                @Override
                public Lifetime open(String childScope) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public void close() {}
            };
        }
    }
}
