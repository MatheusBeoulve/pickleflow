package io.github.pickleflow.platform.api;

import java.util.Map;

/**
 * Implemented by the {@link Middleware} a {@link PolicyBy @PolicyBy} tag makes, to declare data of itself that the
 * run's plan carries before anything runs, such as that it may run a node again
 * ({@value Policy#RERUNS}); reports and tools read what they know of it and skip the rest.
 *
 * @since 0.1.0
 */
public interface Attributed {

    /**
     * @return what it declares of itself, by name; a name starting with {@code pickleflow.} is one PickleFlow defines
     */
    Map<String, Value> attributes();
}
