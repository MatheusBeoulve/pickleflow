import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.jvm.JvmGlueProvider;

/**
 * JVM glue provider for the PickleFlow language server: reads {@code @Meta} tag types and
 * {@code pickleflow-glue-annotation-api} step, parameter, and DocString definitions from compiled class files and maps
 * them back to Java source locations.
 */
module io.pickleflow.editor.lsp.jvm {
    requires transitive io.pickleflow.editor.lsp.api;
    requires io.pickleflow.gherkin.jvm;
    requires io.pickleflow.glue.annotation.api;
    requires io.github.classgraph;

    exports io.pickleflow.editor.lsp.jvm;

    provides GlueProvider with JvmGlueProvider;
}
