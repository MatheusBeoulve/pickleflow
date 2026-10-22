/**
 * English Gherkin step annotations ({@code @Given}, {@code @When}, {@code @Then}, {@code @And}, {@code @But}).
 */
module io.pickleflow.lang.en {
    requires transitive io.pickleflow.processor.api;
    requires transitive org.jspecify;

    exports io.pickleflow.lang.en;
}
