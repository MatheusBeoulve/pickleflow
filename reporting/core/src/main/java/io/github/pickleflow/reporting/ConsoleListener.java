package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes a run's summary when it is closed: each feature and its scenarios with how they ended, how many scenarios
 * ended each way, and what failed or is pending. A feature that could not run counts as one scenario. Nothing is
 * written for a run whose plan it was not told of.
 *
 * @since 0.1.0
 */
public final class ConsoleListener implements RunListener {

    /** Lines end the same on every host. */
    private static final String NL = "\n";

    private final Appendable out;
    private final RunRecord run = new RunRecord();
    private boolean closed;

    /**
     * @param out where to write the summary, in one piece
     */
    public ConsoleListener(Appendable out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(RunEvent event) {
        run.on(event);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        run.root().ifPresent(root -> Output.append(out, summary(root)));
    }

    private String summary(PlanNode root) {
        StringBuilder text = new StringBuilder();
        text.append(NL).append("PickleFlow Run: ").append(root.displayName())
                .append(" [").append(run.status(root)).append("] (").append(millis(root)).append(" ms)").append(NL);
        Map<Status, Integer> counts = new EnumMap<>(Status.class);
        List<Line> failures = new ArrayList<>();
        for (PlanNode feature : root.children()) {
            text.append("  Feature: ").append(feature.displayName())
                    .append(" [").append(run.status(feature)).append(']').append(NL);
            if (feature.leaf()) {
                counts.merge(own(feature), 1, Integer::sum);
                failure(feature).ifPresent(failure -> failures.add(new Line(feature.displayName(),
                        place(feature), own(feature), failure.message(), failure)));
                continue;
            }
            for (PlanNode scenario : run.scenarios(feature)) {
                counts.merge(own(scenario), 1, Integer::sum);
                text.append("    Scenario: ").append(scenario.displayName())
                        .append(" [").append(own(scenario)).append("] (").append(millis(scenario)).append(" ms)")
                        .append(NL);
            }
            int before = failures.size();
            failures(feature, failures);
            failure(feature).filter(failure -> !listed(failure, failures.subList(before, failures.size())))
                    .ifPresent(failure -> failures.add(new Line(feature.displayName(), place(feature), own(feature),
                            failure.message(), failure)));
        }
        int passed = counts.getOrDefault(Status.PASSED, 0);
        int failed = counts.getOrDefault(Status.FAILED, 0);
        int pending = counts.getOrDefault(Status.PENDING, 0);
        int skipped = counts.getOrDefault(Status.SKIPPED, 0);
        text.append(NL).append("Summary: ").append(passed + failed + pending + skipped).append(" scenario(s) — ")
                .append(passed).append(" passed, ").append(failed).append(" failed, ").append(pending)
                .append(" pending, ").append(skipped).append(" skipped").append(NL);
        if (!failures.isEmpty()) {
            text.append(NL).append("Failures / Pending:").append(NL);
            for (Line failure : failures) {
                text.append("  - ").append(failure.name());
                String place = failure.place();
                if (place != null) {
                    text.append(" (").append(place).append(')');
                }
                text.append(" [").append(failure.status()).append(']');
                String message = failure.message();
                if (message != null && !message.isBlank()) {
                    text.append(": ").append(message);
                }
                text.append(NL);
            }
        }
        return text.toString();
    }

    /**
     * Adds what failed or is pending in {@code node}, in the order of the plan: its scenarios that did, and each rule
     * or outline that failed of itself, none of what it holds failing.
     *
     * @return whether something in it failed
     */
    private boolean failures(PlanNode node, List<Line> failures) {
        if (node.kind() == Kind.SCENARIO) {
            failure(node).ifPresent(failure -> failures.add(new Line(node.displayName(), place(node), own(node),
                    failure.message(), failure)));
            return own(node) == Status.FAILED;
        }
        boolean failed = false;
        for (PlanNode child : node.children()) {
            failed |= failures(child, failures);
        }
        if (!failed && node.kind() != Kind.FEATURE && !node.leaf() && own(node) == Status.FAILED) {
            Failure failure = failure(node).orElse(null);
            failures.add(new Line(node.displayName(), place(node), Status.FAILED,
                    failure == null ? "Failed" : failure.message(), failure));
            failed = true;
        }
        return failed;
    }

    /** Whether {@code failure} is, or was caused by, one already listed. */
    private static boolean listed(Failure failure, List<Line> lines) {
        for (Line line : lines) {
            Failure listed = line.failure();
            if (listed != null && (listed.id().equals(failure.id()) || listed.id().equals(failure.causeId()))) {
                return true;
            }
        }
        return false;
    }

    private Status own(PlanNode node) {
        return run.completed(node.id()).map(done -> done.outcome().status()).orElse(Status.SKIPPED);
    }

    private Optional<Failure> failure(PlanNode node) {
        return run.completed(node.id()).map(NodeCompleted::outcome).map(Outcome::failure);
    }

    private long millis(PlanNode node) {
        return run.completed(node.id()).map(done -> done.outcome().duration().toMillis()).orElse(0L);
    }

    private static @Nullable String place(PlanNode node) {
        String uri = node.uri();
        if (uri == null || uri.isEmpty()) {
            return null;
        }
        return node.line() > 0 ? uri + ":" + node.line() : uri;
    }

    /** A line of what failed or is pending. */
    private record Line(String name, @Nullable String place, Status status, @Nullable String message,
                        @Nullable Failure failure) {
    }
}
