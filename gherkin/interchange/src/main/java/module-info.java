/**
 * Gherkin's diagnostics in the language-neutral interchange format, as every PickleFlow producer and tool reports
 * them: the bridge between the Gherkin toolkit and the interchange formats, which neither knows of the other.
 */
module io.pickleflow.gherkin.interchange {
    requires transitive org.jspecify;
    requires transitive io.pickleflow.gherkin.syntax;
    requires transitive io.pickleflow.interchange;

    exports io.pickleflow.gherkin.interchange;
}
