package io.pickleflow.starter.test;

import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.Middleware;

@Glue
public class BrowserPool {

    private final RunRecorder recorder;

    public BrowserPool(RunRecorder recorder) {
        this.recorder = recorder;
    }

    @Browser
    @Middleware(scope = Middleware.Scope.WORKER, order = 0)
    void openBrowserWorker(Browser browser, Context ctx, Invocation next) throws Throwable {
        int id = recorder.workerStarts.incrementAndGet();
        ctx.objects().register(BrowserSession.class, new BrowserSession(browser.value(), id));
        next.proceed(ctx);
    }
}
