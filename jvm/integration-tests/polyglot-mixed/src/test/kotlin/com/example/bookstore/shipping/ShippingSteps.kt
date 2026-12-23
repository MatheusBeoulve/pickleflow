package com.example.bookstore.shipping

import io.github.pickleflow.glue.annotation.api.Given

class ShippingSteps(private val shipment: Shipment) {

    @Given("I live in {region}")
    fun liveIn(region: Region) {
        shipment.region = region
    }
}
