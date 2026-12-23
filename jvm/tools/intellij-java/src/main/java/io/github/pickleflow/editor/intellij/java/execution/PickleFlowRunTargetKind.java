package io.github.pickleflow.editor.intellij.java.execution;

/**
 * Scope of a PickleFlow run configuration.
 */
public enum PickleFlowRunTargetKind {
    /** Run all discovered specifications on the module's test classpath. */
    ALL,
    /** Run all features under a classpath-relative directory. */
    DIRECTORY,
    /** Run all scenarios in a single feature file. */
    FEATURE_FILE,
    /** Run the feature, rule, outline, examples table, or scenario at a specific 1-based line. */
    LINE,
    /** Run all scenarios matching a PickleFlow Query Language expression. */
    QUERY
}
