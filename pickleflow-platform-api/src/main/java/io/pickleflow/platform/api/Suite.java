package io.pickleflow.platform.api;

/**
 * Composable execution {@link Node} grouping named {@link Invocation} actions or nested child {@link Node}s
 * with suite-, worker-, and child-level {@link Middleware}.
 *
 * <p>Intermediate configuration methods ({@link #around(int, Middleware)}, {@link #aroundWorker(int, Middleware)},
 * {@link #aroundEach(int, Middleware)}, {@link #add(Node)}, and {@link #add(String, Invocation)}) return a chained
 * {@link Suite} without running it. Registered middlewares compose outermost-to-innermost as {@code around} (once
 * per suite) &rarr; {@code aroundWorker} (once per worker lane with a worker child
 * {@link io.pickleflow.injection.api.ObjectFactory} scope) &rarr; {@code aroundEach} (once per direct child) &rarr;
 * child. Terminal execution uses {@link #run(Context)}, which manages execution scope lifecycle, detects
 * short-circuited {@link Status#SKIPPED} executions when {@link Middleware} does not invoke {@code next.proceed(ctx)},
 * and captures failures as {@link Status#FAILED}; {@link #proceed(Context)} remains available for composable nesting
 * inside outer suites or retries.</p>
 *
 * <p>Middlewares always run; only actions are cut short. Once a direct child fails, the later children still pass
 * through {@code aroundEach} but are not run, and the failure reaches {@code aroundWorker} and {@code around} from
 * {@code next.proceed(ctx)}, where a middleware may handle it (a retry runs {@code next} again).</p>
 */
public interface Suite extends Node {

    /**
     * Registers suite-level {@code middleware} executed once around this entire suite in ascending {@code order}
     * (lower runs outermost).
     *
     * @param order      ordering priority (lower runs outermost)
     * @param middleware suite-level middleware
     * @return suite including {@code middleware}
     */
    Suite around(int order, Middleware middleware);

    /**
     * Registers worker-level {@code middleware} executed once per worker lane in ascending {@code order} (lower runs
     * outermost) inside a worker child {@link io.pickleflow.injection.api.ObjectFactory} scope.
     *
     * @param order      ordering priority (lower runs outermost)
     * @param middleware worker-level middleware
     * @return suite including {@code middleware}
     */
    Suite aroundWorker(int order, Middleware middleware);

    /**
     * Registers child-level {@code middleware} executed individually around each direct child action or sub-suite in
     * ascending {@code order} (lower runs outermost).
     *
     * @param order      ordering priority (lower runs outermost)
     * @param middleware child-level middleware
     * @return suite including {@code middleware}
     */
    Suite aroundEach(int order, Middleware middleware);

    /**
     * Appends a nested child {@link Node}, returning the updated suite for chaining.
     *
     * @param child nested child node (for example a sub-{@link Suite}; a leaf is a suite with one action)
     * @return suite including {@code child}
     */
    Suite add(Node child);

    /**
     * Appends a named {@code action} to this suite, returning the updated suite for chaining.
     *
     * @param name   action label
     * @param action executable invocation
     * @return suite including the appended action
     */
    Suite add(String name, Invocation action);
}
