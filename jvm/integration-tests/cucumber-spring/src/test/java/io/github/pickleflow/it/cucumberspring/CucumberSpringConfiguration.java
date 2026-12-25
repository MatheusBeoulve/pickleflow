package io.github.pickleflow.it.cucumberspring;

import io.cucumber.spring.CucumberContextConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

/** The one class configuring the run, package-private as Cucumber allows. */
@CucumberContextConfiguration
@SpringBootTest(classes = NotesApplication.class, properties = "notes.signature=-- sent from PickleFlow")
class CucumberSpringConfiguration {
}
