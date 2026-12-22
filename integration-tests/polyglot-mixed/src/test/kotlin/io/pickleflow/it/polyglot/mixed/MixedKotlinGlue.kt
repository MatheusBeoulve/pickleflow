package io.pickleflow.it.polyglot.mixed

import io.pickleflow.glue.annotation.api.ParameterType
import io.pickleflow.glue.annotation.api.When
import io.pickleflow.it.polyglot.java.lib.SharedLibrarySteps

data class RegionCode(val name: String)

data class CarrierCode(val id: String)

class MixedKotlinGlue {

    @ParameterType(value = "{region}", regexps = ["[A-Z]{2}-[A-Z]+"], valueGroup = 0)
    fun parseRegion(raw: String): RegionCode = RegionCode(raw)

    @When("Kotlin routes SKU {sku} to region {region}")
    fun route(sku: SharedLibrarySteps.Sku, region: RegionCode) {
        SharedLibrarySteps.record("kt:sku=${sku.code}:region=${region.name}")
    }
}
