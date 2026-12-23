package io.github.pickleflow.glue.model.api;

/**
 * When a hook runs relative to what it wraps.
 *
 * @since 0.1.0
 */
public enum HookPhase {
    /** Around it: the hook proceeds with it. */
    AROUND,
    /** Before it. */
    BEFORE,
    /** After it, whether it passed or not. */
    AFTER
}
