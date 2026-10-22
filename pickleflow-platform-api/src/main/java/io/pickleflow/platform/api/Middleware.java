package io.pickleflow.platform.api;

/**
 * Intercepts an {@link Invocation} around {@code next} for cross-cutting control flow such as retries, timeouts,
 * locks, setup/teardown, or conditional skipping.
 *
 * <p>Returning normally without invoking {@code next.proceed(context)} short-circuits execution and must be reported as
 * {@link Status#SKIPPED} by {@link Suite#run(Context)} rather than {@link Status#PASSED}.</p>
 */
@FunctionalInterface
public interface Middleware {

    /**
     * Executes behavior around {@code next}.
     *
     * @param context active execution context
     * @param next    downstream invocation
     * @throws Throwable on failure from this middleware or {@code next}
     */
    void execute(Context context, Invocation next) throws Throwable;
}
