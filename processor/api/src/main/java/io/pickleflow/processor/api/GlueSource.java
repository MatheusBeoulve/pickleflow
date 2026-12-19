package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.interchange.catalog.CodeCatalog;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * An extension point of the processor: reads glue declarations (step definitions, lifecycle hooks, and argument
 * converters) from annotations other than PickleFlow's own, such as Cucumber's {@code @Given}, {@code @Before}, or
 * {@code @ParameterType}.
 *
 * <p>A source is found with {@link java.util.ServiceLoader}, so it is listed in
 * {@code META-INF/services/io.pickleflow.processor.api.GlueSource} of a jar on the annotation processor path. The
 * processor queries every registered source alongside its built-in annotation reader, then indexes, checks, bridges, and
 * generates the {@link io.pickleflow.platform.api.ExecutableSpecification} in one pass.</p>
 *
 * @since 0.1.0
 */
public interface GlueSource {

    /**
     * Reads any glue declarations declared on {@code method} in {@code owner}.
     *
     * @param context compiler utilities and diagnostic reporting
     * @param owner   the enclosing glue class
     * @param method  the candidate glue method
     * @return the declarations read from {@code method}, or {@link Contribution#EMPTY} if none
     */
    default Contribution read(Context context, TypeElement owner, ExecutableElement method) {
        return Contribution.EMPTY;
    }

    /**
     * Returns whether {@code method} declares any glue recognized by this source, used to warn about glue generated
     * in annotation processing rounds after the first.
     *
     * @param context compiler utilities and diagnostic reporting
     * @param method  the candidate glue method
     * @return {@code true} if {@code method} carries glue annotations for this source
     */
    default boolean declaresGlue(Context context, ExecutableElement method) {
        return false;
    }

    /**
     * Returns whether a step's trailing DataTable {@code parameter} should be transposed before conversion.
     *
     * @param context   compiler utilities and diagnostic reporting
     * @param parameter the trailing step method parameter
     * @return {@code true} if the parameter requests transposition
     */
    default boolean isTransposed(Context context, VariableElement parameter) {
        return false;
    }

    /**
     * Returns a runtime adapter converting PickleFlow's {@link io.pickleflow.gherkin.model.DataTable} into
     * {@code parameterType} when a step method takes a foreign table type directly without a {@code @DataTableType}
     * converter, or {@code null} if this source does not adapt {@code parameterType}.
     *
     * @param context       compiler utilities and diagnostic reporting
     * @param parameterType the trailing parameter's type
     * @return the adapter method reference, or {@code null}
     */
    default @Nullable TypeAdapter dataTableAdapter(Context context, TypeMirror parameterType) {
        return null;
    }

    /**
     * Returns a runtime adapter converting PickleFlow's {@link io.pickleflow.gherkin.model.DocString} into
     * {@code parameterType} when a step method takes a foreign DocString type directly without a {@code @DocStringType}
     * converter, or {@code null} if this source does not adapt {@code parameterType}.
     *
     * @param context       compiler utilities and diagnostic reporting
     * @param parameterType the trailing parameter's type
     * @return the adapter method reference, or {@code null}
     */
    default @Nullable TypeAdapter docStringAdapter(Context context, TypeMirror parameterType) {
        return null;
    }

    /**
     * Returns the codes of the problems this source reports through {@link Context#report}, under an owner of its
     * own, such as {@code cucumber}: the processor ships the catalog with its problems report, so that a tool in any
     * language explains them. The owners {@code jvm} and {@code gherkin} are PickleFlow's.
     *
     * @return the catalog, or {@code null} when this source reports no coded problem
     */
    default @Nullable CodeCatalog problemCodes() {
        return null;
    }

    /**
     * Compiler utilities and diagnostic reporting provided to a {@link GlueSource}.
     *
     * @since 0.1.0
     */
    interface Context {

        /**
         * @return compiler element utilities
         */
        Elements elements();

        /**
         * @return compiler type utilities
         */
        Types types();

        /**
         * Reports a problem tied to {@code element} under one of the source's own codes, as bad as the code says.
         *
         * @param element   the offending element
         * @param code      the code's name in the source's {@link GlueSource#problemCodes() catalog}, such as
         *                  {@code HOOK_SIGNATURE_INVALID}
         * @param message   what is wrong, in English
         * @param arguments the values of the code's text arguments, by name
         * @param lists     the values of the code's list arguments, by name
         * @throws IllegalArgumentException if the source's catalog has no such code, or the code no such argument
         */
        void report(Element element, String code, String message, Map<String, String> arguments,
                    Map<String, List<String>> lists);

        /**
         * Reports a problem tied to {@code element} under one of the source's own codes, which takes no argument.
         *
         * @param element the offending element
         * @param code    the code's name in the source's {@link GlueSource#problemCodes() catalog}
         * @param message what is wrong, in English
         * @throws IllegalArgumentException if the source's catalog has no such code
         */
        void report(Element element, String code, String message);

        /**
         * Reports a compilation error tied to {@code element} under the generic {@code jvm/GLUE_SOURCE_ERROR}, for
         * a problem none of the source's codes describes.
         *
         * @param element the offending element
         * @param message the diagnostic message
         */
        void reportError(Element element, String message);

        /**
         * Reports a compilation warning tied to {@code element} under the generic {@code jvm/GLUE_SOURCE_WARNING},
         * for a problem none of the source's codes describes.
         *
         * @param element the element to warn on
         * @param message the diagnostic message
         */
        void reportWarning(Element element, String message);
    }

    /**
     * Names a {@code public static} helper method converting a PickleFlow runtime or model value into a target type.
     *
     * @param adapterClass  binary/canonical name of the class holding the static adapter method
     * @param adapterMethod name of the {@code public static} method
     * @since 0.1.0
     */
    record TypeAdapter(String adapterClass, String adapterMethod) {

        /**
         * Validates non-blank class and method names.
         *
         * @throws NullPointerException     if either component is {@code null}
         * @throws IllegalArgumentException if either component is blank
         */
        public TypeAdapter {
            Objects.requireNonNull(adapterClass, "adapterClass");
            Objects.requireNonNull(adapterMethod, "adapterMethod");
            if (adapterClass.isBlank()) {
                throw new IllegalArgumentException("adapterClass must not be blank");
            }
            if (adapterMethod.isBlank()) {
                throw new IllegalArgumentException("adapterMethod must not be blank");
            }
        }
    }

    /**
     * A step definition binding read from a method.
     *
     * @param kind             the Gherkin keyword kind this step matches
     * @param pattern          the step pattern (expression or regular expression)
     * @param patternKind      how {@code pattern} is interpreted
     * @param description      optional documentation text for editors
     * @param deprecatedReason optional deprecation notice, empty when not deprecated
     * @since 0.1.0
     */
    record StepDeclaration(StepType.Kind kind, String pattern, StepType.PatternKind patternKind,
                           String description, String deprecatedReason) {

        /**
         * Validates non-null components.
         *
         * @throws NullPointerException if any component is {@code null}
         */
        public StepDeclaration {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(patternKind, "patternKind");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(deprecatedReason, "deprecatedReason");
        }
    }

    /**
     * When a hook method runs relative to {@link io.pickleflow.platform.api.Execution#proceed()}.
     *
     * @since 0.1.0
     */
    enum HookPhase {
        /** The method receives {@code Execution} and controls {@code proceed()} itself. */
        AROUND,
        /** The method runs before {@code Execution.proceed()}. */
        BEFORE,
        /** The method runs in a {@code finally} block after {@code Execution.proceed()}. */
        AFTER
    }

    /**
     * What parameter, if any, a hook method takes.
     *
     * @since 0.1.0
     */
    sealed interface HookParameter permits HookParameter.None, HookParameter.ExecutionParameter,
            HookParameter.Adapted {

        /** The hook method takes no parameters. */
        record None() implements HookParameter {}

        /** The hook method takes {@link io.pickleflow.platform.api.Execution} directly. */
        record ExecutionParameter() implements HookParameter {}

        /**
         * The hook method takes a single parameter constructed by {@code adapterClass.adapterMethod(...)}.
         *
         * @param adapterClass    class containing the {@code public static} factory method
         * @param adapterMethod   name of the factory method taking {@code Execution} (or {@code Execution, Throwable}
         *                        when {@code receivesFailure} is {@code true})
         * @param receivesFailure whether the factory method takes a trailing {@code Throwable} (the failure thrown by
         *                        {@code proceed()}, or {@code null} on success)
         */
        record Adapted(String adapterClass, String adapterMethod, boolean receivesFailure) implements HookParameter {

            /**
             * Validates non-blank class and method names.
             *
             * @throws NullPointerException     if either string is {@code null}
             * @throws IllegalArgumentException if either string is blank
             */
            public Adapted {
                Objects.requireNonNull(adapterClass, "adapterClass");
                Objects.requireNonNull(adapterMethod, "adapterMethod");
                if (adapterClass.isBlank()) {
                    throw new IllegalArgumentException("adapterClass must not be blank");
                }
                if (adapterMethod.isBlank()) {
                    throw new IllegalArgumentException("adapterMethod must not be blank");
                }
            }
        }
    }

    /**
     * A lifecycle hook binding read from a method.
     *
     * @param scope         the execution scope ({@code "run"}, {@code "feature"}, {@code "rule"}, or
     *                      {@code "scenario"})
     * @param phase         whether it wraps around, runs before, or runs after the scope
     * @param order         hook ordering (lower runs outermost / first for before, innermost / last for after)
     * @param tagExpression optional query/tag expression narrowing where the hook runs; empty when unconditional
     * @param parameter     the parameter passed to the hook method
     * @since 0.1.0
     */
    record HookDeclaration(String scope, HookPhase phase, int order, String tagExpression, HookParameter parameter) {

        /**
         * Validates non-null components.
         *
         * @throws NullPointerException if {@code scope}, {@code phase}, {@code tagExpression}, or {@code parameter}
         *                              is {@code null}
         */
        public HookDeclaration {
            Objects.requireNonNull(scope, "scope");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(tagExpression, "tagExpression");
            Objects.requireNonNull(parameter, "parameter");
        }
    }

    /**
     * How a {@code @DataTableType} converter method receives a Gherkin DataTable.
     *
     * @since 0.1.0
     */
    sealed interface DataTableInput permits DataTableInput.PickleFlowTable, DataTableInput.AdaptedTable,
            DataTableInput.EntryMap, DataTableInput.RowList, DataTableInput.CellList {

        /** The converter method takes PickleFlow's {@link io.pickleflow.gherkin.model.DataTable} directly. */
        record PickleFlowTable() implements DataTableInput {}

        /**
         * The converter method takes a foreign table type adapted from PickleFlow's {@code DataTable}.
         *
         * @param adapter the adapter converting {@code io.pickleflow.gherkin.model.DataTable} to the parameter type
         */
        record AdaptedTable(TypeAdapter adapter) implements DataTableInput {

            /**
             * Validates non-null {@code adapter}.
             *
             * @throws NullPointerException if {@code adapter} is {@code null}
             */
            public AdaptedTable {
                Objects.requireNonNull(adapter, "adapter");
            }
        }

        /**
         * The converter method transforms a single header-keyed row {@code Map<String, String>} into an element
         * type {@code T}, producing a {@code List<T>} for the whole table via {@code DataTable.asMaps()}.
         */
        record EntryMap() implements DataTableInput {}

        /**
         * The converter method transforms a single raw row {@code List<String>} into an element type {@code T},
         * producing a {@code List<T>} for the whole table via {@code DataTable.asLists()}.
         */
        record RowList() implements DataTableInput {}

        /**
         * The converter method transforms one cell {@code String} into an element type {@code T}, producing a
         * {@code List<T>} for the whole table by reading every cell in row order.
         */
        record CellList() implements DataTableInput {}
    }

    /**
     * Which conversions a default converter applies to. PickleFlow's {@code @DefaultConverter} is
     * {@link #ANY}; Cucumber's three default transformer annotations map to the other roles.
     *
     * @since 0.1.0
     */
    enum DefaultKind {
        /** Captures, tables and DocStrings alike: PickleFlow's {@code @DefaultConverter}. */
        ANY,
        /** Step captures only: Cucumber's {@code @DefaultParameterTransformer}. */
        PARAMETER,
        /** DataTable entries (a header-keyed row), producing each element: Cucumber's data table entry transformer. */
        TABLE_ENTRY,
        /** Individual DataTable cells: Cucumber's data table cell transformer. */
        TABLE_CELL
    }

    /**
     * A converter declaration read from a method.
     *
     * @since 0.1.0
     */
    sealed interface ConverterDeclaration permits ConverterDeclaration.ParameterType,
            ConverterDeclaration.DataTableType, ConverterDeclaration.DocStringType,
            ConverterDeclaration.DefaultConverter {

        /**
         * A parameter type converter taking a captured {@code String} and returning {@code targetType}.
         *
         * @param schema     the parameter type schema
         * @param targetType the type returned by the converter method
         */
        record ParameterType(ParameterTypeSchema schema, TypeMirror targetType) implements ConverterDeclaration {

            /**
             * Validates non-null components.
             *
             * @throws NullPointerException if either component is {@code null}
             */
            public ParameterType {
                Objects.requireNonNull(schema, "schema");
                Objects.requireNonNull(targetType, "targetType");
            }
        }

        /**
         * A data table converter producing {@code targetType}.
         *
         * @param targetType the type produced by the generated bridge converter (e.g., {@code T} or {@code List<T>})
         * @param input      how the underlying glue method receives table data
         */
        record DataTableType(TypeMirror targetType, DataTableInput input) implements ConverterDeclaration {

            /**
             * Validates non-null components.
             *
             * @throws NullPointerException if either component is {@code null}
             */
            public DataTableType {
                Objects.requireNonNull(targetType, "targetType");
                Objects.requireNonNull(input, "input");
            }
        }

        /**
         * A DocString converter taking a {@code String} body and returning {@code targetType}.
         *
         * @param targetType   the type returned by the converter method
         * @param contentTypes normalized lowercase content types, or empty for untyped DocStrings
         */
        record DocStringType(TypeMirror targetType, List<String> contentTypes) implements ConverterDeclaration {

            /**
             * Validates and copies components.
             *
             * @throws NullPointerException if either component is {@code null}
             */
            public DocStringType {
                Objects.requireNonNull(targetType, "targetType");
                contentTypes = List.copyOf(contentTypes);
            }
        }

        /**
         * A default fallback converter taking an {@code Object} and a target {@link java.lang.reflect.Type}.
         *
         * @param adapter optional {@code public static} helper converting PickleFlow model values (such as
         *                {@link io.pickleflow.gherkin.model.DataTable} or {@link io.pickleflow.gherkin.model.DocString})
         *                before invoking the underlying glue method, or {@code null} to invoke the glue method directly
         * @param kind    which conversions this default applies to
         */
        record DefaultConverter(@Nullable TypeAdapter adapter, DefaultKind kind) implements ConverterDeclaration {

            /**
             * Validates the kind.
             *
             * @throws NullPointerException if {@code kind} is {@code null}
             */
            public DefaultConverter {
                Objects.requireNonNull(kind, "kind");
            }

            /**
             * Creates an {@link DefaultKind#ANY} default converter.
             *
             * @param adapter optional adapter, or {@code null}
             */
            public DefaultConverter(@Nullable TypeAdapter adapter) {
                this(adapter, DefaultKind.ANY);
            }
        }
    }

    /**
     * All glue declarations read from a single method.
     *
     * @param steps      step definitions declared on the method
     * @param hooks      lifecycle hooks declared on the method
     * @param converters converter declarations on the method
     * @since 0.1.0
     */
    record Contribution(List<StepDeclaration> steps, List<HookDeclaration> hooks,
                        List<ConverterDeclaration> converters) {

        /** Empty contribution when a method carries no glue for a source. */
        public static final Contribution EMPTY = new Contribution(List.of(), List.of(), List.of());

        /**
         * Validates and copies all lists.
         *
         * @throws NullPointerException if any list is {@code null}
         */
        public Contribution {
            steps = List.copyOf(steps);
            hooks = List.copyOf(hooks);
            converters = List.copyOf(converters);
        }

        /**
         * @return {@code true} if no steps, hooks, or converters are present
         */
        public boolean isEmpty() {
            return steps.isEmpty() && hooks.isEmpty() && converters.isEmpty();
        }
    }
}
