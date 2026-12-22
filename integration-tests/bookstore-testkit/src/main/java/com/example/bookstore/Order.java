package com.example.bookstore;

import java.util.Map;

/**
 * A confirmed order.
 *
 * @param number the order number
 * @param copies how many copies of each title
 * @param total  what the reader paid
 */
public record Order(int number, Map<String, Integer> copies, Money total) {}
