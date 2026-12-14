package io.pickleflow.processor.cucumber;

import io.cucumber.core.backend.Status;
import io.cucumber.core.backend.TestCaseState;
import io.cucumber.datatable.DataTable.TableConverter;
import io.cucumber.datatable.DataTableTypeRegistry;
import io.cucumber.datatable.DataTableTypeRegistryTableConverter;
import io.cucumber.java.Scenario;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.PendingException;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Runtime adapters bridging PickleFlow model/execution types to Cucumber's {@link io.cucumber.datatable.DataTable},
 * {@link io.cucumber.docstring.DocString}, and {@link Scenario} types.
 *
 * @since 0.1.0
 */
public final class CucumberAdapters {

    private static final Constructor<Scenario> SCENARIO_CONSTRUCTOR = scenarioConstructor();
    private static final TableConverter TABLE_CONVERTER =
            new DataTableTypeRegistryTableConverter(new DataTableTypeRegistry(Locale.ROOT));

    private CucumberAdapters() {}

    /**
     * Converts a PickleFlow {@link DataTable} into Cucumber's {@link io.cucumber.datatable.DataTable}.
     *
     * @param table PickleFlow data table
     * @return Cucumber data table
     */
    public static io.cucumber.datatable.DataTable toDataTable(DataTable table) {
        return io.cucumber.datatable.DataTable.create(table.asLists(), TABLE_CONVERTER);
    }

    /**
     * Converts a PickleFlow {@link DocString} into Cucumber's {@link io.cucumber.docstring.DocString}.
     *
     * @param docString PickleFlow doc string
     * @return Cucumber doc string
     */
    public static io.cucumber.docstring.DocString toDocString(DocString docString) {
        return io.cucumber.docstring.DocString.create(docString.content(), docString.contentType());
    }

    /**
     * Functional interface matching Cucumber's {@code @DefaultParameterTransformer},
     * {@code @DefaultDataTableEntryTransformer}, and {@code @DefaultDataTableCellTransformer} method signature.
     */
    @FunctionalInterface
    public interface DefaultTransformer {

        /**
         * Converts {@code fromValue} into {@code toValueType}.
         *
         * @param fromValue   raw value (String, Map, List, etc.)
         * @param toValueType target Java type
         * @return converted value
         * @throws Throwable if conversion fails
         */
        @Nullable Object transform(@Nullable Object fromValue, Type toValueType) throws Throwable;
    }

    /**
     * Adapts PickleFlow's {@link DataTable} and {@link DocString} arguments for Cucumber default transformer methods.
     *
     * @param transformer underlying Cucumber default transformer method
     * @param from        source value
     * @param to          target Java type
     * @return converted value
     * @throws Throwable if {@code transformer} throws
     */
    public static @Nullable Object convertDefault(DefaultTransformer transformer, @Nullable Object from, Type to)
            throws Throwable {
        if (from instanceof DataTable table) {
            if (to instanceof ParameterizedType pt
                    && pt.getRawType() instanceof Class<?> raw
                    && (raw == List.class || raw == Collection.class || raw == Iterable.class)
                    && pt.getActualTypeArguments().length == 1) {
                Type elementType = pt.getActualTypeArguments()[0];
                if (isStringMap(elementType)) {
                    return table.asMaps();
                }
                if (isStringList(elementType)) {
                    return table.asLists();
                }
                List<@Nullable Object> rows = new ArrayList<>();
                for (Map<String, String> row : table.asMaps()) {
                    rows.add(transformer.transform(row, elementType));
                }
                return Collections.unmodifiableList(rows);
            }
            return transformer.transform(table.asMaps(), to);
        }
        if (from instanceof DocString docString) {
            return transformer.transform(docString.content(), to);
        }
        return transformer.transform(from, to);
    }

    private static boolean isStringMap(Type type) {
        if (type == Map.class) {
            return true;
        }
        if (!(type instanceof ParameterizedType pt) || pt.getRawType() != Map.class) {
            return false;
        }
        Type[] args = pt.getActualTypeArguments();
        return args.length == 2 && args[0] == String.class && args[1] == String.class;
    }

    private static boolean isStringList(Type type) {
        if (type == List.class) {
            return true;
        }
        if (!(type instanceof ParameterizedType pt) || pt.getRawType() != List.class) {
            return false;
        }
        Type[] args = pt.getActualTypeArguments();
        return args.length == 1 && args[0] == String.class;
    }

    /**
     * Creates a Cucumber {@link Scenario} view for a {@code @Before} hook execution.
     *
     * @param execution current PickleFlow execution
     * @return Cucumber scenario adapter
     */
    public static Scenario beforeScenario(Execution execution) {
        return newScenario(execution.node().descriptor(), null);
    }

    /**
     * Creates a Cucumber {@link Scenario} view for an {@code @After} hook execution.
     *
     * @param execution current PickleFlow execution
     * @param failure   failure thrown by the scenario, or {@code null} if it passed
     * @return Cucumber scenario adapter
     */
    public static Scenario afterScenario(Execution execution, @Nullable Throwable failure) {
        return newScenario(execution.node().descriptor(), failure);
    }

    private static Scenario newScenario(Descriptor descriptor, @Nullable Throwable failure) {
        try {
            return SCENARIO_CONSTRUCTOR.newInstance(new AdaptedTestCaseState(descriptor, failure));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot instantiate io.cucumber.java.Scenario", e);
        }
    }

    private static Constructor<Scenario> scenarioConstructor() {
        try {
            Constructor<Scenario> constructor = Scenario.class.getDeclaredConstructor(TestCaseState.class);
            constructor.setAccessible(true);
            return constructor;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot access io.cucumber.java.Scenario(TestCaseState)", e);
        }
    }

    private static final class AdaptedTestCaseState implements TestCaseState {

        private final Descriptor descriptor;
        private final @Nullable Throwable failure;

        private AdaptedTestCaseState(Descriptor descriptor, @Nullable Throwable failure) {
            this.descriptor = descriptor;
            this.failure = failure;
        }

        @Override
        public Collection<String> getSourceTagNames() {
            return descriptor.tags().stream().map(Tag::name).toList();
        }

        @Override
        public Status getStatus() {
            if (failure == null) {
                return Status.PASSED;
            }
            if (failure instanceof PendingException) {
                return Status.PENDING;
            }
            return Status.FAILED;
        }

        @Override
        public boolean isFailed() {
            return getStatus() == Status.FAILED;
        }

        @Override
        public void attach(byte[] data, String mediaType, String name) {
            // PickleFlow Scenario adapter does not buffer attachments yet
        }

        @Override
        public void attach(String data, String mediaType, String name) {
            // PickleFlow Scenario adapter does not buffer attachments yet
        }

        @Override
        public void log(String text) {
            // PickleFlow Scenario adapter does not buffer logs yet
        }

        @Override
        public String getName() {
            return descriptor.name();
        }

        @Override
        public String getId() {
            return descriptor.id();
        }

        @Override
        public URI getUri() {
            URI uri = descriptor.uri();
            return uri != null ? uri : URI.create("");
        }

        @Override
        public Integer getLine() {
            return descriptor.location().line();
        }
    }
}
