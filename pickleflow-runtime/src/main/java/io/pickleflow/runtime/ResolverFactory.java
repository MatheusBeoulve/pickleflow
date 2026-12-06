package io.pickleflow.runtime;

import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Resolver;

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
}
