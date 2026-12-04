/**
 * Annotation composition contract: {@code @AliasFor} alone, read both by run-time reflection
 * ({@code pickleflow-gherkin-jvm}) and by compile-time code generation ({@code pickleflow-processor}), so API and
 * annotation modules can declare attribute aliases without depending on either.
 */
module io.pickleflow.annotation.api {
    requires transitive org.jspecify;

    exports io.pickleflow.annotation.api;
}
