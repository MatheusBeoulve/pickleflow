package com.example.bookstore.acceptance.support;

/**
 * The reader a scenario is signed in as.
 *
 * @param name       their name
 * @param membership their membership
 */
public record Reader(String name, Membership membership) {}
