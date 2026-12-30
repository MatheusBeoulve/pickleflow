package io.github.pickleflow.compat.cucumber.runtime;

import io.cucumber.core.backend.Status;
import io.cucumber.core.backend.TestCaseState;
import io.cucumber.datatable.DataTable.TableConverter;
import io.cucumber.datatable.DataTableTypeRegistry;
import io.cucumber.datatable.DataTableTypeRegistryTableConverter;
import io.cucumber.java.Scenario;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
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
     * Converts a PickleFlow {@link DataTable} into Cucumber's {@link io.cucumber.datatable.DataTable}, an empty cell
     * becoming {@code null} as Cucumber's runner makes it.
     *
     * @param table PickleFlow data table
     * @return Cucumber data table
     */
    public static io.cucumber.datatable.DataTable toDataTable(DataTable table) {
        List<List<@Nullable String>> cells = new ArrayList<>();
        for (List<String> row : table.asLists()) {
            List<@Nullable String> cucumberRow = new ArrayList<>(row.size());
            for (String cell : row) {
                cucumberRow.add(cell.isEmpty() ? null : cell);
            }
            cells.add(cucumberRow);
        }
        return io.cucumber.datatable.DataTable.create(cells, TABLE_CONVERTER);
    }

    /**
     * Converts a PickleFlow {@link DataTable} to a header-keyed map, as Cucumber's built-in {@code Map<String,
     * String>} conversion does.
     *
     * @param table PickleFlow data table
     * @return the table as a map
     */
    public static Map<String, String> toStringMap(DataTable table) {
        return toDataTable(table).asMap();
    }

    /**
     * Converts a PickleFlow {@link DataTable} to a flat list of cells, as Cucumber's built-in {@code List<String>}
     * conversion does.
     *
     * @param table PickleFlow data table
     * @return all cells in row order
     */
    public static List<String> toStringList(DataTable table) {
        return toDataTable(table).asList();
    }

    /**
     * Converts a PickleFlow {@link DataTable} to a header-keyed map per row, as Cucumber's built-in
     * {@code List<Map<String, String>>} conversion does.
     *
     * @param table PickleFlow data table
     * @return the table rows as maps
     */
    public static List<Map<String, String>> toListOfStringMaps(DataTable table) {
        return toDataTable(table).asMaps();
    }

    /**
     * Converts a PickleFlow {@link DataTable} to a list per row, as Cucumber's built-in {@code List<List<String>>}
     * conversion does.
     *
     * @param table PickleFlow data table
     * @return the table rows as lists
     */
    public static List<List<String>> toListOfStringLists(DataTable table) {
        return toDataTable(table).asLists();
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
     * A table as Cucumber passes it to an {@code Object} parameter: its own {@link io.cucumber.datatable.DataTable}.
     *
     * @param table the step's table
     * @return Cucumber's data table, as an {@code Object}
     */
    public static Object toDataTableObject(DataTable table) {
        return toDataTable(table);
    }

    /**
     * A DocString as Cucumber passes it to an {@code Object} parameter: its own {@link io.cucumber.docstring.DocString}.
     *
     * @param docString the step's DocString
     * @return Cucumber's doc string, as an {@code Object}
     */
    public static Object toDocStringObject(DocString docString) {
        return toDocString(docString);
    }

    /**
     * The text of a DocString, which Cucumber passes to a {@code String} parameter whatever its content type.
     *
     * @param docString the step's DocString
     * @return its content
     */
    public static String toDocStringContent(DocString docString) {
        return docString.content();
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
     * Functional interface matching a Cucumber default transformer whose value parameter is a {@code String}.
     */
    @FunctionalInterface
    public interface StringDefaultTransformer {

        /**
         * Converts {@code fromValue} into {@code toValueType}.
         *
         * @param fromValue   raw string value; {@code null} for a capture that took no part in the match
         * @param toValueType target Java type
         * @return converted value
         * @throws Throwable if conversion fails
         */
        @Nullable Object transform(@Nullable String fromValue, Type toValueType) throws Throwable;
    }

    /**
     * Functional interface matching a Cucumber default data table entry transformer whose entry is a map.
     */
    @FunctionalInterface
    public interface EntryDefaultTransformer {

        /**
         * Converts one table entry row into {@code toValueType}.
         *
         * @param fromValue   header-keyed row
         * @param toValueType target Java type
         * @return converted value
         * @throws Throwable if conversion fails
         */
        @Nullable Object transform(Map<String, String> fromValue, Type toValueType) throws Throwable;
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

    /**
     * Adapts a default transformer that takes a {@code String} first parameter. A capture that did not take part in
     * the match, such as an optional regex group, is {@code null}, which Cucumber passes to it too.
     *
     * @param transformer underlying transformer method
     * @param from        source value, a {@code String} or {@code null}
     * @param to          target Java type
     * @return converted value
     * @throws Throwable if {@code transformer} throws
     */
    public static @Nullable Object convertDefaultString(StringDefaultTransformer transformer, @Nullable Object from,
                                                        Type to) throws Throwable {
        if (from != null && !(from instanceof String)) {
            throw new IllegalArgumentException("A default transformer taking a String cannot convert "
                    + from.getClass().getName());
        }
        return transformer.transform((String) from, to);
    }

    /**
     * Adapts a default data table entry transformer that takes a {@code Map<String, String>} first parameter.
     *
     * @param transformer underlying transformer method
     * @param from        source table or row
     * @param to          target Java type
     * @return converted value
     * @throws Throwable if {@code transformer} throws
     */
    public static @Nullable Object convertDefaultEntry(EntryDefaultTransformer transformer, @Nullable Object from,
                                                      Type to) throws Throwable {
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
            List<Map<String, String>> rows = table.asMaps();
            if (rows.size() == 1) {
                return transformer.transform(rows.get(0), to);
            }
            throw new IllegalArgumentException(
                    "A default data table entry transformer converts one row or a list of rows, not " + to);
        }
        if (from instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, String> row = (Map<String, String>) map;
            return transformer.transform(row, to);
        }
        throw new IllegalArgumentException("A default data table entry transformer takes a Map entry, not "
                + (from == null ? "null" : from.getClass().getName()));
    }

    /**
     * Adapts a default data table cell transformer that takes an {@code Object} first parameter.
     *
     * @param transformer underlying transformer method
     * @param from        source value or table
     * @param to          target Java type
     * @return converted value
     * @throws Throwable if {@code transformer} throws
     */
    public static @Nullable Object convertDefaultCell(DefaultTransformer transformer, @Nullable Object from, Type to)
            throws Throwable {
        return convertCells(transformer::transform, from, to);
    }

    /**
     * Adapts a default data table cell transformer that takes a {@code String} first parameter.
     *
     * @param transformer underlying transformer method
     * @param from        source value or table
     * @param to          target Java type
     * @return converted value
     * @throws Throwable if {@code transformer} throws
     */
    public static @Nullable Object convertDefaultCellString(StringDefaultTransformer transformer,
                                                            @Nullable Object from, Type to) throws Throwable {
        return convertCells(transformer::transform, from, to);
    }

    @FunctionalInterface
    private interface CellTransformer {
        @Nullable Object transform(String fromValue, Type toValueType) throws Throwable;
    }

    private static @Nullable Object convertCells(CellTransformer transformer, @Nullable Object from, Type to)
            throws Throwable {
        if (from instanceof String text) {
            return transformer.transform(text, to);
        }
        if (!(from instanceof DataTable table)) {
            throw new IllegalArgumentException("A default data table cell transformer takes a table cell, not "
                    + (from == null ? "null" : from.getClass().getName()));
        }
        if (to instanceof ParameterizedType pt
                && pt.getRawType() instanceof Class<?> raw
                && (raw == List.class || raw == Collection.class || raw == Iterable.class)
                && pt.getActualTypeArguments().length == 1) {
            Type elementType = pt.getActualTypeArguments()[0];
            if (isStringList(elementType)) {
                return table.asLists();
            }
            if (isStringMap(elementType)) {
                return table.asMaps();
            }
            if (elementType instanceof ParameterizedType element
                    && element.getRawType() instanceof Class<?> elementRaw) {
                if (elementRaw == List.class && element.getActualTypeArguments().length == 1) {
                    Type cellType = element.getActualTypeArguments()[0];
                    List<List<@Nullable Object>> rows = new ArrayList<>();
                    for (List<String> row : table.asLists()) {
                        List<@Nullable Object> converted = new ArrayList<>(row.size());
                        for (String cell : row) {
                            converted.add(transformer.transform(cell, cellType));
                        }
                        rows.add(Collections.unmodifiableList(converted));
                    }
                    return Collections.unmodifiableList(rows);
                }
                if (elementRaw == Map.class && element.getActualTypeArguments().length == 2) {
                    Type keyType = element.getActualTypeArguments()[0];
                    Type valueType = element.getActualTypeArguments()[1];
                    List<Map<@Nullable Object, @Nullable Object>> rows = new ArrayList<>();
                    for (Map<String, String> row : table.asMaps()) {
                        Map<@Nullable Object, @Nullable Object> converted = new LinkedHashMap<>();
                        row.forEach((key, value) -> converted.put(convertKey(transformer, key, keyType),
                                transformUnchecked(transformer, value, valueType)));
                        rows.add(Collections.unmodifiableMap(converted));
                    }
                    return Collections.unmodifiableList(rows);
                }
            }
            if (!elementType.getTypeName().equals("java.lang.String")) {
                List<@Nullable Object> values = new ArrayList<>();
                for (List<String> row : table.asLists()) {
                    if (row.size() != 1) {
                        throw new IllegalArgumentException(
                                "A default data table cell transformer can build a list of scalars only from a "
                                        + "single-column table, not " + to);
                    }
                    values.add(transformer.transform(row.get(0), elementType));
                }
                return Collections.unmodifiableList(values);
            }
        }
        if (to instanceof ParameterizedType pt
                && pt.getRawType() instanceof Class<?> raw
                && raw == Map.class
                && pt.getActualTypeArguments().length == 2) {
            // As Cucumber does: each row is a key in the first column and its value in the second
            Type keyType = pt.getActualTypeArguments()[0];
            Type valueType = pt.getActualTypeArguments()[1];
            Map<@Nullable Object, @Nullable Object> converted = new LinkedHashMap<>();
            for (List<String> row : table.asLists()) {
                if (row.size() != 2) {
                    throw new IllegalArgumentException("A default data table cell transformer can build " + to
                            + " only from a two-column table of keys and values, not a row of " + row.size()
                            + " cells");
                }
                Object key = convertKey(transformer, row.get(0), keyType);
                if (converted.containsKey(key)) {
                    throw new IllegalArgumentException("The table gives the key '" + row.get(0) + "' of " + to
                            + " more than once");
                }
                converted.put(key, transformer.transform(row.get(1), valueType));
            }
            return Collections.unmodifiableMap(converted);
        }
        throw new IllegalArgumentException(
                "A default data table cell transformer cannot build " + to + " from this table");
    }

    /** @return {@code key} as {@code type}: as it is for a {@code String}, else as the transformer makes it */
    private static @Nullable Object convertKey(CellTransformer transformer, String key, Type type) {
        return type == String.class ? key : transformUnchecked(transformer, key, type);
    }

    private static @Nullable Object transformUnchecked(CellTransformer transformer, String value, Type type) {
        try {
            return transformer.transform(value, type);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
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
        return newScenario(execution, null);
    }

    /**
     * Creates a Cucumber {@link Scenario} view for an {@code @After} hook execution.
     *
     * @param execution current PickleFlow execution
     * @param failure   failure thrown by the scenario, or {@code null} if it passed
     * @return Cucumber scenario adapter
     */
    public static Scenario afterScenario(Execution execution, @Nullable Throwable failure) {
        return newScenario(execution, failure);
    }

    private static Scenario newScenario(Execution execution, @Nullable Throwable failure) {
        try {
            return SCENARIO_CONSTRUCTOR.newInstance(new AdaptedTestCaseState(execution, failure));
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

    /**
     * The scenario as Cucumber's hooks see it, step hooks included; what they attach or log is published through the
     * PickleFlow execution running them, as {@link Published#ATTACHMENT} and {@link Published#LOG} events of the
     * scenario.
     */
    private static final class AdaptedTestCaseState implements TestCaseState {

        private final Execution execution;
        private final Descriptor descriptor;
        private final io.github.pickleflow.platform.api.@Nullable Status status;
        private final @Nullable Throwable failure;

        @SuppressWarnings("resource") // execution owns the lifetime
        private AdaptedTestCaseState(Execution execution, @Nullable Throwable failure) {
            this.execution = execution;
            // the scenario the hook runs in: around a step, which opens no lifetime, its lifetime's node
            this.descriptor = execution.lifetime().findInstance(Descriptor.class)
                    .orElseGet(() -> execution.node().descriptor());
            this.status = execution.status();
            this.failure = failure;
        }

        @Override
        public Collection<String> getSourceTagNames() {
            return descriptor.tags().stream().map(Tag::name).toList();
        }

        @Override
        public Status getStatus() {
            if (status != null) {
                return switch (status) {
                    case PASSED -> Status.PASSED;
                    case FAILED -> Status.FAILED;
                    case SKIPPED -> Status.SKIPPED;
                    case PENDING -> Status.PENDING;
                };
            }
            if (failure == null) {
                return Status.UNDEFINED;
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
        public void attach(byte[] data, String mediaType, @Nullable String name) {
            execution.publish(Published.ATTACHMENT, named(name), new Content(mediaType, new Content.Binary(data)));
        }

        @Override
        public void attach(String data, String mediaType, @Nullable String name) {
            execution.publish(Published.ATTACHMENT, named(name), new Content(mediaType, new Content.Text(data)));
        }

        @Override
        public void log(String text) {
            execution.publish(Published.LOG, Map.of(), new Content("text/plain", new Content.Text(text)));
        }

        private static Map<String, Value> named(@Nullable String name) {
            return name == null ? Map.of() : Map.of("name", new Value.Text(name));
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
