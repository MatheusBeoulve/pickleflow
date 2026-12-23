package com.example.bookstore.acceptance;

import com.example.bookstore.acceptance.support.ModeratorAction;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Transpose;
import io.github.pickleflow.glue.annotation.api.When;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class ReviewSteps {

    private final List<Review> published = new ArrayList<>();
    private List<Review> shown = List.of();

    @Given("{string} has this review:")
    public void hasReview(String title, @Transpose DataTable review) {
        Map<String, String> fields = review.asMaps().get(0);
        published.add(new Review(title, fields.get("reader"), Integer.parseInt(fields.get("stars")),
                fields.getOrDefault("text", "")));
    }

    @When("the reviews service sends:")
    public void reviewsArrive(ReviewFeed feed) {
        assertThat(ReviewsService.isRunning()).as("the reviews service is running").isTrue();
        published.addAll(feed.reviews());
    }

    @ModeratorAction("a moderator hides the review by {string}")
    public void hideReview(String reader) {
        assertThat(published.removeIf(review -> review.reader().equals(reader)))
                .as("%s has a review to hide", reader)
                .isTrue();
    }

    /** Readers browse reviews before and after doing things, so this reads under any keyword. */
    @Step("I read the reviews of {string}")
    public void readReviews(String title) {
        shown = published.stream().filter(review -> review.title().equals(title)).toList();
    }

    @Then("I see {int} reviews of {string}")
    public void seeReviews(int count, String title) {
        assertThat(shown).hasSize(count).allMatch(review -> review.title().equals(title));
    }

    @Then("the average rating of {string} is {string}")
    public void averageRating(String title, Rating expected) {
        int stars = shown.stream().mapToInt(Review::stars).sum();
        assertThat(Rating.average(stars, shown.size())).as("rating of %s", title).isEqualTo(expected);
    }
}
