package com.example.catalog;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.util.List;

public class SearchSteps {

    private final CatalogSearch search;
    private List<String> results = List.of();

    public SearchSteps(CatalogSearch search) {
        this.search = search;
    }

    @Given("the catalog lists these books:")
    public void catalogLists(DataTable titles) {
        search.load(titles.asList());
    }

    @When("I search for {string}")
    public void searchFor(String words) {
        results = search.search(words);
    }

    @Then("I find {int} books")
    public void found(int count) {
        if (results.size() != count) {
            throw new AssertionError("found " + results + ", not " + count + " books");
        }
    }

    @Then("the first one is {string}")
    public void firstIs(String title) {
        if (results.isEmpty() || !results.get(0).equals(title)) {
            throw new AssertionError("the results are " + results);
        }
    }
}
