package com.example.bookstore.shipping

import com.example.bookstore.Money
import io.github.pickleflow.glue.annotation.api.When

class CarrierSteps {

    private final Shipment shipment

    CarrierSteps(Shipment shipment) {
        this.shipment = shipment
    }

    @When('I choose {carrier} for {price}')
    void choose(Carrier carrier, Money price) {
        shipment.carrier = carrier
        shipment.price = price
    }
}
