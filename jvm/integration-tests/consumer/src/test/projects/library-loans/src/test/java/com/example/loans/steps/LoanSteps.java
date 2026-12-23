package com.example.loans.steps;

import com.example.loans.Library;
import com.example.loans.Loan;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.time.LocalDate;

public class LoanSteps {

    private final Library library = new Library();
    private LocalDate today = LocalDate.now();
    private String refusal = "";

    @Given("the library owns {string}")
    public void owns(String title) {
        library.acquire(title);
    }

    @Given("the library owns these books:")
    public void ownsAll(DataTable titles) {
        titles.asList().forEach(library::acquire);
    }

    @Given("today is {string}")
    public void today(String date) {
        today = LocalDate.parse(date);
    }

    @When("{string} borrows {string}")
    public void borrows(String member, String title) {
        try {
            library.lend(title, member, today);
        } catch (IllegalStateException e) {
            refusal = e.getMessage();
        }
    }

    @When("{string} is returned")
    public void returned(String title) {
        library.giveBack(title);
    }

    @Then("{string} is due back on {string}")
    public void dueBack(String title, String date) {
        Loan loan = library.loanOf(title).orElseThrow(() -> new AssertionError(title + " is not on loan"));
        if (!loan.due().equals(LocalDate.parse(date))) {
            throw new AssertionError(title + " is due back on " + loan.due() + ", not " + date);
        }
    }

    @Then("{string} is back on the shelf")
    public void backOnTheShelf(String title) {
        if (!library.isOnTheShelf(title)) {
            throw new AssertionError(title + " is not on the shelf");
        }
    }

    @Then("the librarian says {string}")
    public void librarianSays(String message) {
        if (!refusal.equals(message)) {
            throw new AssertionError("the librarian said \"" + refusal + "\", not \"" + message + "\"");
        }
    }
}
