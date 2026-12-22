package io.pickleflow.it.polyglot.kotlin

import io.pickleflow.gherkin.model.DataTable
import io.pickleflow.glue.annotation.api.Around
import io.pickleflow.glue.annotation.api.DataTableType
import io.pickleflow.glue.annotation.api.DocStringType
import io.pickleflow.glue.annotation.api.Given
import io.pickleflow.glue.annotation.api.Observer
import io.pickleflow.glue.annotation.api.ParameterType
import io.pickleflow.glue.annotation.api.Then
import io.pickleflow.glue.annotation.api.When
import io.pickleflow.glue.annotation.api.Where
import io.pickleflow.platform.api.Completed
import io.pickleflow.platform.api.Execution
import org.assertj.core.api.Assertions.assertThat
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicInteger

data class KtMoney(val amount: BigDecimal, val currency: String)

data class KtOrder(val item: String, val qty: Int)

data class KtNote(val text: String)

class KotlinSteps {

    private var balance: KtMoney = KtMoney(BigDecimal.ZERO, "USD")
    private var orders: List<KtOrder> = emptyList()
    private var lastNote: KtNote = KtNote("")
    private var counter: Int = 0

    @ParameterType(value = "{ktmoney}", regexps = ["([0-9]+\\.[0-9]{2}) ([A-Z]{3})"], valueGroup = 0)
    fun parseMoney(raw: String): KtMoney {
        val parts = raw.split(" ", limit = 2)
        return KtMoney(BigDecimal(parts[0]), parts[1])
    }

    @DataTableType
    fun parseOrders(table: DataTable): List<KtOrder> =
        table.asMaps().map { row -> KtOrder(row["item"]!!, row["qty"]!!.toInt()) }

    @DocStringType("text", "plain")
    fun parseNote(body: String): KtNote = KtNote(body.trim())

    @Around(scope = "scenario", order = 1)
    @Where("@kt-hook")
    fun aroundScenario(execution: Execution) {
        hookCalls.incrementAndGet()
        execution.proceed()
    }

    @Observer(order = 1)
    fun observeCompleted(event: Completed) {
        if (event.node().descriptor().kind().name == "SCENARIO") {
            observedScenarios.incrementAndGet()
        }
    }

    @Given("a Kotlin account with {ktmoney}")
    fun account(initial: KtMoney) {
        balance = initial
    }

    @When("Kotlin processes {int} events for {string}")
    fun processEvents(n: Int, label: String) {
        assertThat(label).isNotBlank()
        counter += n
    }

    @When("Kotlin submits orders:")
    fun submitOrders(items: List<KtOrder>) {
        orders = items
    }

    @When("Kotlin attaches note:")
    fun attachNote(note: KtNote) {
        lastNote = note
    }

    // Companion / default-arg helper verifying $default synthetics are ignored by JandexGlueReader
    fun helperWithDefault(x: Int = 10, y: String = "ok"): String = "$x:$y"

    @Then("the Kotlin account holds {ktmoney} with {int} events")
    fun verifyAccount(expected: KtMoney, expectedEvents: Int) {
        assertThat(balance).isEqualTo(expected)
        assertThat(counter).isEqualTo(expectedEvents)
        assertThat(helperWithDefault()).isEqualTo("10:ok")
    }

    @Then("Kotlin recorded {int} orders and note {string}")
    fun verifyOrders(expectedCount: Int, expectedText: String) {
        assertThat(orders).hasSize(expectedCount)
        assertThat(lastNote.text).isEqualTo(expectedText)
    }

    companion object {
        val hookCalls = AtomicInteger()
        val observedScenarios = AtomicInteger()
    }
}

object KotlinStaticSteps {

    @JvmStatic
    @Given("Kotlin object logs {string}")
    fun logValue(value: String) {
        assertThat(value).isNotBlank()
    }

    @JvmStatic
    @Then("Kotlin observer saw scenarios")
    fun verifyObserver() {
        assertThat(KotlinSteps.hookCalls.get()).isGreaterThanOrEqualTo(1)
    }
}
