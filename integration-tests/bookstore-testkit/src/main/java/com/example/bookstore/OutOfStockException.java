package com.example.bookstore;

import java.io.Serial;

/** Thrown when a reader asks for more copies of a book than the store has. */
public class OutOfStockException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public OutOfStockException(String title, int wanted, int left) {
        super("only " + left + " of " + wanted + " copies of \"" + title + "\" are in stock");
    }
}
