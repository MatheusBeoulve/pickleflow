package tck.hooks;

import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Started;

/** Arounds and observers that cannot be. */
public class HookSteps {

    @Around(scope = "suite")
    public void unknownScope(Execution execution) {}

    @Around(scope = "scenario")
    public void noExecution() {}

    @Around(scope = "run")
    @Where("@slow")
    public void filteredRun(Execution execution) {}

    @Observer
    public void notAnEvent(String event) {}

    @Observer
    @Where("@slow")
    public void filteredObserver(Started started) {}

    @Observer(order = 2)
    public void started(Started started) {}
}
