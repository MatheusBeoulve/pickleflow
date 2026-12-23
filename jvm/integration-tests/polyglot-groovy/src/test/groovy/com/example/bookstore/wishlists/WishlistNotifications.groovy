package com.example.bookstore.wishlists

import io.github.pickleflow.glue.annotation.api.Around
import io.github.pickleflow.glue.annotation.api.Observer
import io.github.pickleflow.glue.annotation.api.Then
import io.github.pickleflow.glue.annotation.api.Where
import io.github.pickleflow.platform.api.Completed
import io.github.pickleflow.platform.api.Execution

import java.util.concurrent.ConcurrentLinkedQueue

/** Wishlist scenarios that send notifications collect them in an outbox instead of e-mailing readers. */
class WishlistNotifications {

    static final Queue<String> OUTBOX = new ConcurrentLinkedQueue<>()

    @Around(scope = 'scenario')
    @Where('@notifies')
    void collectNotifications(Execution scenario) throws Throwable {
        OUTBOX.add("price alerts on for: ${scenario.node().descriptor().name()}")
        scenario.proceed()
    }

    @Observer
    static void scenarioFinished(Completed completed) {
        if (completed.node().descriptor().kind().name() == 'SCENARIO') {
            OUTBOX.add("finished: ${completed.node().descriptor().name()}")
        }
    }

    @Then('price alerts are on')
    void priceAlertsAreOn() {
        assert OUTBOX.any { it.startsWith('price alerts on for:') }
    }
}
