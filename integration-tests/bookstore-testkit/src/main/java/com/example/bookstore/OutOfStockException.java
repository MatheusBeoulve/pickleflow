package com.example.bookstore;

/** Thrown when a reader asks for more copies of a book than the store has. */
public class OutOfStockException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public OutOfStockException(String title, int wanted, int left) {
        super("only " + left + " of " + wanted + " copies of \"" + title + "\" are in stock");
    }
}
