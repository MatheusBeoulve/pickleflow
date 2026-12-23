package tck.tags;

import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Middleware;

/** Runs what {@link Retry} tags again. */
public class RetryPolicy implements Middleware {

    public RetryPolicy(Retry retry) {}

    @Override
    public void execute(Execution execution) throws Throwable {}
}
