/**
 * The annotation JVM code declares Extended Gherkin tag types with: {@code @Meta}.
 */
module io.github.pickleflow.gherkin.annotation.api {
    requires transitive org.jspecify;
    requires transitive io.github.pickleflow.gherkin.model;

    exports io.github.pickleflow.gherkin.annotation.api;
}
