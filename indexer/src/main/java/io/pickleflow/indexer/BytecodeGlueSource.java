package io.pickleflow.indexer;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.interchange.catalog.CodeCatalog;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.MethodParameterInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Polyglot JVM extension point for {@link PickleFlowIndexer}: reads glue declarations (steps, hooks, and converters)
 * from Jandex bytecode metadata rather than {@code javac} elements, so adapters work identically across Java, Kotlin,
 * Groovy, and Scala.
 *
 * <p>Implementations are discovered via {@link java.util.ServiceLoader}.</p>
 *
 * @since 0.1.0
 */
public interface BytecodeGlueSource {

    /** Phase in which a contributed hook runs relative to {@code Execution.proceed()}. */
    enum HookPhase {
        /** Wraps execution directly. */
        AROUND,
        /** Runs before execution proceeds. */
        BEFORE,
        /** Runs in a {@code finally} block after execution completes. */
        AFTER
    }

    /** Parameter passed to a contributed hook method. */
    sealed interface HookParameter {
        /** No parameters. */
        record None() implements HookParameter {}

        /** Receives {@code io.pickleflow.platform.api.Execution}. */
        record ExecutionParameter() implements HookParameter {}

        /** Receives the return value of a static adapter method. */
        record Adapted(String adapterClass, String adapterMethod, boolean receivesFailure) implements HookParameter {}
    }

    /** Static adapter method transforming an argument or return value at runtime. */
    record TypeAdapter(String adapterClass, String adapterMethod) {}

    /** How a contributed {@code @DataTableType} method receives its table input. */
    sealed interface DataTableInput {
        /** Receives PickleFlow's {@code DataTable}. */
        record PickleFlowTable() implements DataTableInput {}

        /** Receives an adapted table via static adapter. */
        record AdaptedTable(TypeAdapter adapter) implements DataTableInput {}

        /** Invoked once per {@code Map<String, String>} row. */
        record EntryMap() implements DataTableInput {}

        /** Invoked once per {@code List<String>} row. */
        record RowList() implements DataTableInput {}

        /** Invoked once per {@code String} cell. */
        record CellList() implements DataTableInput {}
    }

    /** Which conversions a default converter serves. */
    enum DefaultKind {
        /** Any conversion. */
        ANY,
        /** Step capture values only. */
        PARAMETER,
        /** DataTable entries. */
        TABLE_ENTRY,
        /** DataTable cells. */
        TABLE_CELL
    }

    /** A contributed step definition. */
    record StepDeclaration(StepType.Kind kind, String pattern, StepType.PatternKind patternKind,
                           String description, String deprecatedReason) {}

    /** A contributed hook. */
    record HookDeclaration(String scope, HookPhase phase, int order, String tagExpression,
                           HookParameter parameter) {}

    /** A contributed converter declaration. */
    sealed interface ConverterDeclaration {
        /** A {@code @ParameterType}. */
        record ParameterType(ParameterTypeSchema schema, Type targetType) implements ConverterDeclaration {}

        /** A {@code @DataTableType}. */
        record DataTableType(Type targetType, DataTableInput input) implements ConverterDeclaration {}

        /** A {@code @DocStringType}. */
        record DocStringType(Type targetType, List<String> contentTypes) implements ConverterDeclaration {}

        /** A default converter. */
        record DefaultConverter(@Nullable TypeAdapter adapter, DefaultKind kind) implements ConverterDeclaration {}
    }

    /** Declarations contributed by one method. */
    record Contribution(List<StepDeclaration> steps, List<HookDeclaration> hooks,
                        List<ConverterDeclaration> converters) {

        /** Empty contribution. */
        public static final Contribution EMPTY = new Contribution(List.of(), List.of(), List.of());

        /** Validates and defensively copies lists. */
        public Contribution {
            steps = List.copyOf(steps);
            hooks = List.copyOf(hooks);
            converters = List.copyOf(converters);
        }
    }

    /** Indexing context passed to a {@link BytecodeGlueSource}. */
    interface Context {
        /**
         * @return merged Jandex index view (local classes plus dependency indexes)
         */
        IndexView index();

        /**
         * Reports a coded problem defined by {@link #problemCodes()}.
         *
         * @param owner     class declaring the problem
         * @param method    method declaring the problem, or {@code null}
         * @param code      problem code name
         * @param message   human-readable message
         * @param arguments text arguments
         * @param lists     list arguments
         */
        void report(ClassInfo owner, @Nullable MethodInfo method, String code, String message,
                    Map<String, String> arguments, Map<String, List<String>> lists);

        /**
         * Reports a generic error.
         *
         * @param owner   class declaring the problem
         * @param method  method declaring the problem, or {@code null}
         * @param message human-readable message
         */
        void reportError(ClassInfo owner, @Nullable MethodInfo method, String message);
    }

    /**
     * Returns whether {@code owner} declares glue recognized by this source so that dependency modules exposing
     * external annotations (such as {@code io.cucumber.java}) are visible without requiring PickleFlow's {@code @Glue}.
     *
     * @param context indexing context
     * @param owner   candidate class
     * @return {@code true} if {@code owner} declares glue for this source
     */
    default boolean declaresGlue(Context context, ClassInfo owner) {
        return false;
    }

    /**
     * Reads glue declarations contributed by {@code method} on {@code owner}.
     *
     * @param context indexing context
     * @param owner   declaring class
     * @param method  candidate method
     * @return contributed declarations, or {@link Contribution#EMPTY}
     */
    default Contribution read(Context context, ClassInfo owner, MethodInfo method) {
        return Contribution.EMPTY;
    }

    /**
     * @param context   indexing context
     * @param parameter trailing step parameter
     * @return whether the parameter asks for a transposed DataTable
     */
    default boolean isTransposed(Context context, MethodParameterInfo parameter) {
        return false;
    }

    /**
     * @param context       indexing context
     * @param parameterType trailing parameter type
     * @return static adapter converting a PickleFlow {@code DataTable}, or {@code null}
     */
    default @Nullable TypeAdapter dataTableAdapter(Context context, Type parameterType) {
        return null;
    }

    /**
     * @param context       indexing context
     * @param parameterType trailing parameter type
     * @return static adapter converting a PickleFlow {@code DocString}, or {@code null}
     */
    default @Nullable TypeAdapter docStringAdapter(Context context, Type parameterType) {
        return null;
    }

    /**
     * @return problem code catalog for this source, or {@code null} when it reports none
     */
    default @Nullable CodeCatalog problemCodes() {
        return null;
    }
}
