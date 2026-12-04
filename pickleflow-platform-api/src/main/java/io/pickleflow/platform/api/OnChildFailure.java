package io.pickleflow.platform.api;

/** What a failing child does to its siblings and to its container. */
public enum OnChildFailure {

    /** The remaining children are skipped and the container fails, as a scenario does when a step fails. */
    STOP,

    /**
     * The remaining children run, and the container's result reflects only its own policies and arounds, as a feature
     * or rule does when one of its scenarios fails.
     */
    CONTINUE
}
