package io.github.pickleflow.interchange.events.testing;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.Outcome;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanSource;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Plans and outcomes of runs, written short: a node's path is its id up to its first {@code :}, and a failure's id
 * is its message.
 */
public final class RunEventsBuilder {

    /** When everything happens. */
    public static final Instant AT = Instant.parse("2026-12-23T10:00:00Z");

    private RunEventsBuilder() {
    }

    /**
     * @param children its features
     * @return a run, of id {@code run}
     */
    public static PlanNode run(List<PlanNode> children) {
        return new PlanNode("run", Kind.RUN, "", false, "", null, 0, 0, List.of(), List.of(), List.of(), children,
                PlanSource.NONE, null);
    }

    /**
     * @param kind     what it is
     * @param id       its id
     * @param name     its name
     * @param line     its line, or 0
     * @param children what it holds
     * @return a node that holds others
     */
    public static PlanNode container(Kind kind, String id, String name, int line, List<PlanNode> children) {
        return new PlanNode(id, kind, name, false, path(id), null, line, 0, List.of(), List.of(), List.of(), children,
                PlanSource.NONE, null);
    }

    /**
     * @param id   its id
     * @param name its name
     * @param line its line, or 0
     * @return a step
     */
    public static PlanNode step(String id, String name, int line) {
        return new PlanNode(id, Kind.STEP, name, true, path(id), null, line, 0, List.of(), List.of(), List.of(),
                List.of(), PlanSource.NONE, null);
    }

    /**
     * @param id   its id
     * @param name its name
     * @return a feature that cannot run
     */
    public static PlanNode brokenFeature(String id, String name) {
        return new PlanNode(id, Kind.FEATURE, name, true, path(id), null, 0, 0, List.of(), List.of(), List.of(),
                List.of(), PlanSource.NONE, null);
    }

    private static String path(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(0, colon);
    }

    /**
     * @param millis how long it took
     * @return a passing outcome
     */
    public static Outcome passed(long millis) {
        return new Outcome(Status.PASSED, Duration.ofMillis(millis), null);
    }

    /**
     * @param status  how it ended
     * @param failure why, or {@code null}
     * @param millis  how long it took
     * @return the outcome
     */
    public static Outcome outcome(Status status, @Nullable Failure failure, long millis) {
        return new Outcome(status, Duration.ofMillis(millis), failure);
    }

    /**
     * @param message its message, and its id
     * @return a failure of type {@code AssertionError} and no cause
     */
    public static Failure failure(String message) {
        return new Failure(message, message, "AssertionError", "AssertionError: " + message, null, List.of());
    }
}
