package io.github.pickleflow.it.cucumberspring;

import io.cucumber.java.en.Given;
import org.springframework.beans.factory.annotation.Autowired;

/** Who is writing: other glue of the scenario reads it. */
public class AuthorSteps {

    @Autowired
    private Authors authors;

    private Authors.Author current;

    @Given("{string} is an author")
    public void isAnAuthor(String name) {
        current = authors.register(name);
    }

    Authors.Author current() {
        if (current == null) {
            throw new IllegalStateException("no author yet in this scenario");
        }
        return current;
    }
}
