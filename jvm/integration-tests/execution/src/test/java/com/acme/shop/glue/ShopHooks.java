package com.acme.shop.glue;

import com.acme.shop.support.RunRecorder;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Execution;

/**
 * Lifecycle hooks demonstrating run/feature/rule/scenario arounds, composed {@code @Where} narrowing, and observers.
 */
public class ShopHooks {

    private final RunRecorder recorder;

    public ShopHooks(RunRecorder recorder) {
        this.recorder = recorder;
    }

    @Around(scope = "run", order = 1)
    public void aroundRunOuter(Execution run) throws Throwable {
        recorder.record("around:run:1:before");
        try {
            run.proceed();
        } finally {
            recorder.record("around:run:1:after");
        }
    }

    @Around(scope = "run", order = 2)
    public void aroundRunInner(Execution run) throws Throwable {
        recorder.record("around:run:2:before");
        try {
            run.proceed();
        } finally {
            recorder.record("around:run:2:after");
        }
    }

    @Around(scope = "feature", order = 1)
    public void aroundFeature(Execution feature) throws Throwable {
        recorder.record("around:feature:" + feature.node().descriptor().name());
        feature.proceed();
    }

    @Around(scope = "rule", order = 1)
    public void aroundRule(Execution rule) throws Throwable {
        recorder.record("around:rule:" + rule.node().descriptor().name());
        rule.proceed();
    }

    @SmokeWhere
    @Around(scope = "scenario", order = 1)
    public void aroundSmoke(Execution scenario) throws Throwable {
        recorder.record("around:smoke:" + scenario.node().descriptor().name());
        scenario.proceed();
    }

    @Observer(order = 1)
    public void observe(Event event) {
        if (event instanceof Completed completed && event.node().descriptor().kind() == Descriptor.Kind.SCENARIO) {
            recorder.record("observer:scenario:" + completed.node().descriptor().name()
                    + ":" + completed.result().status());
        }
    }
}
