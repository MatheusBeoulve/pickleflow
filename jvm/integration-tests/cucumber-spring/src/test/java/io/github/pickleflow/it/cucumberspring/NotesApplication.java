package io.github.pickleflow.it.cucumberspring;

import io.cucumber.spring.ScenarioScope;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A small notes application: authors, a board of notes, and a draft each scenario writes on. */
@Configuration(proxyBeanMethods = false)
public class NotesApplication {

    @Bean
    Authors authors() {
        return new Authors();
    }

    @Bean
    NoteBoard noteBoard() {
        return new NoteBoard();
    }

    @Bean
    @ScenarioScope
    Draft draft() {
        return new Draft();
    }
}
