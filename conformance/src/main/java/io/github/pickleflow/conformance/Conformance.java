package io.github.pickleflow.conformance;

import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.NodeStarted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.Status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Checks a run against a case: what a host's run of a case's features, told of as interchange events, made of them.
 *
 * @since 0.1.0
 */
public final class Conformance {

    /** Where the cases are on the class path, each in a folder of its name. */
    public static final String CASES = "pickleflow/conformance/cases/";

    /** The class path resource listing the cases' names, a JSON array. */
    public static final String INDEX = CASES + "index.json";

    private Conformance() {
    }

    /**
     * @param events a run's events
     * @return the run they tell of, every node's name, status, attempts and failure message given; a node that
     *         never completed is {@link Status#SKIPPED}
     * @throws IllegalArgumentException if they have no plan
     */
    public static ExpectedNode observed(List<RunEvent> events) {
        Objects.requireNonNull(events, "events");
        PlanNode root = null;
        Map<String, NodeCompleted> completed = new HashMap<>();
        // a node's attempts are its starts since it last completed: the steps of a scenario run again complete again
        Map<String, Integer> starts = new HashMap<>();
        Map<String, Integer> attempts = new HashMap<>();
        for (RunEvent event : events) {
            if (event instanceof Plan plan && root == null) {
                root = plan.root();
            } else if (event instanceof NodeStarted started) {
                starts.merge(started.node(), 1, Integer::sum);
            } else if (event instanceof NodeCompleted done) {
                completed.put(done.node(), done);
                Integer started = starts.remove(done.node());
                attempts.put(done.node(), started == null ? 0 : started);
            }
        }
        if (root == null) {
            throw new IllegalArgumentException("the run told of no plan");
        }
        return observed(root, completed, attempts);
    }

    private static ExpectedNode observed(PlanNode node, Map<String, NodeCompleted> completed,
                                         Map<String, Integer> attempts) {
        List<ExpectedNode> children = new ArrayList<>();
        for (PlanNode child : node.children()) {
            children.add(observed(child, completed, attempts));
        }
        NodeCompleted done = completed.get(node.id());
        if (done == null) {
            return new ExpectedNode(node.kind(), node.name(), Status.SKIPPED, 0, null, children);
        }
        var failure = done.outcome().failure();
        return new ExpectedNode(node.kind(), node.name(), done.outcome().status(), attempts.getOrDefault(node.id(), 0),
                failure == null ? null : failure.message(), children);
    }

    /**
     * @param expected the run a case expects
     * @param observed the run a host made
     * @return how they differ, each with where; empty when the run conforms
     */
    public static List<String> differences(ExpectedNode expected, ExpectedNode observed) {
        List<String> differences = new ArrayList<>();
        compare(expected, observed, "run", differences);
        return List.copyOf(differences);
    }

    private static void compare(ExpectedNode expected, ExpectedNode observed, String where, List<String> differences) {
        if (expected.kind() != observed.kind()) {
            differences.add(where + ": expected a " + expected.kind() + " but was a " + observed.kind());
            return;
        }
        if (expected.name() != null && !expected.name().equals(observed.name())) {
            differences.add(where + ": expected the name '" + expected.name() + "' but was '" + observed.name() + "'");
        }
        if (expected.status() != observed.status()) {
            differences.add(where + ": expected " + expected.status() + " but was " + observed.status());
        }
        if (expected.attempts() != null && !expected.attempts().equals(observed.attempts())) {
            differences.add(where + ": expected " + expected.attempts() + " attempts but was " + observed.attempts());
        }
        if (expected.failure() != null && !expected.failure().equals(observed.failure())) {
            differences.add(where + ": expected the failure '" + expected.failure() + "' but was '"
                    + observed.failure() + "'");
        }
        int count = Math.max(expected.children().size(), observed.children().size());
        for (int i = 0; i < count; i++) {
            if (i >= expected.children().size()) {
                differences.add(where + ": did not expect " + label(observed.children().get(i)));
            } else if (i >= observed.children().size()) {
                differences.add(where + ": expected " + label(expected.children().get(i)) + ", which the run lacks");
            } else {
                compare(expected.children().get(i), observed.children().get(i),
                        where + " > " + label(expected.children().get(i)), differences);
            }
        }
    }

    private static String label(ExpectedNode node) {
        return node.kind() + (node.name() == null ? "" : " '" + node.name() + "'");
    }

    /**
     * @param expected the diagnostics a validation case expects
     * @param observed the diagnostics a host found, in the order of where they start
     * @return how they differ; empty when the host conforms. The arguments a case gives must be there, the others
     *         are not checked
     */
    public static List<String> diagnosticDifferences(List<ExpectedDiagnostic> expected,
                                                     List<ExpectedDiagnostic> observed) {
        List<String> differences = new ArrayList<>();
        List<ExpectedDiagnostic> unmatched = new ArrayList<>(observed);
        for (ExpectedDiagnostic want : expected) {
            ExpectedDiagnostic found = unmatched.stream().filter(seen -> matches(want, seen)).findFirst().orElse(null);
            if (found == null) {
                differences.add("expected " + describe(want) + ", which the host did not find");
            } else {
                unmatched.remove(found);
            }
        }
        for (ExpectedDiagnostic extra : unmatched) {
            differences.add("did not expect " + describe(extra));
        }
        return differences;
    }

    private static boolean matches(ExpectedDiagnostic want, ExpectedDiagnostic seen) {
        return want.file().equals(seen.file()) && want.code().equals(seen.code()) && want.severity().equals(seen.severity())
                && want.line() == seen.line() && want.column() == seen.column()
                && seen.arguments().entrySet().containsAll(want.arguments().entrySet());
    }

    private static String describe(ExpectedDiagnostic diagnostic) {
        return diagnostic.severity() + " " + diagnostic.code() + " at " + diagnostic.file() + ":" + diagnostic.line() + ":"
                + diagnostic.column()
                + (diagnostic.arguments().isEmpty() ? "" : " " + diagnostic.arguments());
    }

    /**
     * @param node a run, as a case expects it or a run made it
     * @return it as a case's {@code run} writes it, plain data, such as to start a new case from a run
     */
    public static Map<String, Object> write(ExpectedNode node) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", node.kind().name());
        if (node.name() != null) {
            data.put("name", node.name());
        }
        data.put("status", node.status().name());
        if (node.attempts() != null) {
            data.put("attempts", node.attempts());
        }
        if (node.failure() != null) {
            data.put("failure", node.failure());
        }
        if (!node.children().isEmpty()) {
            data.put("children", node.children().stream().map(Conformance::write).toList());
        }
        return data;
    }
}
