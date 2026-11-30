package io.pickleflow.processor.api;

import io.pickleflow.platform.api.Context;

/** Runs one step; generated code calls the glue bound to it with the step's arguments as literals. */
@FunctionalInterface
public interface StepAction {

    /**
     * @param context the scenario's context
     * @param node    the step
     * @throws Throwable when the step fails
     */
    void run(Context context, GherkinNode node) throws Throwable;
}
