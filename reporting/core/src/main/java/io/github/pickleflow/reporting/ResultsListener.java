package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeFinished;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.interchange.results.RunResults;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Writes a run's results in the interchange {@link RunResults results format}, as it goes: the {@code started} line
 * when the run starts, a {@code scenario} line as each scenario completes, with what each attempt published and the
 * steps of its last attempt, then the
 * scenarios that never ran and the {@code finished} line when the run completes. Each line is written whole, so a run
 * cut short leaves the lines of what it did.
 *
 * @since 0.1.0
 */
public final class ResultsListener implements RunListener {

    private final Appendable out;
    private final @Nullable URI file;
    private final RunRecord run = new RunRecord();
    private final Map<String, List<RunResults.Step>> steps = new HashMap<>();
    private final Map<String, List<RunResults.Attempt>> attempts = new HashMap<>();
    /** What was published in each scenario since its last attempt ended. */
    private final Map<String, List<Published>> published = new HashMap<>();
    private final Set<String> written = new HashSet<>();
    private final Set<String> failedScenarioIds = new HashSet<>();
    private final Map<Status, Integer> counts = new EnumMap<>(Status.class);
    private boolean closed;
    /** Whether a feature was told of as failing of itself, which accounts for the run failing. */
    private boolean featureFailed;

    /**
     * @param out  where to write the lines, each in one piece
     * @param file the file {@code out} writes, as an absolute {@code file:} URI, for the feature files to be written
     *             relative to it; {@code null} when it is not a file, to write them as the run gives them
     */
    public ResultsListener(Appendable out, @Nullable URI file) {
        this.out = Objects.requireNonNull(out, "out");
        this.file = file;
    }

    @Override
    public void on(RunEvent event) {
        Objects.requireNonNull(event, "event");
        if (closed) {
            return;
        }
        boolean planned = run.root().isPresent();
        run.on(event);
        if (event instanceof Plan plan) {
            if (!planned) {
                write(RunResults.started(plan.producer(), plan.at().toString()));
            }
            return;
        }
        if (!planned) {
            return;
        }
        switch (event) {
            case NodeStarted started when kind(started.node()) == Kind.SCENARIO -> steps.remove(started.node());
            case NodeFinished finished when kind(finished.node()) == Kind.STEP -> step(finished);
            case NodeFinished finished when kind(finished.node()) == Kind.SCENARIO -> attempts
                    .computeIfAbsent(finished.node(), id -> new ArrayList<>())
                    .add(new RunResults.Attempt(status(finished.outcome().status()), millis(finished.outcome()),
                            failure(finished.outcome().failure()), takePublished(finished.node())));
            case Published told -> run.scenario(told.node()).ifPresent(scenario -> published
                    .computeIfAbsent(scenario.id(), id -> new ArrayList<>()).add(told));
            case NodeCompleted completed -> run.node(completed.node())
                    .ifPresent(node -> completed(node, completed.outcome()));
            default -> {
                // other events are told of through their scenarios
            }
        }
    }

    private void completed(PlanNode node, Outcome outcome) {
        switch (node.kind()) {
            case SCENARIO -> scenario(node, outcome);
            case FEATURE -> failure(node, outcome);
            case RUN -> finish(node, outcome);
            default -> {
                if (!node.leaf()) {
                    failure(node, outcome);
                }
            }
        }
    }

    private @Nullable Kind kind(String id) {
        return run.node(id).map(PlanNode::kind).orElse(null);
    }

    private void step(NodeFinished finished) {
        PlanNode step = run.node(finished.node()).orElseThrow();
        run.scenario(step.id()).ifPresent(scenario -> {
            Outcome outcome = finished.outcome();
            steps.computeIfAbsent(scenario.id(), id -> new ArrayList<>())
                    .add(new RunResults.Step(step.displayName(), step.line(), status(outcome.status()),
                            millis(outcome), failure(outcome.failure())));
        });
    }

    private void scenario(PlanNode node, Outcome outcome) {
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
                attemptsOf(node.id()), steps.getOrDefault(node.id(), List.of()))));
        steps.remove(node.id());
        attempts.remove(node.id());
    }

    /** What was published in scenario {@code id} since its last attempt ended, no longer held. */
    private List<Published> takePublished(String id) {
        List<Published> taken = published.remove(id);
        return taken == null ? List.of() : taken;
    }

    /** The attempts of scenario {@code id}, the last holding what was published after it ended too. */
    private List<RunResults.Attempt> attemptsOf(String id) {
        List<RunResults.Attempt> made = attempts.getOrDefault(id, List.of());
        List<Published> after = takePublished(id);
        if (made.isEmpty() || after.isEmpty()) {
            return made;
        }
        List<RunResults.Attempt> all = new ArrayList<>(made);
        RunResults.Attempt last = all.remove(all.size() - 1);
        List<Published> told = new ArrayList<>(last.published());
        told.addAll(after);
        all.add(new RunResults.Attempt(last.status(), last.durationMs(), last.failure(), told));
        return all;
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
        skipped(root);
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
        closed = true;
    }

    /** Each scenario that never completed, as skipped. */
    private void skipped(PlanNode node) {
        if (node.kind() == Kind.SCENARIO) {
            scenario(node, new Outcome(Status.SKIPPED, Duration.ZERO, null));
        } else {
            for (PlanNode child : node.children()) {
                skipped(child);
            }
        }
    }

    /** A feature file: relative to the results file when both are files, else as the run knows it. */
    private String uri(@Nullable String text) {
        return Places.relative(file, text);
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
        Output.append(out, JsonLine.write(line) + "\n");
    }

    @Override
    public void close() {
        closed = true;
    }
}
