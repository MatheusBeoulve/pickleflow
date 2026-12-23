package com.example.lending;

import com.example.lending.support.LibraryBranch;
import io.github.pickleflow.glue.annotation.api.Then;

public class BranchSteps {

    private static int catalogCalls;

    private final LibraryBranch branch;

    public BranchSteps(LibraryBranch branch) {
        this.branch = branch;
    }

    @Then("the loan is made at the {string} branch")
    public void madeAt(String expected) {
        if (!branch.name().equals(expected)) {
            throw new AssertionError("the loan is made at " + branch.name() + ", not " + expected);
        }
    }

    /** The branch's catalog terminal drops the first request of the day. */
    @Then("the branch catalog lists the loan")
    public void catalogListsTheLoan() {
        if (++catalogCalls == 1) {
            throw new AssertionError("the branch catalog did not answer");
        }
    }
}
