package io.github.pickleflow.reporting.events;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSessions;
import org.jspecify.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Streams one compact JSON object per PickleFlow lifecycle event ({@code started}, {@code aroundStarted},
 * {@code aroundFinished}, {@code finished}, {@code completed}), flushed immediately so IDE controllers and external
 * tools can update live.
 */
final class EventsSession implements ReportSession {

    private final @Nullable Path file;
    private final @Nullable PrintStream stream;
    private final Map<String, String> parentIds = new HashMap<>();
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
    public synchronized void on(Event event) {
        if (closed) {
            return;
        }
        Node node = event.node();
        Descriptor descriptor = node.descriptor();
        if (event instanceof Started && descriptor.kind() == Descriptor.Kind.RUN) {
            indexTree(node, null);
        }

        Map<String, @Nullable Object> line = new LinkedHashMap<>();
        switch (event) {
            case Started started -> {
                line.put("type", "started");
                line.put("attempt", started.attempt());
            }
            case AroundStarted started -> {
                line.put("type", "aroundStarted");
                line.put("attempt", started.attempt());
                line.put("around", started.around().name());
            }
            case AroundFinished finished -> {
                line.put("type", "aroundFinished");
                line.put("attempt", finished.attempt());
                line.put("around", finished.around().name());
            }
            case Finished finished -> {
                line.put("type", "finished");
                line.put("attempt", finished.attempt());
            }
            case Completed completed -> {
                line.put("type", "completed");
                line.put("attempts", completed.attempts());
            }
        }
        line.put("timestamp", event.timestamp().toString());
        line.put("id", descriptor.id());
        line.put("parentId", descriptor.kind() == Descriptor.Kind.RUN ? null : parentIds.get(descriptor.id()));
        line.put("kind", descriptor.kind().name());
        line.put("name", descriptor.name());
        String resourcePath = ReportSessions.resourcePath(descriptor);
        line.put("resourcePath", resourcePath.isEmpty() ? null : resourcePath);
        line.put("uri", descriptor.uri() != null ? descriptor.uri().toString() : null);
        line.put("line", descriptor.location().line());
        line.put("column", descriptor.location().column());
        line.put("tags", descriptor.tags().stream().map(Tag::name).toList());

        if (event instanceof Finished finished) {
            appendResult(line, finished.result());
        } else if (event instanceof AroundFinished finished) {
            appendResult(line, finished.result());
        } else if (event instanceof Completed completed) {
            appendResult(line, completed.result());
        }

        writeLine(JsonLine.write(line));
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

    private void indexTree(Node node, @Nullable String parentId) {
        String id = node.descriptor().id();
        if (parentId != null) {
            parentIds.put(id, parentId);
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                indexTree(child, id);
            }
        }
    }

    private static void appendResult(Map<String, @Nullable Object> line, Result result) {
        line.put("status", result.status().name());
        line.put("durationMs", result.duration().toMillis());
        Throwable failure = result.failure();
        if (failure != null) {
            StringWriter trace = new StringWriter();
            failure.printStackTrace(new PrintWriter(trace));
            Map<String, Object> failureMap = new LinkedHashMap<>();
            failureMap.put("type", failure.getClass().getName());
            failureMap.put("message", failure.getMessage() != null ? failure.getMessage() : failure.toString());
            failureMap.put("stackTrace", trace.toString());
            line.put("failure", failureMap);
        } else {
            line.put("failure", null);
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
