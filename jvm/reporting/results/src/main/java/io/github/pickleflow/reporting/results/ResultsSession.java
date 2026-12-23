package io.github.pickleflow.reporting.results;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.interchange.results.RunResults;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.RunIndex;
import org.jspecify.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * One run's results file: its {@code started} line when the run starts, a {@code scenario} line as each scenario
 * completes, with the steps of its last attempt, then the scenarios that never ran and the {@code finished} line when
 * the run completes. Each line is flushed whole, so a run cut short leaves what it did.
 */
final class ResultsSession implements ReportSession {

    private static final String PRODUCER = "pickleflow-jvm";

    private final Path file;
    private @Nullable Writer out;
    private @Nullable RunIndex index;
    private final Map<String, List<RunResults.Step>> steps = new HashMap<>();
    private final Map<String, List<RunResults.Attempt>> attempts = new HashMap<>();
    private final Set<String> written = new HashSet<>();
    private final Set<String> failedScenarioIds = new HashSet<>();
    private final Map<Status, Integer> counts = new EnumMap<>(Status.class);
    private boolean closed;
    /** Whether a feature was told of as failing of itself, which accounts for the run failing. */
    private boolean featureFailed;

    ResultsSession(Path file) {
        this.file = file.toAbsolutePath().normalize();
    }

    @Override
    public synchronized void on(Event event) {
        if (closed) {
            return;
        }
        Node node = event.node();
        Descriptor.Kind kind = node.descriptor().kind();
        switch (event) {
            case Started started when kind == Descriptor.Kind.RUN -> start(started);
            case Started started when kind == Descriptor.Kind.SCENARIO -> steps.remove(node.descriptor().id());
            case Finished finished when kind == Descriptor.Kind.STEP -> step(finished);
            case Finished finished when kind == Descriptor.Kind.SCENARIO -> attempts
                    .computeIfAbsent(node.descriptor().id(), id -> new ArrayList<>())
                    .add(new RunResults.Attempt(status(finished.result().status()), millis(finished.result()),
                            failure(finished.result().failure())));
            case Completed completed when kind == Descriptor.Kind.SCENARIO -> scenario(node, completed.result());
            case Completed completed when kind == Descriptor.Kind.FEATURE -> feature(node, completed.result());
            case Completed completed when kind == Descriptor.Kind.RUN -> finish(node, completed.result());
            case Completed completed when node instanceof Container -> containerFailure(node, completed.result());
            default -> {
                // other nodes are told of through their scenarios
            }
        }
    }

    private void start(Started started) {
        index = RunIndex.of(started.node());
        write(RunResults.started(PRODUCER, started.timestamp().toString()));
    }

    private void step(Finished finished) {
        Node scenario = scenarioOf(finished.node());
        if (scenario != null) {
            Result result = finished.result();
            steps.computeIfAbsent(scenario.descriptor().id(), id -> new ArrayList<>())
                    .add(new RunResults.Step(name(finished.node()), finished.node().descriptor().location().line(),
                            status(result.status()), millis(result), failure(result.failure())));
        }
    }

    private void scenario(Node node, Result result) {
        Descriptor descriptor = node.descriptor();
        if (!written.add(descriptor.id())) {
            return;
        }
        counts.merge(result.status(), 1, Integer::sum);
        if (result.status() == Status.FAILED) {
            failedScenarioIds.add(descriptor.id());
        }
        RunIndex run = index;
        Node feature = run == null ? null : run.featureOf(node).orElse(null);
        write(RunResults.scenario(new RunResults.Scenario(descriptor.id(), name(node),
                feature == null ? "" : name(feature), uri(descriptor.uri()), descriptor.location().line(),
                descriptor.tags().stream().map(Tag::name).toList(), status(result.status()), millis(result),
                failure(result.failure()), attempts.getOrDefault(descriptor.id(), List.of()),
                steps.getOrDefault(descriptor.id(), List.of()))));
        steps.remove(descriptor.id());
        attempts.remove(descriptor.id());
    }

    /** A feature failing of itself: one that cannot run, or whose own work failed while its scenarios did not. */
    private void feature(Node node, Result result) {
        Throwable thrown = result.failure();
        if (result.status() != Status.FAILED || thrown == null
                || (node instanceof Container container && failedWithin(container))) {
            return;
        }
        featureFailed = true;
        write(RunResults.failed("feature", name(node), uri(node.descriptor().uri()), failureOf(thrown)));
    }

    private void containerFailure(Node node, Result result) {
        Throwable thrown = result.failure();
        if (result.status() != Status.FAILED || thrown == null
                || (node instanceof Container container && failedWithin(container))) {
            return;
        }
        featureFailed = true;
        String kind = node.descriptor().kind().name().toLowerCase(Locale.ROOT);
        write(RunResults.failed(kind, name(node), uri(node.descriptor().uri()), failureOf(thrown)));
    }

    private boolean failedWithin(Container container) {
        for (Node child : container.children()) {
            if (child.descriptor().kind() == Descriptor.Kind.SCENARIO
                    ? failedScenarioIds.contains(child.descriptor().id())
                    : child instanceof Container inner && failedWithin(inner)) {
                return true;
            }
        }
        return false;
    }

    private void finish(Node root, Result result) {
        skipped(root);
        Throwable thrown = result.failure();
        // the run's own failure, when no scenario or feature failing accounts for it, such as a hook's
        if (result.status() == Status.FAILED && thrown != null && counts.getOrDefault(Status.FAILED, 0) == 0
                && !featureFailed) {
            write(RunResults.failed("run", name(root), "", failureOf(thrown)));
        }
        Status status = counts.getOrDefault(Status.FAILED, 0) > 0 || featureFailed ? Status.FAILED : result.status();
        write(RunResults.finished(status(status), millis(result), new RunResults.Counts(
                counts.getOrDefault(Status.PASSED, 0), counts.getOrDefault(Status.FAILED, 0),
                counts.getOrDefault(Status.PENDING, 0), counts.getOrDefault(Status.SKIPPED, 0))));
        closeQuietly();
    }

    /** Each scenario that never completed, as skipped. */
    private void skipped(Node node) {
        if (node.descriptor().kind() == Descriptor.Kind.SCENARIO) {
            scenario(node, new Result(Status.SKIPPED, null, Duration.ZERO));
        } else if (node instanceof Container container) {
            for (Node child : container.children()) {
                skipped(child);
            }
        }
    }

    private @Nullable Node scenarioOf(Node node) {
        RunIndex run = index;
        if (run == null) {
            return null;
        }
        List<Node> path = run.pathOf(node);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).descriptor().kind() == Descriptor.Kind.SCENARIO) {
                return path.get(i);
            }
        }
        return null;
    }

    private static String name(Node node) {
        return RunIndex.displayName(node);
    }

    /** A feature file: relative to the results file when both are files, else as the run knows it. */
    private String uri(@Nullable URI uri) {
        if (uri == null) {
            return "";
        }
        if (!"file".equals(uri.getScheme())) {
            return uri.toString();
        }
        Path parent = file.getParent();
        Path feature = Path.of(uri).toAbsolutePath().normalize();
        if (parent == null || !feature.getRoot().equals(parent.getRoot())) {
            return uri.toString();
        }
        try {
            return new URI(null, null, parent.relativize(feature).toString().replace('\\', '/'), null)
                    .toASCIIString();
        } catch (URISyntaxException e) {
            return uri.toString();
        }
    }

    private static RunResults.Status status(Status status) {
        return RunResults.Status.valueOf(status.name());
    }

    private static long millis(Result result) {
        return result.duration().toMillis();
    }

    private static RunResults.@Nullable Failure failure(@Nullable Throwable failure) {
        return failure == null ? null : failureOf(failure);
    }

    private static RunResults.Failure failureOf(Throwable failure) {
        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        String message = failure.getMessage();
        return new RunResults.Failure(message == null ? failure.toString() : message, failure.getClass().getName(),
                trace.toString());
    }

    private void write(Map<String, Object> line) {
        try {
            Writer writer = out;
            if (writer == null) {
                Path parent = file.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                writer = new BufferedWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8));
                out = writer;
            }
            writer.write(JsonLine.write(line));
            writer.write('\n');
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the results to " + file, e);
        }
    }

    private void closeQuietly() {
        closed = true;
        Writer writer = out;
        out = null;
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                throw new UncheckedIOException("cannot close " + file, e);
            }
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closeQuietly();
        }
    }
}
