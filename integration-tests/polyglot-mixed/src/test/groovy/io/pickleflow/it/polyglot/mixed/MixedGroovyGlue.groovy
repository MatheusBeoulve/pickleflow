package io.pickleflow.it.polyglot.mixed

import io.pickleflow.glue.annotation.api.ParameterType
import io.pickleflow.glue.annotation.api.When
import io.pickleflow.it.polyglot.java.lib.SharedLibrarySteps

class MixedGroovyGlue {

    @ParameterType(value = '{carrier}', regexps = 'CAR-[0-9]+', valueGroup = 0)
    CarrierCode parseCarrier(String raw) {
        return new CarrierCode(raw)
    }

    @When('Groovy ships region {region} via {carrier}')
    void ship(RegionCode region, CarrierCode carrier) {
        SharedLibrarySteps.record("gv:region=${region.name}:carrier=${carrier.id}")
    }
}
