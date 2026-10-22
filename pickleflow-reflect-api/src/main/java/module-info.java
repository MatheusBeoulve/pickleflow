/**
 * Reflection contract: {@code @AliasFor} alone, so API and annotation modules can declare attribute aliases
 * without depending on {@code pickleflow-reflect}.
 */
module io.pickleflow.reflect.api {
    requires transitive org.jspecify;

    exports io.pickleflow.reflect.api;
}
