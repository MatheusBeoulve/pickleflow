package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A node of a run's tree, as planned before it runs.
 *
 * @param id        what identifies it within the run
 * @param kind      what it is
 * @param name      its name, as the feature file gives it; may be empty
 * @param leaf      whether it runs as one piece, with no children of its own: a step, or a feature that cannot run
 * @param path      the feature file it is in, as a path relative to where the run reads features; empty for the run
 * @param uri       the feature file it is in, as a URI, or {@code null} when not known
 * @param line      the line it starts on, from 1; 0 when not known
 * @param column    the column it starts on, from 1; 0 when not known
 * @param tags      the names of its tags, each with its leading {@code @}
 * @param policies  what wraps it from outside, outermost first, as each declares itself
 * @param arounds   what wraps it from inside its lifetime, outermost first, as each declares itself
 * @param children  what it holds, in the order the feature file gives them
 * @param source    how the feature file writes it, as far as known
 * @param match     for a step a definition matches, the definition and what its captures took; {@code null} for
 *                  anything else, so a step with none is one no definition matches
 * @since 0.1.0
 */
public record PlanNode(String id, Kind kind, String name, boolean leaf, String path, @Nullable String uri, int line,
                       int column, List<String> tags, List<PlanPolicy> policies, List<PlanAround> arounds,
                       List<PlanNode> children, PlanSource source, @Nullable PlanMatch match) {

    /**
     * @throws NullPointerException     if a component but {@code uri} or {@code match} is {@code null}
     * @throws IllegalArgumentException if {@code id} is blank, a position is negative, or a leaf has children
     */
    public PlanNode {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("a node needs an id");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(path, "path");
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("node '" + id + "' has a negative position");
        }
        tags = List.copyOf(tags);
        policies = List.copyOf(policies);
        arounds = List.copyOf(arounds);
        children = List.copyOf(children);
        if (leaf && !children.isEmpty()) {
            throw new IllegalArgumentException("leaf '" + id + "' has children");
        }
        Objects.requireNonNull(source, "source");
    }

    /**
     * @return its name; when it has none, {@code Examples} for an {@code Examples} table, as the feature file shows it
     *         untitled, and its id for anything else
     */
    public String displayName() {
        if (!name.isBlank()) {
            return name;
        }
        return kind == Kind.EXAMPLES ? "Examples" : id;
    }
}
