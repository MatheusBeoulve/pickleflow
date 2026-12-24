package io.github.pickleflow.reporting.events;

import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.api.ReportSession;
import org.jspecify.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * Streams a run's events as newline-delimited JSON in the interchange {@link RunEvents events format}, one event a
 * line, each flushed at once so editors and tools can follow the run as it goes. Written to a file, the plan's feature
 * files are relative to it.
 */
final class EventsSession implements ReportSession {

    private final @Nullable Path file;
    private final @Nullable PrintStream stream;
    private @Nullable Writer fileWriter;
    private boolean closed;

    EventsSession(Path file) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
        this.stream = null;
    }

    EventsSession(PrintStream stream) {
        this.file = null;
        this.stream = Objects.requireNonNull(stream, "stream");
    }

    @Override
    public synchronized void on(RunEvent event) {
        if (!closed) {
            RunEvent written = file != null && event instanceof Plan plan
                    ? new Plan(plan.producer(), relative(plan.root(), file), plan.at())
                    : event;
            writeLine(JsonLine.write(RunEvents.write(written)));
        }
    }

    /** {@code node}, its places relative to the events file, as every place in a file is. */
    private static PlanNode relative(PlanNode node, Path file) {
        String uri = node.uri() == null ? null : Reporters.relativeUri(file, node.uri());
        return new PlanNode(node.id(), node.kind(), node.name(), node.leaf(), node.path(), uri, node.line(),
                node.column(), node.tags(), node.retriable(),
                node.children().stream().map(child -> relative(child, file)).toList());
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        Writer writer = fileWriter;
        fileWriter = null;
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                throw new UncheckedIOException("cannot close events file " + file, e);
            }
        }
    }

    private void writeLine(String json) {
        if (stream != null) {
            stream.println(json);
            stream.flush();
            return;
        }
        Path target = Objects.requireNonNull(file, "file");
        try {
            Writer writer = fileWriter;
            if (writer == null) {
                Path parent = target.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                writer = new BufferedWriter(Files.newBufferedWriter(target, StandardCharsets.UTF_8));
                fileWriter = writer;
            }
            writer.write(json);
            writer.write('\n');
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write events to " + target, e);
        }
    }
}
