package io.github.pickleflow.reporting.wasm;

import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.reporting.ConsoleListener;
import io.github.pickleflow.reporting.EventsListener;
import io.github.pickleflow.reporting.JUnitXmlListener;
import io.github.pickleflow.reporting.ResultsListener;
import io.github.pickleflow.reporting.TeamCityListener;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One report of one run, told of its events as plain data, as {@code JSON.parse} gives them, and answering with what
 * it wrote: what {@link WasmReport} is, without JavaScript, so that the JVM can test it.
 */
final class PlainReport {

    /** The reports there are, by the names {@link #open} takes. */
    static final List<String> KINDS = List.of("console", "junit-xml", "results", "events", "teamcity");

    private final StringBuilder text;
    private final RunListener listener;
    private boolean closed;

    private PlainReport(StringBuilder text, RunListener listener) {
        this.text = text;
        this.listener = listener;
    }

    /**
     * @param kind one of {@link #KINDS}
     * @param tree whether TeamCity messages show the whole tree, for an IDE
     * @param file the file the results or events are written to, as an absolute {@code file:} URI, for feature files
     *             to be written relative to it; {@code null} or empty to write them as the run gives them
     * @return the report, told of nothing yet
     * @throws IllegalArgumentException if there is no such report, or {@code file} is not a URI
     */
    static PlainReport open(String kind, boolean tree, @Nullable String file) {
        Objects.requireNonNull(kind, "kind");
        StringBuilder text = new StringBuilder();
        URI place = file == null || file.isBlank() ? null : URI.create(file);
        return new PlainReport(text, switch (kind) {
            case "console" -> new ConsoleListener(text);
            case "junit-xml" -> new JUnitXmlListener(text);
            case "results" -> new ResultsListener(text, place);
            case "events" -> new EventsListener(text, place);
            case "teamcity" -> new TeamCityListener(text, tree);
            default -> throw new IllegalArgumentException("no report '" + kind + "': there are " + KINDS);
        });
    }

    /**
     * @param event an event of the run, as plain data
     * @return what the report wrote of it
     * @throws IllegalArgumentException if it is not an event, or the report was closed
     */
    String on(@Nullable Object event) {
        if (closed) {
            throw new IllegalArgumentException("the report was closed");
        }
        RunEvents.Reading reading = RunEvents.read(Collections.singletonList(event));
        if (!reading.problems().isEmpty()) {
            throw new IllegalArgumentException("not an event: "
                    + reading.problems().getFirst().replaceFirst("^line 1: ", ""));
        }
        for (RunEvent read : reading.events()) {
            listener.on(read);
        }
        return written();
    }

    /**
     * @return what the report wrote finishing, such as a whole summary; empty once closed
     */
    String close() {
        if (closed) {
            return "";
        }
        closed = true;
        listener.close();
        return written();
    }

    private String written() {
        String written = text.toString();
        text.setLength(0);
        return written;
    }
}
