/**
 * Compile-time bridge annotations and functional interfaces connecting Extended Gherkin user code
 * ({@code pickleflow-gherkin-model}) to generic group orchestration ({@code pickleflow-platform-api}).
 */
module io.pickleflow.processor.api {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.gherkin.api;
    requires transitive io.pickleflow.platform.api;
    requires transitive org.jspecify;

    exports io.pickleflow.processor.api;

    uses io.pickleflow.processor.api.SpecificationProvider;
}
