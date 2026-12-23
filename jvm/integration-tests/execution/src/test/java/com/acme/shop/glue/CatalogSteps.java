package com.acme.shop.glue;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.support.ShoppingSession;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.util.List;

/**
 * Catalog and inventory steps using scenario-scoped {@link ShoppingSession} and run-scoped {@link RunRecorder}.
 */
public class CatalogSteps {

    private final ShoppingSession session;
    private final RunRecorder recorder;

    public CatalogSteps(ShoppingSession session, RunRecorder recorder) {
        this.session = session;
        this.recorder = recorder;
    }

    @Arrange("a configured tenant {word}")
    public void configureTenant(String tenant) {
        session.setTenant(tenant);
    }

    @Given("the catalog includes {sku}")
    public void includeSku(ShopConverters.Sku sku) {
        session.addItem(sku.code());
    }

    @Given("a stocked table:")
    public void stockedTable(List<ShopConverters.LineItem> items) {
        for (ShopConverters.LineItem item : items) {
            session.addItem(item.sku());
        }
    }

    @When("adding customer note {string}")
    public void addNote(String note) {
        session.addNote(note);
    }

    @When("an exclusive inventory update runs for {int} ms")
    public void exclusiveInventoryUpdate(long millis) throws InterruptedException {
        recorder.enterWriteSection();
        try {
            Thread.sleep(millis);
        } finally {
            recorder.leaveWriteSection();
        }
    }

    @When("a pooled browser session runs for {int} ms")
    public void pooledBrowser(long millis) throws InterruptedException {
        recorder.enterBrowserPool();
        try {
            Thread.sleep(millis);
        } finally {
            recorder.leaveBrowserPool();
        }
    }

    @Then("only one item {sku} is in the scenario cart")
    public void assertSingleItem(ShopConverters.Sku expected) {
        if (!session.items().equals(List.of(expected.code()))) {
            throw new AssertionError("Expected isolated cart with " + expected.code() + ", got " + session.items());
        }
    }
}
