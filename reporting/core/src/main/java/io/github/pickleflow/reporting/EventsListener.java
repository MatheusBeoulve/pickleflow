package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;

/**
 * Writes a run's events as they happen, in the interchange {@link RunEvents events format}: newline-delimited JSON,
 * one event a line, for editors and tools to follow the run.
 *
 * @since 0.1.0
 */
public final class EventsListener implements RunListener {

    private final Appendable out;
    private final @Nullable URI file;
    private boolean closed;

    /**
     * @param out  where to write the lines, each in one piece
     * @param file the file {@code out} writes, as an absolute {@code file:} URI, for the plan's feature files to be
     *             written relative to it; {@code null} when it is not a file, to write them as the run gives them
     */
    public EventsListener(Appendable out, @Nullable URI file) {
        this.out = Objects.requireNonNull(out, "out");
        this.file = file;
    }

    @Override
    public void on(RunEvent event) {
        Objects.requireNonNull(event, "event");
        if (closed) {
            return;
        }
        RunEvent written = file != null && event instanceof Plan plan
                ? new Plan(plan.producer(), relative(plan.root()), plan.at())
                : event;
        Output.append(out, JsonLine.write(RunEvents.write(written)) + "\n");
    }

    /** {@code node}, its places relative to the file. */
    private PlanNode relative(PlanNode node) {
        String uri = node.uri() == null ? null : Places.relative(file, node.uri());
        return new PlanNode(node.id(), node.kind(), node.name(), node.leaf(), node.path(), uri, node.line(),
                node.column(), node.tags(), node.policies(), node.arounds(),
                node.children().stream().map(this::relative).toList(), node.source(), node.match());
    }

    @Override
    public void close() {
        closed = true;
    }
}
