package com.example.bookstore.giftcards

import com.example.bookstore.Money
import com.example.bookstore.testkit.BookstoreSession
import io.github.pickleflow.gherkin.model.DataTable
import io.github.pickleflow.glue.annotation.api.DataTableType
import io.github.pickleflow.glue.annotation.api.DocStringType
import io.github.pickleflow.glue.annotation.api.Given
import io.github.pickleflow.glue.annotation.api.ParameterType
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.When
import org.assertj.core.api.Assertions.assertThat

class GiftCardSteps(session: BookstoreSession) {

    private val store = session.store()
    private val cards = mutableMapOf<GiftCardCode, GiftCard>()
    private var message: GiftMessage? = null

    @ParameterType(value = "{giftcard}", regexps = ["GC-\\d{4}-\\d{4}"], example = "GC-1234-5678")
    fun giftCardCode(code: String) = GiftCardCode(code)

    @DataTableType
    fun giftCards(table: DataTable): List<GiftCard> = table.asMaps().map { row ->
        GiftCard(GiftCardCode(row.getValue("code")), Money.of(row.getValue("balance"), store.currency().currencyCode))
    }

    @DocStringType("text")
    fun giftMessage(text: String) = GiftMessage(text.trim())

    @Given("these gift cards were sold:")
    fun giftCardsSold(sold: List<GiftCard>) {
        sold.forEach { cards[it.code] = it }
    }

    @When("I pay with gift card {giftcard}")
    fun payWith(code: GiftCardCode) {
        val card = cards.getValue(code)
        val total = store.cartTotal()
        assertThat(card.balance.amount()).`as`("balance of %s", code.value).isGreaterThanOrEqualTo(total.amount())
        store.checkOut()
        cards[code] = card.copy(balance = Money(card.balance.amount() - total.amount(), card.balance.currency()))
    }

    @When("I write on the gift card:")
    fun write(written: GiftMessage) {
        message = written
    }

    @Then("gift card {giftcard} has {price} left")
    fun balanceLeft(code: GiftCardCode, expected: Money) {
        assertThat(balanceOf(code)).isEqualTo(expected)
    }

    @Then("the gift card reads {string}")
    fun reads(expected: String) {
        assertThat(message?.text).isEqualTo(expected)
    }

    // Kotlin compiles default arguments to a synthetic balanceOf$default: the indexer must leave it alone.
    private fun balanceOf(code: GiftCardCode, fallback: Money? = null): Money =
        cards[code]?.balance ?: fallback ?: error("no gift card ${code.value} was sold")
}
