package io.pickleflow.reporting.console;

import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link EventListener} printing a concise feature/scenario tree and summary when a run completes.
 */
public final class ConsoleReporter implements EventListener {

    private final PrintStream out;
    private final Map<String, Completed> completedById = new ConcurrentHashMap<>();

    /**
     * Creates a reporter writing to {@link System#out}.
     */
    public ConsoleReporter() {
        this(System.out);
    }

    /**
     * Creates a reporter writing to {@code out}.
     *
     * @param out target output stream
     */
    public ConsoleReporter(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public void on(Event event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof Completed completed) {
            completedById.put(completed.node().descriptor().id(), completed);
            if (completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                printSummary(completed.node(), completed.result());
            }
        }
    }

    private void printSummary(Node runNode, Result runResult) {
        Map<Status, Integer> counts = new EnumMap<>(Status.class);
        for (Status status : Status.values()) {
            counts.put(status, 0);
        }
        List<FailureEntry> failures = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        if (runNode instanceof Container runContainer) {
            for (Node child : runContainer.children()) {
                appendFeature(child, body, counts, failures);
            }
        }

        Status effectiveRunStatus = effectiveStatus(runResult.status(), counts);
        StringBuilder buffer = new StringBuilder();
        buffer.append(System.lineSeparator())
                .append("PickleFlow Run: ")
                .append(runNode.descriptor().name())
                .append(" [").append(effectiveRunStatus).append(']')
                .append(" (").append(runResult.duration().toMillis()).append(" ms)")
                .append(System.lineSeparator())
                .append(body);

        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        buffer.append(System.lineSeparator())
                .append("Summary: ").append(total).append(" scenario(s) — ")
                .append(counts.get(Status.PASSED)).append(" passed, ")
                .append(counts.get(Status.FAILED)).append(" failed, ")
                .append(counts.get(Status.PENDING)).append(" pending, ")
                .append(counts.get(Status.SKIPPED)).append(" skipped")
                .append(System.lineSeparator());

        if (!failures.isEmpty()) {
            buffer.append(System.lineSeparator()).append("Failures / Pending:").append(System.lineSeparator());
            for (FailureEntry failure : failures) {
                buffer.append("  - ").append(failure.label()).append(" [").append(failure.status()).append(']');
                if (failure.message() != null && !failure.message().isBlank()) {
                    buffer.append(": ").append(failure.message());
                }
                buffer.append(System.lineSeparator());
            }
        }
        out.print(buffer);
        out.flush();
    }

    private void appendFeature(Node node, StringBuilder buffer, Map<Status, Integer> counts,
                               List<FailureEntry> failures) {
        Descriptor descriptor = node.descriptor();
        Completed featureCompleted = completedById.get(descriptor.id());
        Status reportedStatus = featureCompleted != null ? featureCompleted.result().status() : Status.SKIPPED;

        if (node instanceof Leaf) {
            // A feature leaf represents a feature file that could not be parsed or bound.
            buffer.append("  Feature: ").append(labelOf(descriptor))
                    .append(" [").append(reportedStatus).append(']')
                    .append(System.lineSeparator());
            counts.merge(reportedStatus, 1, Integer::sum);
            if (featureCompleted != null && featureCompleted.result().failure() != null) {
                failures.add(new FailureEntry(labelOf(descriptor), reportedStatus,
                        featureCompleted.result().failure().getMessage()));
            }
            return;
        }
        Map<Status, Integer> featureCounts = new EnumMap<>(Status.class);
        for (Status status : Status.values()) {
            featureCounts.put(status, 0);
        }
        StringBuilder scenariosBuffer = new StringBuilder();
        collectScenarios(node, scenariosBuffer, featureCounts, failures);
        for (Map.Entry<Status, Integer> entry : featureCounts.entrySet()) {
            counts.merge(entry.getKey(), entry.getValue(), Integer::sum);
        }
        Status effectiveFeatureStatus = effectiveStatus(reportedStatus, featureCounts);
        buffer.append("  Feature: ").append(labelOf(descriptor))
                .append(" [").append(effectiveFeatureStatus).append(']')
                .append(System.lineSeparator())
                .append(scenariosBuffer);
    }

    private static Status effectiveStatus(Status reported, Map<Status, Integer> counts) {
        if (reported == Status.FAILED || counts.getOrDefault(Status.FAILED, 0) > 0) {
            return Status.FAILED;
        }
        if (reported == Status.PENDING || counts.getOrDefault(Status.PENDING, 0) > 0) {
            return Status.PENDING;
        }
        return reported;
    }

    private void collectScenarios(Node node, StringBuilder buffer, Map<Status, Integer> counts,
                                  List<FailureEntry> failures) {
        if (node.descriptor().kind() == Descriptor.Kind.SCENARIO) {
            Completed completed = completedById.get(node.descriptor().id());
            Status status = completed != null ? completed.result().status() : Status.SKIPPED;
            long millis = completed != null ? completed.result().duration().toMillis() : 0L;
            counts.merge(status, 1, Integer::sum);
            String label = labelOf(node.descriptor());
            buffer.append("    Scenario: ").append(label)
                    .append(" [").append(status).append("] (").append(millis).append(" ms)")
                    .append(System.lineSeparator());
            if (completed != null && completed.result().failure() != null) {
                failures.add(new FailureEntry(label, status, completed.result().failure().getMessage()));
            }
            return;
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                collectScenarios(child, buffer, counts, failures);
            }
        }
    }

    private static String labelOf(Descriptor descriptor) {
        return descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
    }

    private record FailureEntry(String label, Status status, @Nullable String message) {}
}
