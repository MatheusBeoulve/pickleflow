/**
 * Cached annotation reflection: meta-annotation lookups, {@code @AliasFor} attribute merging, hierarchy traversal and
 * generic types.
 */
module io.pickleflow.reflect {
    requires transitive io.pickleflow.reflect.api;

    exports io.pickleflow.reflect;
}
