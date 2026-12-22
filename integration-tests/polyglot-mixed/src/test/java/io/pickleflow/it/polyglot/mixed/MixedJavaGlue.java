package io.pickleflow.it.polyglot.mixed;

import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.it.polyglot.java.lib.SharedLibrarySteps;
import org.assertj.core.api.Assertions;

import java.util.List;

public class MixedJavaGlue {

    @Then("Java confirms carrier {carrier} delivered SKU {sku}")
    public void confirm(CarrierCode carrier, SharedLibrarySteps.Sku sku) {
        SharedLibrarySteps.record("java:carrier=" + carrier.getId() + ":sku=" + sku.code());
        List<String> entries = SharedLibrarySteps.drainLog();
        Assertions.assertThat(entries).contains(
                "lib:sku=" + sku.code() + ":stock=12",
                "kt:sku=" + sku.code() + ":region=US-EAST",
                "gv:region=US-EAST:carrier=" + carrier.getId(),
                "java:carrier=" + carrier.getId() + ":sku=" + sku.code());
        // Restore SKU marker for the trailing library verification step.
        SharedLibrarySteps.record("confirmed:" + sku.code());
    }
}
