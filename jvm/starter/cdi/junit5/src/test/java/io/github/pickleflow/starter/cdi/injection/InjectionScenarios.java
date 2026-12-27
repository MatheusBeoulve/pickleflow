package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.cdi.CdiScenarios;

/** The container of the injection scenarios; the other step classes use it. */
@CdiScenarios(discovery = false, beanClasses = {Ledger.class, Greeters.class, AuditInterceptor.class})
@Where("@injection")
public class InjectionScenarios {

    private String note = "";

    /**
     * @return what the scenario noted on this class's glue object
     */
    public String note() {
        return note;
    }

    @Given("the @CdiScenarios class notes {string}")
    public void notes(String note) {
        this.note = note;
    }
}
