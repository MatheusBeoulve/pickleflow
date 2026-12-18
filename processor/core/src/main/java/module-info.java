import io.pickleflow.processor.PickleFlowProcessor;
import io.pickleflow.processor.api.FeatureSource;
import io.pickleflow.processor.api.GlueSource;

import javax.annotation.processing.Processor;

/**
 * The annotation processor generating the executable specification of a compilation: where its features are and the
 * glue they bind to, which the runtime reads when a run starts. It checks the features as the runtime will bind them.
 */
module io.pickleflow.processor {
    requires java.compiler;
    requires static jdk.compiler;
    requires io.pickleflow.processor.api;
    requires io.pickleflow.glue.annotation.api;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.gherkin.jvm;
    requires io.pickleflow.runtime;
    requires com.palantir.javapoet;
    requires static io.avaje.spi;

    uses FeatureSource;
    uses GlueSource;
    provides Processor with PickleFlowProcessor;
}
