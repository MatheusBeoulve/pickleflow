/**
 * Compile-time annotation processor generating thin zero-reflection {@code GlueProvider} and {@code TagConverter}
 * implementations from {@code io.pickleflow.processor.api} declarations.
 */
module io.pickleflow.processor {
    requires static io.avaje.prism;
    requires java.compiler;
    requires transitive io.pickleflow.processor.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.reflect.api;
    requires com.palantir.javapoet;
    requires transitive org.jspecify;

    exports io.pickleflow.processor;

    provides javax.annotation.processing.Processor
            with io.pickleflow.processor.PickleFlowProcessor;
}
