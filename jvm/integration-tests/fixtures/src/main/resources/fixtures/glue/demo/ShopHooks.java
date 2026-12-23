package demo;

import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Execution;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class ShopHooks {

    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    @Around(scope = "run", order = 10)
    public void wrapRun(Execution run) throws Throwable {
        EVENTS.add("around:run:before");
        try {
            run.proceed();
        } finally {
            EVENTS.add("around:run:after");
        }
    }

    @Around(scope = "feature", order = 1)
    public void wrapFeature(Execution feature) throws Throwable {
        EVENTS.add("around:feature:" + feature.node().descriptor().name());
        feature.proceed();
    }

    @Around(scope = "rule", order = 1)
    public void wrapRule(Execution rule) throws Throwable {
        EVENTS.add("around:rule:" + rule.node().descriptor().name());
        rule.proceed();
    }

    @Where("@Smoke")
    @Around(scope = "scenario", order = 1)
    public void wrapSmokeScenario(Execution scenario) throws Throwable {
        EVENTS.add("around:smoke:" + scenario.node().descriptor().name());
        scenario.proceed();
    }

    @Observer(order = 10)
    public void observe(Event event) {
        if (event instanceof Completed completed && event.node().descriptor().kind() == Descriptor.Kind.SCENARIO) {
            EVENTS.add("observer:scenario:" + completed.node().descriptor().name() + ":" + completed.result().status());
        }
    }
}
