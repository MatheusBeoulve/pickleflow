package io.pickleflow.platform.api;

/**
 * Continuation or executable action unit invoked against an active {@link Context}.
 */
@FunctionalInterface
public interface Invocation {

    /**
     * Proceeds with this invocation against {@code context}.
     *
     * @param context active execution context
     * @throws Throwable on assertion failure or unexpected error
     */
    void proceed(Context context) throws Throwable;
}
