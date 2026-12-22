package com.example.bookstore.acceptance;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the reviews service sends: a JSON array of reviews. */
record ReviewFeed(List<Review> reviews) {

    private static final Pattern REVIEW = Pattern.compile("\\{([^}]*)}");
    private static final Pattern TITLE = Pattern.compile("\"title\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern READER = Pattern.compile("\"reader\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern STARS = Pattern.compile("\"stars\"\\s*:\\s*(\\d+)");

    static ReviewFeed parse(String json) {
        List<Review> reviews = new ArrayList<>();
        Matcher review = REVIEW.matcher(json);
        while (review.find()) {
            String fields = review.group(1);
            reviews.add(new Review(field(TITLE, fields), field(READER, fields),
                    Integer.parseInt(field(STARS, fields)), ""));
        }
        return new ReviewFeed(reviews);
    }

    private static String field(Pattern pattern, String fields) {
        Matcher matcher = pattern.matcher(fields);
        if (!matcher.find()) {
            throw new IllegalArgumentException("a review needs " + pattern + ": " + fields);
        }
        return matcher.group(1);
    }
}
