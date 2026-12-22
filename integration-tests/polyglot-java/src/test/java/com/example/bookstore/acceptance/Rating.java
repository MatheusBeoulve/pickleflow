package com.example.bookstore.acceptance;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** An average of stars, as the store shows it: {@code 4.5 stars}. */
record Rating(BigDecimal stars) {

    static Rating parse(String text) {
        if (!text.endsWith(" stars")) {
            throw new IllegalArgumentException("a rating reads like \"4.5 stars\", not \"" + text + "\"");
        }
        return new Rating(new BigDecimal(text.substring(0, text.length() - " stars".length())));
    }

    static Rating average(int totalStars, int reviews) {
        return new Rating(BigDecimal.valueOf(totalStars).divide(BigDecimal.valueOf(reviews), 1, RoundingMode.HALF_UP));
    }

    @Override
    public String toString() {
        return stars.toPlainString() + " stars";
    }
}
