package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.reporting.ConsoleListener;
import io.github.pickleflow.reporting.CucumberJsonListener;
import io.github.pickleflow.reporting.EventsListener;
import io.github.pickleflow.reporting.JUnitXmlListener;
import io.github.pickleflow.reporting.ResultsListener;
import io.github.pickleflow.reporting.TeamCityListener;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiFunction;

/** Reports, told of a JVM run's events through {@link InterchangeEvents}, as a runner tells them. */
final class Sessions {

    private Sessions() {
    }

    static Report console(Appendable out) {
        return new Report(new ConsoleListener(out), null);
    }

    static Report teamCity(Appendable out) {
        return new Report(new TeamCityListener(out, TeamCityListener.Detail.SCENARIOS), null);
    }

    static Report teamCityTree(Appendable out) {
        return new Report(new TeamCityListener(out, TeamCityListener.Detail.AROUNDS), null);
    }

    static Report teamCity(Appendable out, TeamCityListener.Detail detail) {
        return new Report(new TeamCityListener(out, detail), null);
    }

    static Report events(Appendable out) {
        return new Report(new EventsListener(out, null), null);
    }

    static Report events(Path file) {
        return toFile(file, EventsListener::new);
    }

    static Report results(Path file) {
        return toFile(file, ResultsListener::new);
    }

    static Report cucumberJson(Appendable out, @Nullable URI workingDirectory) {
        return new Report(new CucumberJsonListener(out, workingDirectory), null);
    }

    static Report junitXml(Path file) {
        return toFile(file, (out, uri) -> new JUnitXmlListener(out));
    }

    /** A report written to {@code file}, which it is told it writes, closed after it. */
    private static Report toFile(Path file, BiFunction<Appendable, @Nullable URI, RunListener> report) {
        try {
            Path absolute = file.toAbsolutePath().normalize();
            Files.createDirectories(absolute.getParent());
            Writer writer = Files.newBufferedWriter(absolute, StandardCharsets.UTF_8);
            return new Report(report.apply(new Flushing(writer), absolute.toUri()), writer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes to a file, each write out at once, as the runner's outputs do. */
    private record Flushing(Writer writer) implements Appendable {

        @Override
        public Appendable append(CharSequence text) throws IOException {
            writer.append(text).flush();
            return this;
        }

        @Override
        public Appendable append(CharSequence text, int start, int end) throws IOException {
            return append(text.subSequence(start, end));
        }

        @Override
        public Appendable append(char c) throws IOException {
            return append(String.valueOf(c));
        }
    }

    /** A report, told of a JVM run's events as the runner tells it, and closed with the run. */
    static final class Report implements EventListener, AutoCloseable {

        private final RunListener listener;
        private final @Nullable Writer writer;
        private final InterchangeEvents events;

        Report(RunListener listener, @Nullable Writer writer) {
            this.listener = listener;
            this.writer = writer;
            this.events = new InterchangeEvents(listener::on);
        }

        @Override
        public void on(Event event) {
            events.on(event);
        }

        @Override
        public void close() throws IOException {
            listener.close();
            if (writer != null) {
                writer.close();
            }
        }
    }
}
