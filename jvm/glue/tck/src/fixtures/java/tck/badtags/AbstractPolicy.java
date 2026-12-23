package tck.badtags;

import io.github.pickleflow.platform.api.Middleware;

/** No instance of an abstract policy can be made. */
public abstract class AbstractPolicy implements Middleware {

    public AbstractPolicy(Flaky flaky) {}
}
