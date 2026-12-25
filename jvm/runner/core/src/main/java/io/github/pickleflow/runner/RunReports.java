package io.github.pickleflow.runner;

import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A run's reports, told of its events as interchange events one at a time, whatever thread the run tells of them from,
 * each in the same order: the only lock a report is behind. A report that fails is told of nothing more, and the run
 * goes on; closing it closes each report, then its output.
 */
final class RunReports implements EventListener, AutoCloseable {

    private static final System.Logger LOG = System.getLogger(RunReports.class.getName());

    private final List<Report> reports;
    private final List<Report> failed = new ArrayList<>();
    private final InterchangeEvents events;
    private boolean closed;

    /**
     * @param reports         the run's reports, in the order they are told of each event
     * @param maxContentBytes the most bytes published content may hold in them
     */
    RunReports(List<Report> reports, long maxContentBytes) {
        this.reports = List.copyOf(reports);
        this.events = new InterchangeEvents(this::tell, maxContentBytes);
    }

    @Override
    public synchronized void on(Event event) {
        Objects.requireNonNull(event, "event");
        if (!closed) {
            events.on(event);
        }
    }

    private void tell(RunEvent event) {
        for (Report report : reports) {
            if (failed.contains(report)) {
                continue;
            }
            try {
                report.tell(event);
            } catch (RuntimeException e) {
                failed.add(report);
                LOG.log(System.Logger.Level.WARNING, "The " + report.id() + " report failed on " + event
                        + ", so it is told of nothing more and not finished", e);
            }
        }
    }

    /**
     * @throws RuntimeException the first report that could not be finished threw, those after it suppressed
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        RuntimeException failure = null;
        for (Report report : reports) {
            try {
                if (!failed.contains(report)) {
                    report.finish();
                }
            } catch (RuntimeException e) {
                failure = add(failure, e);
            }
            Closeable output = report.output();
            try {
                if (output != null) {
                    output.close();
                }
            } catch (IOException e) {
                failure = add(failure, new UncheckedIOException("cannot finish the " + report.id() + " report", e));
            } catch (RuntimeException e) {
                failure = add(failure, e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    private static RuntimeException add(@Nullable RuntimeException first, RuntimeException next) {
        if (first == null) {
            return next;
        }
        first.addSuppressed(next);
        return first;
    }

    /**
     * A report of the run.
     *
     * @param id       what the settings call it
     * @param listener the report
     * @param output   where it writes, closed after it, or {@code null} when it writes where it chooses
     */
    record Report(String id, RunListener listener, @Nullable Closeable output) {

        Report {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(listener, "listener");
        }

        /** Tells the report of the run's next event. */
        void tell(RunEvent event) {
            listener.on(event);
        }

        /** Finishes the report, before its output is closed. */
        void finish() {
            listener.close();
        }
    }
}
