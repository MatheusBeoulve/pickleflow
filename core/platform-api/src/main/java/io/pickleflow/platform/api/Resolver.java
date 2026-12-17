package io.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

/**
 * Resolves the placeholders and expressions of text written in a feature file, such as a step's text, a table cell
 * or a tag attribute, using the project's {@link io.pickleflow.gherkin.model.ValueSyntax ValueSyntax} ({@code ${...}}
 * and {@code #{...}} by default), for the node running now.
 *
 * <p>The engine adds one, bound to the node, to every lifetime a node opens, and the runtime adds one bound to the
 * run's node to the run's lifetime, which opens none, before anything runs in it, so that run arounds and observers
 * read configuration too. Glue gets it with {@code lifetime.getInstance(Resolver.class)}.</p>
 *
 * @since 0.1.0
 */
public interface Resolver {

    /**
     * @param raw the text as written
     * @return the text with every placeholder and expression replaced by its value
     */
    String text(String raw);

    /**
     * Resolves the display name of {@code node}. A resolver bound to the node or to an ancestor that can reach the
     * node should resolve the names of the elements around it on the way; the default only resolves against this
     * resolver's own context and is therefore correct only for the node this resolver is bound to.
     *
     * @param node the node whose descriptor name to resolve
     * @return the node's resolved name
     */
    default String nameOf(Node node) {
        return text(node.descriptor().name());
    }

    /**
     * @param raw the text as written
     * @return the typed value when {@code raw} is a single placeholder or expression (such as a number), the resolved
     *         text otherwise, or {@code null} when it resolves to nothing
     */
    @Nullable Object value(String raw);
}
