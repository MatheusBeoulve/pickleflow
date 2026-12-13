package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Makes the {@link Resolver} the engine adds to each lifetime a node opens.
 */
@FunctionalInterface
public interface ResolverFactory {

    /**
     * @param path the nodes from the root of the run to the node that opened the lifetime, that node last
     * @return the resolver bound to that node
     */
    Resolver resolver(List<Node> path);

    /**
     * Makes a resolver for {@code path}, optionally reusing an enclosing ancestor's already-resolved {@code parent}
     * resolver so ancestor names are not re-evaluated on descendant lifetimes.
     *
     * @param path   the nodes from the root of the run to the node that opened the lifetime, that node last
     * @param parent the enclosing lifetime's resolver, or {@code null}
     * @return the resolver bound to that node
     */
    default Resolver resolver(List<Node> path, @Nullable Resolver parent) {
        return resolver(path);
    }

    /**
     * Makes a resolver for {@code path}, optionally reusing an enclosing ancestor's already-resolved {@code parent}
     * resolver and binding named bean lookups to {@code lifetime}.
     *
     * @param path     the nodes from the root of the run to the node that opened the lifetime, that node last
     * @param parent   the enclosing lifetime's resolver, or {@code null}
     * @param lifetime the opened lifetime for this node, or {@code null}
     * @return the resolver bound to that node
     */
    default Resolver resolver(List<Node> path, @Nullable Resolver parent, @Nullable Lifetime lifetime) {
        return resolver(path, parent);
    }

    /**
     * @return placeholder and expression syntax used by resolvers this factory creates
     */
    default ValueSyntax valueSyntax() {
        return ValueSyntax.DEFAULT;
    }
}
