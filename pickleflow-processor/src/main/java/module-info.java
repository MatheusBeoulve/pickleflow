import io.pickleflow.processor.PickleFlowProcessor;
import io.pickleflow.processor.api.FeatureSource;

import javax.annotation.processing.Processor;

/**
 * The annotation processor generating an executable specification per feature file, bound to the glue it finds in
 * the compilation.
 */
module io.pickleflow.processor {
    requires java.compiler;
    requires io.pickleflow.processor.api;
    requires io.pickleflow.glue.annotation.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.gherkin.jvm;
    requires com.palantir.javapoet;
    requires static io.avaje.spi;

    uses FeatureSource;
    provides Processor with PickleFlowProcessor;
}
