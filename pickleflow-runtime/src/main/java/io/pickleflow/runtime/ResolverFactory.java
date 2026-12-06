package io.pickleflow.runtime;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;

/**
 * Makes the {@link Resolver} the engine adds to each lifetime a node opens.
 */
@FunctionalInterface
public interface ResolverFactory {

    /**
     * @param node     the node that opened {@code lifetime}
     * @param lifetime the lifetime it opened
     * @return the resolver bound to {@code node}
     */
    Resolver resolver(Node node, Lifetime lifetime);
}
