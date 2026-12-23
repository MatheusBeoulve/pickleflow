package com.example.loans.testkit;

import com.example.loans.Library;
import io.github.pickleflow.glue.annotation.api.Glue;

import java.time.LocalDate;

/** The library and the date of one scenario, shared by the testkit's steps. */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class LibrarySession {

    private final Library library = new Library();
    private LocalDate today = LocalDate.now();
    private String refusal = "";

    public Library library() {
        return library;
    }

    public LocalDate today() {
        return today;
    }

    void today(LocalDate date) {
        today = date;
    }

    String refusal() {
        return refusal;
    }

    void refused(String message) {
        refusal = message;
    }
}
