/**
 * Gherkin's diagnostics in the language-neutral interchange format, as every PickleFlow producer and tool reports
 * them: the bridge between the Gherkin toolkit and the interchange formats, which neither knows of the other.
 */
module io.github.pickleflow.gherkin.interchange {
    requires transitive org.jspecify;
    requires transitive io.github.pickleflow.gherkin.syntax;
    requires transitive io.github.pickleflow.interchange;

    exports io.github.pickleflow.gherkin.interchange;
}
