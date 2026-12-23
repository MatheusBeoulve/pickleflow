import io.pickleflow.glue.model.api.GlueDialect;
import io.pickleflow.indexer.api.FeatureSource;

/**
 * Polyglot JVM bytecode indexer using Jandex and ASM: discovers glue across Java, Kotlin, Groovy, and Scala bytecode,
 * validates feature files in parallel, emits direct bridge and specification bytecode, and exports interchange metadata
 * without {@code javac} annotation processing.
 */
@SuppressWarnings("module") // jandex and asm are automatic modules on the class path
module io.pickleflow.indexer {
    requires transitive io.pickleflow.gherkin.model;
    requires transitive io.pickleflow.platform.api;
    requires transitive io.pickleflow.interchange;
    requires io.pickleflow.gherkin.interchange;
    requires transitive io.pickleflow.indexer.api;
    requires transitive io.pickleflow.glue.model.api;
    requires io.pickleflow.glue.rules;
    requires io.pickleflow.gherkin;
    requires io.pickleflow.gherkin.jvm;
    requires io.pickleflow.gherkin.classpath;
    requires io.pickleflow.platform.tree;
    requires io.pickleflow.injection.api;
    requires transitive org.jboss.jandex;
    requires org.objectweb.asm;

    exports io.pickleflow.indexer;

    uses GlueDialect;
    uses FeatureSource;
}
