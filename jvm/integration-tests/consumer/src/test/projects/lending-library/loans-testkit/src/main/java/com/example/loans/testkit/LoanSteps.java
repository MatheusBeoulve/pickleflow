package com.example.loans.testkit;

import com.example.loans.Loan;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

import java.time.LocalDate;

@Glue(visibility = Glue.Visibility.LIBRARY)
public class LoanSteps {

    private final LibrarySession session;

    public LoanSteps(LibrarySession session) {
        this.session = session;
    }

    @Given("the library owns these books:")
    public void ownsAll(DataTable titles) {
        titles.asList().forEach(session.library()::acquire);
    }

    @Given("today is {string}")
    public void today(String date) {
        session.today(LocalDate.parse(date));
    }

    @When("{string} borrows {string}")
    public void borrows(String member, String title) {
        try {
            session.library().lend(title, member, session.today());
        } catch (IllegalStateException e) {
            session.refused(String.valueOf(e.getMessage()));
        }
    }

    @Then("{string} is due back on {string}")
    public void dueBack(String title, String date) {
        Loan loan = session.library().loanOf(title)
                .orElseThrow(() -> new AssertionError(title + " is not on loan"));
        if (!loan.due().equals(LocalDate.parse(date))) {
            throw new AssertionError(title + " is due back on " + loan.due() + ", not " + date);
        }
    }

    @Then("the librarian says {string}")
    public void librarianSays(String message) {
        if (!session.refusal().equals(message)) {
            throw new AssertionError("the librarian said \"" + session.refusal() + "\", not \"" + message + "\"");
        }
    }
}
