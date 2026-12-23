package com.example.bookstore;

import java.math.BigDecimal;

/**
 * A book the store sells.
 *
 * @param isbn  its ISBN-13
 * @param title its title
 * @param price its price, in the store's currency
 */
public record Book(String isbn, String title, BigDecimal price) {}
