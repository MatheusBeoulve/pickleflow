package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.reporting.RunAccumulator;
import io.github.pickleflow.reporting.RunSnapshot;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.events.EventsReporter;
import io.github.pickleflow.reporting.teamcity.TeamCityReporter;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reporters' sessions, told of a JVM run's events through {@link InterchangeEvents}, as a runner tells them. */
final class Sessions {

    private Sessions() {
    }

    /** As the runner opens a reporter's session: with the configuration of the run's lifetime. */
    static Report open(Reporter reporter, Lifetime lifetime) {
        ReportSettings settings = lifetime.findInstance(Configuration.class)
                .map(Sessions::settings)
                .orElse(settings(Map.of()));
        return new Report(reporter.open(settings));
    }

    static Report teamCity(PrintStream out) {
        return new Report(new TeamCityReporter(out).open(settings(Map.of())));
    }

    static Report teamCityTree(PrintStream out) {
        return new Report(new TeamCityReporter(out).open(settings(Map.of(TeamCityReporter.STEPS_KEY, "true"))));
    }

    static Report events(PrintStream out) {
        return new Report(new EventsReporter(out, name -> null).open(settings(Map.of(EventsReporter.FILE_KEY, "-"))));
    }

    static Report events(Path file) {
        return new Report(new EventsReporter(System.out, name -> null).open(
                settings(Map.of(EventsReporter.FILE_KEY, file.toString()))));
    }

    /** As the runner reads a reporter's settings: from the run's configuration. */
    static ReportSettings settings(Configuration configuration) {
        return new ReportSettings() {
            @Override
            public Optional<String> get(String key) {
                return configuration.get(key, String.class);
            }

            @Override
            public List<String> list(String key) {
                return configuration.getList(key, String.class);
            }
        };
    }

    static ReportSettings settings(Map<String, String> values) {
        return new ReportSettings() {
            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(values.get(key));
            }

            @Override
            public List<String> list(String key) {
                return List.of();
            }
        };
    }

    static Recorder recorder() {
        return new Recorder();
    }

    /** A reporter's session, told of a JVM run's events as the runner tells it, and closed with the run. */
    static final class Report implements EventListener, AutoCloseable {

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

    /** A {@link RunAccumulator}, told of a JVM run's events. */
    static final class Recorder {

        private final RunAccumulator accumulator = new RunAccumulator();
        private final InterchangeEvents events = new InterchangeEvents(accumulator::record);

        void record(Event event) {
            events.on(event);
        }

        Optional<RunSnapshot> snapshot() {
            return accumulator.snapshot();
        }
    }
}
