package com.example.bookstore.acceptance.support;

import java.math.BigDecimal;

/** What a reader pays for, and the discount it gives on every book. */
public enum Membership {
    GUEST("0"),
    READER("5"),
    PREMIUM("10");

    private final BigDecimal discountPercent;

    Membership(String discountPercent) {
        this.discountPercent = new BigDecimal(discountPercent);
    }

    public BigDecimal discountPercent() {
        return discountPercent;
    }
}
