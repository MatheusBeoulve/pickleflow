package com.example.bookstore.giftcards

import io.github.pickleflow.glue.annotation.api.Around
import io.github.pickleflow.glue.annotation.api.Observer
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.Where
import io.github.pickleflow.platform.api.Completed
import io.github.pickleflow.platform.api.Descriptor
import io.github.pickleflow.platform.api.Execution
import org.assertj.core.api.Assertions.assertThat
import java.util.concurrent.ConcurrentHashMap

/** The fraud team's glue: a Kotlin object, its glue methods static. */
object FraudChecks {

    private val checkedScenarios = ConcurrentHashMap.newKeySet<String>()
    private val finishedScenarios = ConcurrentHashMap.newKeySet<String>()

    @JvmStatic
    @Around(scope = "scenario")
    @Where("@fraud-check")
    fun checkForFraud(scenario: Execution) {
        checkedScenarios += scenario.node().descriptor().name()
        scenario.proceed()
    }

    @JvmStatic
    @Observer
    fun scenarioFinished(completed: Completed) {
        if (completed.node().descriptor().kind() == Descriptor.Kind.SCENARIO) {
            finishedScenarios += completed.node().descriptor().name()
        }
    }

    @JvmStatic
    @Then("the payment was checked for fraud")
    fun checkedForFraud() {
        assertThat(checkedScenarios).isNotEmpty()
    }
}
