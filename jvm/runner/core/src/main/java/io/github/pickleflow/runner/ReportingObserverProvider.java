package io.github.pickleflow.runner;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.function.Function;

/**
 * {@link ObserverProvider} writing a run's reports: each {@link ServiceLoader}-discovered {@link Reporter} the run's
 * configuration enables, as {@link Reporter} says which, told of the run's events as interchange events.
 *
 * <p>Each reporter's session is opened with the configuration of the run's {@link Lifetime}, when it has one, and
 * closed with the run.</p>
 */
@ServiceProvider(ObserverProvider.class)
public final class ReportingObserverProvider implements ObserverProvider {

    /** Creates a new reporting observer provider for {@link ServiceLoader}. */
    public ReportingObserverProvider() {
    }

    @Override
    public List<Function<Lifetime, @Nullable EventListener>> observers(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        ReportSettings settings = new ConfigurationSettings(configuration);
        return Reporters.enabled(loader, settings).stream()
                .<Function<Lifetime, @Nullable EventListener>>map(reporter -> lifetime -> open(reporter, lifetime,
                        settings))
                .toList();
    }

    private static EventListener open(Reporter reporter, Lifetime lifetime, ReportSettings fallback) {
        ReportSettings settings = lifetime.findInstance(Configuration.class)
                .<ReportSettings>map(ConfigurationSettings::new)
                .orElse(fallback);
        return new Report(reporter.open(settings));
    }

    /** A reporter's session, told of the run's events as interchange events, and closed with the run. */
    private static final class Report implements EventListener, AutoCloseable {
        private final ReportSession session;
        private final InterchangeEvents events;

        Report(ReportSession session) {
            this.session = session;
            this.events = new InterchangeEvents(session::on);
        }

        @Override
        public void on(Event event) {
            events.on(event);
        }

        @Override
        public void close() {
            session.close();
        }
    }
}
