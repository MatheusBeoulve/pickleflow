import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.indexer.api.FeatureSource;

/**
 * Polyglot JVM bytecode indexer using Jandex and ASM: discovers glue across Java, Kotlin, Groovy, and Scala bytecode,
 * validates feature files in parallel, emits direct bridge and specification bytecode, and exports interchange metadata
 * without {@code javac} annotation processing.
 */
@SuppressWarnings("module") // jandex and asm are automatic modules on the class path
module io.github.pickleflow.indexer {
    requires transitive io.github.pickleflow.gherkin.model;
    requires transitive io.github.pickleflow.platform.api;
    requires transitive io.github.pickleflow.interchange;
    requires io.github.pickleflow.gherkin.interchange;
    requires transitive io.github.pickleflow.indexer.api;
    requires transitive io.github.pickleflow.glue.model.api;
    requires io.github.pickleflow.glue.rules;
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.gherkin.tags;
    requires io.github.pickleflow.gherkin.dialect.classpath;
    requires io.github.pickleflow.platform.tree;
    requires io.github.pickleflow.injection.api;
    requires transitive org.jboss.jandex;
    requires org.objectweb.asm;

    exports io.github.pickleflow.indexer;

    uses GlueDialect;
    uses FeatureSource;
}
