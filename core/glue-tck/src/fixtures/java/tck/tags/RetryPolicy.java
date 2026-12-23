package tck.tags;

import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Middleware;

/** Runs what {@link Retry} tags again. */
public class RetryPolicy implements Middleware {

    public RetryPolicy(Retry retry) {}

    @Override
    public void execute(Execution execution) throws Throwable {}
}
