package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.interchange.diagnostic.DiagnosticReport.Severity;

/**
 * What PickleFlow on the JVM finds wrong that Gherkin alone cannot: in the glue as every reader of it reads it (the
 * indexer, an editor), and in features as they bind to it. Its codes are owned by {@value #OWNER}, as in
 * {@code jvm/STEP_PATTERN_INVALID}; a problem Gherkin defines (a step no definition matches) keeps its
 * {@code gherkin/} code wherever it is found.
 *
 * @since 0.1.0
 */
public enum JvmProblem {

    // The glue

    /** A glue method declaring more than one kind of glue: converter, step, around, observer. */
    GLUE_METHOD_ROLES("A glue method is more than one kind of glue"),
    /** A method declaring more than one converter annotation. */
    CONVERTER_ROLES("A converter method converts more than one way"),
    /** A glue method the generated code cannot call, such as a private one. */
    GLUE_METHOD_NOT_CALLABLE("A glue method cannot be called"),
    /** A converter method whose parameters or return type its kind does not take. */
    CONVERTER_SIGNATURE_INVALID("A converter method's signature does not fit its kind"),
    /** Two converters of the same thing, such as two parameter types of one placeholder. */
    CONVERTER_DUPLICATE("Two converters convert the same thing"),
    /** A step definition with no pattern. */
    STEP_PATTERN_MISSING("A step definition has no pattern"),
    /** A step definition whose pattern cannot be read. */
    STEP_PATTERN_INVALID("A step definition's pattern cannot be read"),
    /** A step method taking another number of parameters than its pattern captures. */
    STEP_PARAMETER_COUNT("A step method's parameters do not match what its pattern captures"),
    /** A step method parameter no converter gives. */
    STEP_PARAMETER_UNCONVERTIBLE("A step method parameter has no converter"),
    /** A step definition that cannot be declared for another reason. */
    STEP_DEFINITION_INVALID("A step definition cannot be declared"),
    /** A hook or around naming a scope no node opens. */
    HOOK_SCOPE_UNKNOWN("A hook names an unknown scope"),
    /** A hook method whose parameters its kind does not take. */
    HOOK_PARAMETERS_INVALID("A hook method takes the wrong parameters"),
    /** An observer method whose event type is not on the class path. */
    OBSERVER_EVENT_UNAVAILABLE("An observer's event type is not on the class path"),
    /** An observer method taking something other than an event. */
    OBSERVER_PARAMETER_INVALID("An observer method takes the wrong parameter"),
    /** A filter ({@code @Where} or a tag expression) on glue that runs for the whole run. */
    FILTER_NOT_APPLICABLE("A filter is given to glue it cannot narrow"),
    /** A hook's tag expression that cannot be read. */
    TAG_EXPRESSION_INVALID("A tag expression cannot be read"),
    /** A {@code @Where} filter, or a tag value it names, that cannot be read. */
    WHERE_INVALID("A @Where filter cannot be read"),
    /** An annotation member overriding {@code @Where.value()} without a default. */
    WHERE_MEMBER_DEFAULT_MISSING("An annotation's @Where member has no default"),
    /** A {@code @ConfiguredBy} naming no class. */
    CONFIGURED_BY_CLASS_MISSING("@ConfiguredBy names no class"),
    /** A {@code @ConfiguredBy} class that cannot configure. */
    CONFIGURED_BY_CLASS_INVALID("@ConfiguredBy names a class that cannot configure"),
    /** More than one configurer giving a scenario its context, where a scenario has one. */
    CONTEXT_CONFIGURER_AMBIGUOUS("More than one configurer gives a scenario its context"),
    /** Glue carrying an annotation that {@code @ConfiguredBy(exclusive = ...)} keeps to the class it is made with. */
    EXCLUSIVE_ANNOTATION_MISPLACED("An annotation belongs on the class its configurer is made with"),
    /** Glue carrying an annotation {@code @ConfiguredBy(unsupported = ...)} names, which its framework never applies. */
    UNSUPPORTED_ANNOTATION_ON_GLUE("An annotation works only on objects the framework makes"),
    /** A {@code @PolicyBy} naming no class. */
    POLICY_BY_CLASS_MISSING("@PolicyBy names no class"),
    /** A {@code @PolicyBy} class that is no usable middleware. */
    POLICY_BY_CLASS_INVALID("@PolicyBy names a class that is no usable middleware"),
    /** A {@code @Meta} annotation that cannot be read. */
    META_UNREADABLE("A @Meta annotation cannot be read"),
    /** A tag type's shared resource or pool declaration that cannot be read. */
    TAG_POOL_INVALID("A tag type's pool cannot be read"),
    /** An error a {@link GlueDialect} reports without a code of its own. */
    GLUE_SOURCE_ERROR("A glue dialect reports an error"),
    /** A warning a {@link GlueDialect} reports without a code of its own. */
    GLUE_SOURCE_WARNING(Severity.WARNING, "A glue dialect reports a warning"),
    /** Glue another annotation processor generated after the glue was read: it binds no step. */
    GLUE_GENERATED_LATE(Severity.WARNING, "Glue generated after the glue was read binds nothing"),
    /** A {@code @Meta} tag another annotation processor generated after the glue was read: it is not bound. */
    TAG_GENERATED_LATE(Severity.WARNING, "A tag type generated after the glue was read is not bound"),
    /** A PickleFlow library on the class path whose glue index cannot be read: its glue would be missing. */
    LIBRARY_INDEX_UNREADABLE("A PickleFlow library's glue index cannot be read"),
    /** A class path entry, or its Jandex index, that cannot be read: what it declares is not seen. */
    CLASSPATH_ENTRY_UNREADABLE(Severity.WARNING, "A class path entry cannot be read"),

    // The features

    /** Feature locations that cannot be found or read. */
    FEATURES_NOT_FOUND("The feature files cannot be found"),
    /** A feature file the model parser cannot read. */
    FEATURE_UNREADABLE("A feature file cannot be read"),
    /** A dialect file on the class path that cannot be read. */
    DIALECT_UNREADABLE(Severity.WARNING, "A dialect file cannot be read"),
    /** A tag whose shared-resource lock or pool permit cannot be made from its values. */
    TAG_CONSTRAINT_INVALID("A tag's lock or pool cannot be made from its values"),
    /** A tag whose policy cannot be made from its values. */
    TAG_POLICY_FAILED("A tag's policy cannot be made from its values"),
    /** A tag whose configurer cannot be made from its values. */
    TAG_CONFIGURER_FAILED("A tag's configurer cannot be made from its values"),
    /** A configurer selected by a query that cannot be made. */
    CONFIGURER_FAILED("A configurer selected by a query cannot be made"),
    /** A DocString of a type no {@code @DocStringType} of its step definition converts. */
    DOCSTRING_TYPE_UNCONVERTED("A DocString's type has no converter for its step"),

    // PickleFlow itself

    /** A generated file that cannot be written. */
    OUTPUT_UNWRITABLE("A generated file cannot be written"),
    /** Features read when compiling that are too large for the class generated to hold them. */
    SPECIFICATION_TOO_LARGE("The features read when compiling are too large to generate"),
    /** A defect of PickleFlow's own. */
    INTERNAL_FAILURE("PickleFlow failed");

    /** The owner of these codes. */
    public static final String OWNER = "jvm";

    private final Severity severity;
    private final String summary;

    JvmProblem(String summary) {
        this(Severity.ERROR, summary);
    }

    JvmProblem(Severity severity, String summary) {
        this.severity = severity;
        this.summary = summary;
    }

    /**
     * @return how bad it is: a {@link Severity#WARNING warning} when the specification still runs
     */
    public Severity severity() {
        return severity;
    }

    /**
     * @return what it is, in a line, for a catalog of the codes
     */
    public String summary() {
        return summary;
    }

    /**
     * @return its code, as {@code jvm/NAME}
     */
    public String code() {
        return OWNER + "/" + name();
    }
}
