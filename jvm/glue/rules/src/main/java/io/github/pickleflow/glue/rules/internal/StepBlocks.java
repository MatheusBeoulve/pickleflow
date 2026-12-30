package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.model.api.Block;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.glue.rules.GlueReader.DATA_TABLE;
import static io.github.pickleflow.glue.rules.GlueReader.DOC_STRING;
import static io.github.pickleflow.glue.rules.GlueReader.PARAMETER;
import static io.github.pickleflow.glue.rules.GlueReader.TRANSPOSE;

/**
 * How a step's last parameter, past its captures, takes the step's block: a DataTable, a DocString, or either, and
 * what converts it.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
final class StepBlocks<C, M, A> {

    /** The containers a table of records converts into, whose element names the table's columns. */
    private static final Set<String> COLLECTIONS = Set.of("java.util.List", "java.util.Set",
            "java.util.Collection", "java.lang.Iterable");

    /**
     * The block a step takes and how.
     *
     * @param block     what it takes
     * @param table     how a table converts, if it takes one
     * @param docString how a DocString converts, if it takes one
     */
    record Resolution<C, M>(Block block, @Nullable TableConversion<C, M> table,
                            @Nullable DocConversion<C, M> docString) {}

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final GlueBackend<C, M, A> backend;

    StepBlocks(Reading<C, M, A> reading, GlueMembers<C, M, A> members) {
        this.reading = reading;
        this.members = members;
        this.backend = reading.backend();
    }

    /**
     * How the parameter at {@code lastIndex} takes the step's block, reporting why it cannot.
     *
     * @return how, or {@code null} when it cannot
     */
    @Nullable Resolution<C, M> resolve(C owner, M method, int lastIndex, String pattern,
                                       VisibleConverters<C, M> visible) {
        JvmType type = backend.parameterTypes(method).get(lastIndex);
        boolean isPfTable = JvmTypes.is(type, DATA_TABLE);
        boolean isPfDoc = JvmTypes.is(type, DOC_STRING);
        TypeAdapter tableAdapter = isPfTable ? null : reading.dataTableAdapter(type);
        TypeAdapter docAdapter = isPfDoc ? null : reading.docStringAdapter(type);
        boolean isDataTable = isPfTable || tableAdapter != null;
        boolean isDocString = isPfDoc || docAdapter != null;
        boolean transpose = members.hasParameterAnnotation(method, lastIndex, TRANSPOSE)
                || reading.isTransposed(method, lastIndex);
        String erased = JvmTypes.erased(type);
        Converter<C, M> tableConverter = visible.tableByReturn().get(erased);
        if (tableConverter != null && !tableConverter.type().equals(type)) {
            tableConverter = visible.visibleConverters().stream()
                    .filter(c -> c.kind() == ConverterKind.DATA_TABLE_TYPE && c.type().equals(type))
                    .findFirst()
                    .orElse(null);
        }
        List<Converter<C, M>> docConverters = visible.docsByReturn().getOrDefault(erased, List.of()).stream()
                .filter(c -> c.type().equals(type))
                .toList();
        Converter<C, M> tableDefault = tableDefault(type, visible.defaults());
        Converter<C, M> docDefault = visible.defaults().forDocString();

        StepType.Argument argument;
        if (isDataTable && isDocString && !transpose) {
            argument = StepType.Argument.ANY;
        } else if (isDataTable) {
            argument = StepType.Argument.DATA_TABLE;
        } else if (isDocString) {
            argument = transpose ? null : StepType.Argument.DOC_STRING;
        } else if (transpose) {
            argument = tableConverter != null || tableDefault != null ? StepType.Argument.DATA_TABLE : null;
        } else if (tableConverter != null && !docConverters.isEmpty()) {
            argument = StepType.Argument.ANY;
        } else if (tableConverter != null) {
            argument = StepType.Argument.DATA_TABLE;
        } else if (!docConverters.isEmpty()) {
            argument = StepType.Argument.DOC_STRING;
        } else if (docDefault != null) {
            argument = StepType.Argument.ANY;
        } else if (tableDefault != null) {
            argument = StepType.Argument.DATA_TABLE;
        } else {
            argument = null;
        }
        if (argument == null) {
            reportUnresolved(owner, method, lastIndex, pattern, type, isDocString, transpose);
            return null;
        }
        if (isDataTable && isDocString && !transpose) {
            // a type both a table and a DocString are adapted to, such as Cucumber's Object, takes either as it is
            return new Resolution<>(Block.ANY, new TableConversion<>(false, tableConverter, null, tableAdapter),
                    new DocConversion<>(true, List.of(), null, docAdapter));
        }
        if (isDataTable) {
            return new Resolution<>(Block.DATA_TABLE,
                    new TableConversion<>(transpose, tableConverter, null, tableAdapter), null);
        }
        if (isDocString) {
            return new Resolution<>(Block.DOC_STRING, null,
                    new DocConversion<>(true, List.of(), null, docAdapter));
        }
        if (transpose) {
            return new Resolution<>(Block.DATA_TABLE,
                    new TableConversion<>(true, tableConverter, tableDefault, null), null);
        }
        if (tableConverter != null || !docConverters.isEmpty()) {
            TableConversion<C, M> table = tableConverter != null
                    ? new TableConversion<>(false, tableConverter, tableDefault, null) : null;
            DocConversion<C, M> doc = !docConverters.isEmpty()
                    ? new DocConversion<>(false, docConverters, docDefault, null) : null;
            Block block = table != null && doc != null ? Block.ANY
                    : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            return new Resolution<>(block, table, doc);
        }
        if (docDefault != null) {
            return new Resolution<>(Block.ANY,
                    new TableConversion<>(false, null, tableDefault, null),
                    new DocConversion<>(false, List.of(), docDefault, null));
        }
        return new Resolution<>(Block.DATA_TABLE,
                new TableConversion<>(false, null, tableDefault, null), null);
    }

    private void reportUnresolved(C owner, M method, int lastIndex, String pattern, JvmType type,
                                  boolean isDocString, boolean transpose) {
        Map<String, String> parameter = Map.of(PARAMETER, members.parameterName(method, lastIndex));
        if (isDocString) {
            reading.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                    "@Transpose transposes a DataTable, not a DocString", parameter);
        } else if (transpose) {
            reading.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                    "its last parameter, of type " + JvmTypes.display(type) + ", takes a transposed DataTable, "
                    + "which needs a @DataTableType or a @DefaultConverter", parameter);
        } else {
            reading.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                    "its last parameter, of type " + JvmTypes.display(type) + ", is no capture of \"" + pattern
                    + "\"; as a table or DocString it needs a @DataTableType, a @DocStringType or a "
                    + "@DefaultConverter, unless it is a DataTable or a DocString", parameter);
        }
    }

    /** The default converter a table converts into {@code type} with: a cell one for cells, else an entry one. */
    private static <C, M> @Nullable Converter<C, M> tableDefault(JvmType type,
                                                                 VisibleConverters.Defaults<C, M> defaults) {
        Converter<C, M> entry = defaults.tableEntry();
        Converter<C, M> cell = defaults.tableCell();
        if (entry == null && cell == null) {
            return defaults.any();
        }
        if (entry == null) {
            return cell;
        }
        if (cell == null) {
            return entry;
        }
        if (JvmTypes.parameterized(type)) {
            String raw = JvmTypes.erased(type);
            if ((raw.equals("java.util.List") || raw.equals("java.util.Collection")
                    || raw.equals("java.lang.Iterable"))
                    && type.arguments().size() == 1) {
                String element = JvmTypes.erased(type.arguments().get(0));
                if (element.equals("java.util.Map") || element.equals("java.util.List")
                        || element.startsWith("java.lang.")) {
                    return cell;
                }
            }
            // A map's keys and values are cells, one row each
            if (raw.equals("java.util.Map") && type.arguments().size() == 2) {
                return cell;
            }
        }
        return entry;
    }

    /**
     * The header a table converted into {@code type} is expected to have: the components of the record it is, or of
     * the record a {@code List}, {@code Set}, {@code Collection} or {@code Iterable} of it holds, as an object mapper
     * names columns; down the first column when the table is transposed.
     */
    StepType.TableHeader tableHeader(JvmType type, boolean transposed) {
        JvmType element = type;
        if (type.kind() == JvmType.Kind.CLASS && type.arguments().size() == 1
                && COLLECTIONS.contains(JvmTypes.erased(type))) {
            element = type.arguments().get(0);
        }
        if (element.kind() != JvmType.Kind.CLASS) {
            return StepType.TableHeader.NONE;
        }
        C record = backend.resolve(element.name());
        if (record == null || backend.kind(record) != ClassKind.RECORD) {
            return StepType.TableHeader.NONE;
        }
        List<String> names = backend.recordComponents(record);
        if (names.isEmpty() || names.stream().anyMatch(String::isBlank)) {
            return StepType.TableHeader.NONE;
        }
        return new StepType.TableHeader(names, transposed);
    }
}
