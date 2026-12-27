package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class whose step method runs in a transaction of its own, through the proxy Spring wraps it in. */
public class TransactionalSteps {
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    @Then("a step method's own @Transactional applies")
    public void own() {
        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
    }
}
