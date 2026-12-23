/**
 * Annotation composition contract: {@code @AliasFor} alone, so annotation modules can declare attribute aliases
 * without depending on whatever reads them.
 */
module io.github.pickleflow.annotation.api {
    requires transitive org.jspecify;

    exports io.github.pickleflow.annotation.api;
}
