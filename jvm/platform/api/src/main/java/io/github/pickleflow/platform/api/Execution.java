package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;

/**
 * The run of a node, as a {@link Middleware} sees it.
 *
 * @since 0.1.0
 */
public interface Execution {

    /**
     * @return the node being run
     */
    Node node();

    /**
     * @return the lifetime the middleware runs in: for a policy, the parent's, or for the root the one given to
     *         {@link Engine#run}; for an around, the node's own, or the nearest enclosing one when the node opens none
     */
    Lifetime lifetime();

    /**
     * @return how what {@link #proceed()} wrapped most recently ended, or {@code null} before it ran or for a policy
     */
    default @Nullable Status status() {
        return null;
    }

    /**
     * @return what ended what {@link #proceed()} wrapped most recently, the failure or {@link PendingException} it
     *         threw, or {@code null} when it passed, before it ran, or for a policy
     * @since 0.1.0
     */
    default @Nullable Throwable failure() {
        return null;
    }

    /**
     * Tells the run's listeners of something while the node runs: a {@link Published} event of the node, belonging to
     * the attempt running then. Any thread may call it while what this execution wraps runs: for an around, until its
     * attempt finishes; for a policy, until the node completes.
     *
     * @param type    what it is, such as {@value Published#ATTACHMENT}
     * @param data    its data, by name
     * @param content what it carries as a whole, or {@code null}
     * @throws NullPointerException     if {@code type}, {@code data}, a name or a value is {@code null}
     * @throws IllegalArgumentException if {@code type} or a name is blank
     * @throws IllegalStateException    once what this execution wraps is over
     * @since 0.1.0
     */
    void publish(String type, Map<String, Value> data, @Nullable Content content);

    /**
     * Hands {@code resource} to the run, to close when the run ends: when the lifetime given to {@link Engine#run} is
     * closed, after every scope of the run ended. A middleware hands over so what outlives the node it wraps, such as
     * a framework context it keeps for later scopes of the run. A resource handed over again, by this node or another,
     * is closed once.
     *
     * @param resource the resource to close when the run ends
     * @throws NullPointerException if {@code resource} is {@code null}
     * @since 0.1.0
     */
    void onRunEnd(AutoCloseable resource);

    /**
     * Runs what the middleware wraps: the next middleware, or the node itself; {@link Node} says how many times a
     * policy and an around may call it.
     *
     * @throws IllegalStateException if an around calls it a second time
     * @throws Throwable             the failure or {@link PendingException} that ended what it wraps, a stopping
     *                               child's included (see {@link OnChildFailure#STOP})
     */
    void proceed() throws Throwable;

    /**
     * Runs what the middleware wraps using {@code lifetime} in place of {@link #lifetime()}, entering {@code lifetime}
     * on the executing thread while it runs when it differs from {@link #lifetime()}.
     *
     * @param lifetime the lifetime to proceed with
     * @throws UnsupportedOperationException if this execution does not support replacing its lifetime
     * @throws IllegalStateException         if an around calls it a second time
     * @throws NullPointerException          if {@code lifetime} is {@code null}
     * @throws Throwable                     the failure or {@link PendingException} that ended what it wraps
     * @since 0.1.0
     */
    @SuppressWarnings({"ReferenceEquality", "resource"}) // identity check; borrowed lifetime owned by caller
    default void proceed(Lifetime lifetime) throws Throwable {
        Objects.requireNonNull(lifetime, "lifetime");
        if (lifetime == lifetime()) {
            proceed();
            return;
        }
        throw new UnsupportedOperationException("This execution does not support replacing its lifetime");
    }
}
