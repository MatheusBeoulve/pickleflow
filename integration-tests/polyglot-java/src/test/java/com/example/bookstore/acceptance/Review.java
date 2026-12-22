package com.example.bookstore.acceptance;

/** A reader's review of a book. */
record Review(String title, String reader, int stars, String text) {}
