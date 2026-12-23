package io.github.pickleflow.reporting.results;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.interchange.results.RunResults;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.RunTree;
import io.github.pickleflow.reporting.api.ReportSession;
import org.jspecify.annotations.Nullable;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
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

    private final Path file;
    private @Nullable Writer out;
    private @Nullable RunTree tree;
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
    public synchronized void on(RunEvent event) {
        if (closed) {
            return;
        }
        if (event instanceof Plan plan) {
            start(plan);
            return;
        }
        RunTree run = tree;
        if (run == null) {
            return;
        }
        switch (event) {
            case NodeStarted started when kind(run, started.node()) == Kind.SCENARIO -> steps.remove(started.node());
            case NodeFinished finished when kind(run, finished.node()) == Kind.STEP -> step(run, finished);
            case NodeFinished finished when kind(run, finished.node()) == Kind.SCENARIO -> attempts
                    .computeIfAbsent(finished.node(), id -> new ArrayList<>())
                    .add(new RunResults.Attempt(status(finished.outcome().status()), millis(finished.outcome()),
                            failure(finished.outcome().failure())));
            case NodeCompleted completed -> run.node(completed.node())
                    .ifPresent(node -> completed(run, node, completed.outcome()));
            default -> {
                // other events are told of through their scenarios
            }
        }
    }

    private void completed(RunTree run, PlanNode node, Outcome outcome) {
        switch (node.kind()) {
            case SCENARIO -> scenario(run, node, outcome);
            case FEATURE -> failure(node, outcome);
            case RUN -> finish(node, outcome);
            default -> {
                if (!node.leaf()) {
                    failure(node, outcome);
                }
            }
        }
    }

    private static @Nullable Kind kind(RunTree run, String id) {
        return run.node(id).map(PlanNode::kind).orElse(null);
    }

    private void start(Plan plan) {
        tree = RunTree.of(plan.root());
        write(RunResults.started(plan.producer(), plan.at().toString()));
    }

    private void step(RunTree run, NodeFinished finished) {
        PlanNode step = run.node(finished.node()).orElseThrow();
        run.scenario(step.id()).ifPresent(scenario -> {
            Outcome outcome = finished.outcome();
            steps.computeIfAbsent(scenario.id(), id -> new ArrayList<>())
                    .add(new RunResults.Step(step.displayName(), step.line(), status(outcome.status()),
                            millis(outcome), failure(outcome.failure())));
        });
    }

    private void scenario(RunTree run, PlanNode node, Outcome outcome) {
        if (!written.add(node.id())) {
            return;
        }
        counts.merge(outcome.status(), 1, Integer::sum);
        if (outcome.status() == Status.FAILED) {
            failedScenarioIds.add(node.id());
        }
        PlanNode feature = run.feature(node.id()).orElse(null);
        write(RunResults.scenario(new RunResults.Scenario(node.id(), node.displayName(),
                feature == null ? "" : feature.displayName(), uri(node.uri()), node.line(), node.tags(),
                status(outcome.status()), millis(outcome), failure(outcome.failure()),
                attempts.getOrDefault(node.id(), List.of()), steps.getOrDefault(node.id(), List.of()))));
        steps.remove(node.id());
        attempts.remove(node.id());
    }

    /**
     * A container failing of itself, such as a feature that cannot run, or one whose own work failed while its
     * scenarios did not.
     */
    private void failure(PlanNode node, Outcome outcome) {
        Failure thrown = outcome.failure();
        if (outcome.status() != Status.FAILED || thrown == null || failedWithin(node)) {
            return;
        }
        featureFailed = true;
        String kind = node.kind().name().toLowerCase(Locale.ROOT);
        write(RunResults.failed(kind, node.displayName(), uri(node.uri()), failureOf(thrown)));
    }

    private boolean failedWithin(PlanNode container) {
        for (PlanNode child : container.children()) {
            if (child.kind() == Kind.SCENARIO ? failedScenarioIds.contains(child.id()) : failedWithin(child)) {
                return true;
            }
        }
        return false;
    }

    private void finish(PlanNode root, Outcome outcome) {
        RunTree run = tree;
        if (run != null) {
            skipped(run, root);
        }
        Failure thrown = outcome.failure();
        // the run's own failure, when no scenario or feature failing accounts for it, such as a hook's
        if (outcome.status() == Status.FAILED && thrown != null && counts.getOrDefault(Status.FAILED, 0) == 0
                && !featureFailed) {
            write(RunResults.failed("run", root.displayName(), "", failureOf(thrown)));
        }
        Status status = counts.getOrDefault(Status.FAILED, 0) > 0 || featureFailed ? Status.FAILED : outcome.status();
        write(RunResults.finished(status(status), millis(outcome), new RunResults.Counts(
                counts.getOrDefault(Status.PASSED, 0), counts.getOrDefault(Status.FAILED, 0),
                counts.getOrDefault(Status.PENDING, 0), counts.getOrDefault(Status.SKIPPED, 0))));
        closeQuietly();
    }

    /** Each scenario that never completed, as skipped. */
    private void skipped(RunTree run, PlanNode node) {
        if (node.kind() == Kind.SCENARIO) {
            scenario(run, node, new Outcome(Status.SKIPPED, Duration.ZERO, null));
        } else {
            for (PlanNode child : node.children()) {
                skipped(run, child);
            }
        }
    }

    /** A feature file: relative to the results file when both are files, else as the run knows it. */
    private String uri(@Nullable String text) {
        return Reporters.relativeUri(file, text);
    }

    private static RunResults.Status status(Status status) {
        return RunResults.Status.valueOf(status.name());
    }

    private static long millis(Outcome outcome) {
        return outcome.duration().toMillis();
    }

    private static RunResults.@Nullable Failure failure(@Nullable Failure failure) {
        return failure == null ? null : failureOf(failure);
    }

    private static RunResults.Failure failureOf(Failure failure) {
        String message = failure.message();
        return new RunResults.Failure(message == null ? failure.type() : message, failure.type(), failure.trace());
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
