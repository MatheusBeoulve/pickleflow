package io.github.pickleflow.it.cucumberspring;

import io.cucumber.java.DataTableType;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.util.List;
import java.util.Map;

/** Writing and pinning notes, through the author steps of the same scenario and the scenario's draft. */
public class NoteSteps {

    @Autowired
    private NoteBoard board;

    @Autowired
    private AuthorSteps authorSteps;

    @Autowired
    private Draft draft;

    @Value("${notes.signature}")
    private String signature;

    private List<NoteBoard.Note> found = List.of();

    @DataTableType
    public NoteBoard.Note note(Map<String, String> row) {
        return new NoteBoard.Note(0, row.get("text"));
    }

    @Given("they pinned:")
    public void theyPinned(List<NoteBoard.Note> notes) {
        long author = authorSteps.current().id();
        for (NoteBoard.Note note : notes) {
            board.pin(new NoteBoard.Note(author, note.text()));
        }
    }

    @When("they draft {string}")
    public void theyDraft(String line) {
        draft.write(line);
    }

    @When("they pin the draft")
    public void theyPinTheDraft() {
        board.pin(new NoteBoard.Note(authorSteps.current().id(), String.join(" ", draft.lines()) + " " + signature));
    }

    @When("they search for {string}")
    public void theySearchFor(String text) {
        found = board.containing(authorSteps.current().id(), text);
    }

    @Then("they find:")
    public void theyFind(List<String> texts) {
        List<String> actual = found.stream().map(NoteBoard.Note::text).toList();
        if (!actual.equals(texts)) {
            throw new AssertionError("expected " + texts + " but found " + actual);
        }
        long author = authorSteps.current().id();
        if (!found.stream().allMatch(note -> note.author() == author)) {
            throw new AssertionError("a note found is not by " + authorSteps.current().name());
        }
    }

    @Then("the draft is the scenario's own")
    public void theDraftIsTheScenariosOwn() {
        if (!Draft.SEEN.add(draft.id())) {
            throw new AssertionError("draft " + draft.id() + " was another scenario's");
        }
        if (draft.lines().size() > 1) {
            throw new AssertionError("the draft holds another scenario's lines: " + draft.lines());
        }
    }
}
