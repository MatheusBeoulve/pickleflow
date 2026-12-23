package com.example.bookstore.shipping

import io.github.pickleflow.glue.annotation.api.ParameterType

/** A region the store ships to, such as `EU-WEST`. */
data class Region(val code: String)

/** A carrier's code, such as `DHL-7`. */
data class Carrier(val code: String)

/** The shipping team declares its converters in Kotlin; the Groovy and Java glue use them too. */
class ShippingTypes {

    @ParameterType(value = "{region}", regexps = ["[A-Z]{2}-[A-Z]+"], example = "EU-WEST")
    fun region(code: String) = Region(code)

    @ParameterType(value = "{carrier}", regexps = ["[A-Z]+-\\d+"], example = "DHL-7")
    fun carrier(code: String) = Carrier(code)
}
