/**
 * The annotation JVM code declares Extended Gherkin tag types with: {@code @Meta}.
 */
module io.pickleflow.gherkin.annotation.api {
    requires transitive org.jspecify;
    requires transitive io.pickleflow.gherkin.model;

    exports io.pickleflow.gherkin.annotation.api;
}
