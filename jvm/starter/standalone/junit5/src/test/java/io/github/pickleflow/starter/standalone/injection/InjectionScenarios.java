package io.github.pickleflow.starter.standalone.injection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.standalone.GuiceScenarios;

/** The injector of the injection scenarios; the other step classes use it. */
@GuiceScenarios(modules = InjectionModule.class)
@Where("@injection")
public class InjectionScenarios {

    private String note = "";

    /**
     * @return what the scenario noted on this class's glue object
     */
    public String note() {
        return note;
    }

    @Given("the @GuiceScenarios class notes {string}")
    public void notes(String note) {
        this.note = note;
    }
}
