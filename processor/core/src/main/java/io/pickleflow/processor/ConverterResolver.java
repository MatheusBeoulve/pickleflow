package io.pickleflow.processor;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.processor.GlueReader.Block;
import io.pickleflow.processor.GlueReader.Conversion;
import io.pickleflow.processor.GlueReader.Converter;
import io.pickleflow.processor.GlueReader.ConverterKind;
import io.pickleflow.processor.GlueReader.DocConversion;
import io.pickleflow.processor.GlueReader.Reach;
import io.pickleflow.processor.GlueReader.TableConversion;
import io.pickleflow.processor.api.GlueSource;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Validates converter declarations ({@code @ParameterType}, {@code @DataTableType}, {@code @DocStringType},
 * {@code @DefaultConverter}) and resolves how step captures and trailing table/DocString arguments convert into method
 * parameter types.
 */
final class ConverterResolver {

    /** Result of resolving a step method's trailing block parameter. */
    record BlockResolution(Block block, @Nullable TableConversion table, @Nullable DocConversion docString) {}

    private static final Map<String, String> INTEGERS = Map.of(
            "byte", "Byte.parseByte",
            "java.lang.Byte", "Byte.valueOf",
            "short", "Short.parseShort",
            "java.lang.Short", "Short.valueOf",
            "int", "Integer.parseInt",
            "java.lang.Integer", "Integer.valueOf",
            "long", "Long.parseLong",
            "java.lang.Long", "Long.valueOf",
            "java.math.BigInteger", "new java.math.BigInteger");
    private static final Map<String, String> FLOATS = Map.of(
            "float", "Float.parseFloat",
            "java.lang.Float", "Float.valueOf",
            "double", "Double.parseDouble",
            "java.lang.Double", "Double.valueOf",
            "java.math.BigDecimal", "new java.math.BigDecimal");
    private static final Map<String, String> SCALARS = Map.ofEntries(
            Map.entry("boolean", "Boolean.parseBoolean"),
            Map.entry("java.lang.Boolean", "Boolean.valueOf"),
            Map.entry("byte", "Byte.parseByte"),
            Map.entry("java.lang.Byte", "Byte.valueOf"),
            Map.entry("short", "Short.parseShort"),
            Map.entry("java.lang.Short", "Short.valueOf"),
            Map.entry("int", "Integer.parseInt"),
            Map.entry("java.lang.Integer", "Integer.valueOf"),
            Map.entry("long", "Long.parseLong"),
            Map.entry("java.lang.Long", "Long.valueOf"),
            Map.entry("float", "Float.parseFloat"),
            Map.entry("java.lang.Float", "Float.valueOf"),
            Map.entry("double", "Double.parseDouble"),
            Map.entry("java.lang.Double", "Double.valueOf"),
            Map.entry("java.math.BigInteger", "new java.math.BigInteger"),
            Map.entry("java.math.BigDecimal", "new java.math.BigDecimal"));
    private static final Map<String, Map<String, String>> PARSERS = Map.of(
            "byte", INTEGERS,
            "short", Map.of(
                    "short", "Short.parseShort", "java.lang.Short", "Short.valueOf",
                    "int", "Integer.parseInt", "java.lang.Integer", "Integer.valueOf",
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "int", Map.of(
                    "int", "Integer.parseInt", "java.lang.Integer", "Integer.valueOf",
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "long", Map.of(
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "BigInteger", Map.of("java.math.BigInteger", "new java.math.BigInteger"),
            "float", FLOATS,
            "double", Map.of(
                    "double", "Double.parseDouble", "java.lang.Double", "Double.valueOf",
                    "java.math.BigDecimal", "new java.math.BigDecimal"),
            "BigDecimal", Map.of("java.math.BigDecimal", "new java.math.BigDecimal"),
            "any", SCALARS,
            "", SCALARS);

    private final Types types;
    private final ElementAnnotations annotations;
    private final ElementAnnotations.Diagnostics diagnostics;
    private final Function<GlueSource, GlueSource.Context> sourceContexts;
    private final List<GlueSource> glueSources;

    ConverterResolver(Types types, ElementAnnotations annotations, ElementAnnotations.Diagnostics diagnostics,
                      Function<GlueSource, GlueSource.Context> sourceContexts, List<GlueSource> glueSources) {
        this.types = types;
        this.annotations = annotations;
        this.diagnostics = diagnostics;
        this.sourceContexts = sourceContexts;
        this.glueSources = glueSources;
    }

    @Nullable Converter readConverter(TypeElement owner,
                                      ExecutableElement method,
                                      List<Converter> known,
                                      Supplier<String> bridgeName) {
        AnnotationMirror parameterType = annotations.annotation(method, GlueReader.PARAMETER_TYPE);
        AnnotationMirror dataTableType = annotations.annotation(method, GlueReader.DATA_TABLE_TYPE);
        AnnotationMirror docStringType = annotations.annotation(method, GlueReader.DOC_STRING_TYPE);
        AnnotationMirror defaultConverter = annotations.annotation(method, GlueReader.DEFAULT_CONVERTER);
        int kinds = (parameterType != null ? 1 : 0) + (dataTableType != null ? 1 : 0)
                + (docStringType != null ? 1 : 0) + (defaultConverter != null ? 1 : 0);
        if (kinds == 0) {
            return null;
        }
        if (kinds > 1) {
            diagnostics.report(JvmProblem.CONVERTER_ROLES, method,
                    "a method converts one way: it cannot be more than one of @ParameterType, "
                    + "@DataTableType, @DocStringType and @DefaultConverter");
            return null;
        }
        if (!ElementAnnotations.callable(owner, method, "converter", diagnostics)) {
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method, "a converter returns what it converts into");
            return null;
        }
        Reach reach = annotations.reach(owner);
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameterType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.String")) {
                diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method,
                        "a @ParameterType method takes the captured value, a String");
                return null;
            }
            Map<String, Object> values = annotations.values(parameterType);
            String placeholder = values.get("value") instanceof String text ? text : "";
            if (hasDuplicateParameterType(method, placeholder, reach, known)) {
                return null;
            }
            ParameterTypeSchema schema;
            try {
                schema = new ParameterTypeSchema(placeholder, ElementAnnotations.strings(values.get("regexps")),
                        values.get("valueGroup") instanceof Integer group ? group : 0,
                        values.get("escape") instanceof String escape ? escape : "",
                        ElementAnnotations.simpleType(returned),
                        values.get("description") instanceof String description ? description : "",
                        values.get("example") instanceof String example ? example : "");
            } catch (IllegalArgumentException e) {
                diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method, String.valueOf(e.getMessage()));
                return null;
            }
            return new Converter(owner, method, ConverterKind.PARAMETER_TYPE, bridgeName.get(), returned,
                    List.of(), reach, schema, new GlueSource.DataTableInput.PickleFlowTable(), null,
                    GlueSource.DefaultKind.ANY);
        }
        if (dataTableType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), GlueReader.DATA_TABLE)) {
                diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method, "a @DataTableType method takes the DataTable");
                return null;
            }
            if (hasDuplicateDataTableType(method, returned, reach, known)) {
                return null;
            }
            return new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE, bridgeName.get(), returned,
                    List.of(), reach, null, new GlueSource.DataTableInput.PickleFlowTable(), null,
                    GlueSource.DefaultKind.ANY);
        }
        if (docStringType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.String")) {
                diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method,
                        "a @DocStringType method takes the DocString's body, a String");
                return null;
            }
            List<String> contentTypes = new ArrayList<>();
            for (String contentType : ElementAnnotations.strings(annotations.values(docStringType).get("value"))) {
                String normalized = contentType.strip().toLowerCase(Locale.ROOT);
                if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                    contentTypes.add(normalized);
                }
            }
            if (hasDuplicateDocStringType(method, returned, contentTypes, reach, known)) {
                return null;
            }
            return new Converter(owner, method, ConverterKind.DOC_STRING_TYPE, bridgeName.get(), returned,
                    List.copyOf(contentTypes), reach, null, new GlueSource.DataTableInput.PickleFlowTable(), null,
                    GlueSource.DefaultKind.ANY);
        }
        if (parameters.size() != 2 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.Object")
                || !ElementAnnotations.isType(parameters.get(1).asType(), "java.lang.reflect.Type")) {
            diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method,
                    "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        for (Converter other : known) {
            if (other.kind() == ConverterKind.DEFAULT && other.defaultKind() == GlueSource.DefaultKind.ANY
                    && other.reach().overlaps(reach)) {
                diagnostics.report(JvmProblem.CONVERTER_DUPLICATE, method,
                        "there is one @DefaultConverter, " + other.owner().getSimpleName() + "."
                        + other.method().getSimpleName());
                return null;
            }
        }
        return new Converter(owner, method, ConverterKind.DEFAULT, bridgeName.get(), returned, List.of(),
                reach, null, new GlueSource.DataTableInput.PickleFlowTable(), null, GlueSource.DefaultKind.ANY);
    }

    @Nullable Converter readContributedConverter(TypeElement owner,
                                                 ExecutableElement method,
                                                 GlueSource.ConverterDeclaration declaration,
                                                 List<Converter> known,
                                                 Supplier<String> bridgeName) {
        if (!ElementAnnotations.callable(owner, method, "converter", diagnostics)) {
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method, "a converter returns what it converts into");
            return null;
        }
        Reach reach = annotations.reach(owner);
        return switch (declaration) {
            case GlueSource.ConverterDeclaration.ParameterType parameterType -> {
                ParameterTypeSchema schema = parameterType.schema();
                if (hasDuplicateParameterType(method, schema.placeholder(), reach, known)) {
                    yield null;
                }
                yield new Converter(owner, method, ConverterKind.PARAMETER_TYPE, bridgeName.get(),
                        parameterType.targetType(), List.of(), reach, schema,
                        new GlueSource.DataTableInput.PickleFlowTable(), null, GlueSource.DefaultKind.ANY);
            }
            case GlueSource.ConverterDeclaration.DataTableType dataTableType -> {
                if (hasDuplicateDataTableType(method, dataTableType.targetType(), reach, known)) {
                    yield null;
                }
                yield new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE, bridgeName.get(),
                        dataTableType.targetType(), List.of(), reach, null, dataTableType.input(), null,
                        GlueSource.DefaultKind.ANY);
            }
            case GlueSource.ConverterDeclaration.DocStringType docStringType -> {
                if (hasDuplicateDocStringType(method, docStringType.targetType(), docStringType.contentTypes(),
                        reach, known)) {
                    yield null;
                }
                yield new Converter(owner, method, ConverterKind.DOC_STRING_TYPE, bridgeName.get(),
                        docStringType.targetType(), docStringType.contentTypes(), reach, null,
                        new GlueSource.DataTableInput.PickleFlowTable(), null, GlueSource.DefaultKind.ANY);
            }
            case GlueSource.ConverterDeclaration.DefaultConverter defaultConverter -> {
                GlueSource.DefaultKind kind = defaultConverter.kind();
                List<? extends VariableElement> parameters = method.getParameters();
                if (!validDefaultSignature(kind, parameters)) {
                    diagnostics.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, method, defaultSignatureMessage(kind));
                    yield null;
                }
                for (Converter other : known) {
                    if (other.kind() == ConverterKind.DEFAULT && other.defaultKind() == kind
                            && other.reach().overlaps(reach)) {
                        diagnostics.report(JvmProblem.CONVERTER_DUPLICATE, method,
                                "there is one @DefaultConverter, " + other.owner().getSimpleName()
                                + "." + other.method().getSimpleName());
                        yield null;
                    }
                }
                yield new Converter(owner, method, ConverterKind.DEFAULT, bridgeName.get(), returned, List.of(),
                        reach, null, new GlueSource.DataTableInput.PickleFlowTable(), defaultConverter.adapter(), kind);
            }
        };
    }

    private static boolean validDefaultSignature(GlueSource.DefaultKind kind,
                                                  List<? extends VariableElement> parameters) {
        if (parameters.size() != 2
                || !ElementAnnotations.isType(parameters.get(1).asType(), "java.lang.reflect.Type")) {
            return false;
        }
        TypeMirror first = parameters.get(0).asType();
        return switch (kind) {
            case ANY -> ElementAnnotations.isType(first, "java.lang.Object");
            case PARAMETER, TABLE_CELL -> ElementAnnotations.isType(first, "java.lang.Object")
                    || ElementAnnotations.isType(first, "java.lang.String");
            case TABLE_ENTRY -> ElementAnnotations.isType(first, "java.lang.Object") || isStringMap(first);
        };
    }

    private static boolean isStringMap(TypeMirror type) {
        if (!(type instanceof DeclaredType declared)
                || !(declared.asElement() instanceof TypeElement element)
                || !element.getQualifiedName().contentEquals("java.util.Map")) {
            return false;
        }
        List<? extends TypeMirror> arguments = declared.getTypeArguments();
        return arguments.isEmpty()
                || (arguments.size() == 2
                && ElementAnnotations.isType(arguments.get(0), "java.lang.String")
                && ElementAnnotations.isType(arguments.get(1), "java.lang.String"));
    }

    private static String defaultSignatureMessage(GlueSource.DefaultKind kind) {
        return switch (kind) {
            case ANY -> "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted";
            case PARAMETER, TABLE_CELL -> "a default parameter/cell transformer takes the value (Object or String) "
                    + "and the java.lang.reflect.Type wanted";
            case TABLE_ENTRY -> "a default table entry transformer takes the entry (Object or Map<String, String>) "
                    + "and the java.lang.reflect.Type wanted";
        };
    }

    private boolean hasDuplicateParameterType(ExecutableElement method,
                                              String placeholder,
                                              Reach reach,
                                              List<Converter> known) {
        for (Converter other : known) {
            if (other.kind() == ConverterKind.PARAMETER_TYPE && other.parameterType() != null
                    && other.parameterType().placeholder().equals(placeholder) && other.reach().overlaps(reach)) {
                diagnostics.report(JvmProblem.CONVERTER_DUPLICATE, method,
                        "parameter type " + placeholder + " is declared twice, also by "
                        + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDataTableType(ExecutableElement method,
                                              TypeMirror targetType,
                                              Reach reach,
                                              List<Converter> known) {
        for (Converter other : known) {
            if (other.kind() == ConverterKind.DATA_TABLE_TYPE && types.isSameType(other.type(), targetType)
                    && other.reach().overlaps(reach)) {
                diagnostics.report(JvmProblem.CONVERTER_DUPLICATE, method,
                        "two @DataTableType methods convert into " + targetType + ", also "
                        + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDocStringType(ExecutableElement method,
                                              TypeMirror targetType,
                                              List<String> contentTypes,
                                              Reach reach,
                                              List<Converter> known) {
        for (Converter other : known) {
            if (other.kind() == ConverterKind.DOC_STRING_TYPE && types.isSameType(other.type(), targetType)
                    && other.reach().overlaps(reach)
                    && (contentTypes.isEmpty() ? other.contentTypes().isEmpty()
                    : other.contentTypes().stream().anyMatch(contentTypes::contains))) {
                diagnostics.report(JvmProblem.CONVERTER_DUPLICATE, method,
                        "two @DocStringType methods convert the same content type into "
                        + targetType + ", also " + other.owner().getSimpleName() + "."
                        + other.method().getSimpleName());
                return true;
            }
        }
        return false;
    }

    /**
     * How a capture of {@code placeholder} becomes the parameter {@code index}, of {@code type}: as it is into a
     * String; through its {@code @ParameterType} method into what that returns; parsed into a built-in type's type;
     * through the default converter into anything else. {@code null} when it cannot.
     */
    @Nullable Conversion captureConversion(String placeholder,
                                           TypeMirror type,
                                           int index,
                                           Map<String, Converter> byPlaceholder,
                                           @Nullable Converter defaultConverter,
                                           List<ParameterTypeSchema> parameterTypes) {
        Converter declared = byPlaceholder.get(placeholder);
        if (declared != null && annotations.sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted(declared);
        }
        if (ElementAnnotations.isType(type, "java.lang.String")) {
            return new Conversion.Raw();
        }
        if (declared == null) {
            String declaredType = parameterTypes.stream()
                    .filter(parameterType -> parameterType.placeholder().equals(placeholder))
                    .map(ParameterTypeSchema::type)
                    .findFirst()
                    .orElse("");
            Map<String, String> parsers = PARSERS.get(declaredType);
            String call = parsers != null ? parsers.get(ElementAnnotations.erased(type)) : null;
            if (call != null) {
                return new Conversion.Parsed(call);
            }
        }
        return defaultConverter != null ? new Conversion.Defaulted(defaultConverter, index) : null;
    }

    @Nullable BlockResolution resolveBlock(ExecutableElement method,
                                           VariableElement last,
                                           String pattern,
                                           List<Converter> converters,
                                           GlueReader.Defaults defaults) {
        TypeMirror type = last.asType();
        boolean isPickleFlowDataTable = ElementAnnotations.isType(type, GlueReader.DATA_TABLE);
        boolean isPickleFlowDocString = ElementAnnotations.isType(type, GlueReader.DOC_STRING);
        GlueSource.TypeAdapter dataTableAdapter = isPickleFlowDataTable ? null : findDataTableAdapter(type);
        GlueSource.TypeAdapter docStringAdapter = isPickleFlowDocString ? null : findDocStringAdapter(type);
        boolean isDataTable = isPickleFlowDataTable || dataTableAdapter != null;
        boolean isDocString = isPickleFlowDocString || docStringAdapter != null;
        boolean transpose = annotations.annotation(last, GlueReader.TRANSPOSE) != null || isTransposed(last);
        Converter tableConverter = converters.stream()
                .filter(converter -> converter.kind() == ConverterKind.DATA_TABLE_TYPE
                        && types.isSameType(converter.type(), type))
                .findFirst()
                .orElse(null);
        List<Converter> docConverters = converters.stream()
                .filter(converter -> converter.kind() == ConverterKind.DOC_STRING_TYPE
                        && types.isSameType(converter.type(), type))
                .toList();
        Converter tableDefault = tableDefault(type, defaults);
        Converter docDefault = defaults.forDocString();
        StepType.Argument argument;
        if (isDataTable) {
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
            if (isDocString) {
                diagnostics.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, method,
                        "@Transpose transposes a DataTable, not a DocString");
            } else if (transpose) {
                diagnostics.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, method,
                        "its last parameter, of type " + type + ", takes a transposed DataTable, "
                        + "which needs a @DataTableType or a @DefaultConverter");
            } else {
                diagnostics.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, method,
                        "its last parameter, of type " + type + ", is no capture of \"" + pattern
                        + "\"; as a table or DocString it needs a @DataTableType, a @DocStringType or a "
                        + "@DefaultConverter, unless it is a DataTable or a DocString");
            }
            return null;
        }
        if (isDataTable) {
            return new BlockResolution(Block.DATA_TABLE,
                    new TableConversion(transpose, tableConverter, null, dataTableAdapter), null);
        }
        if (isDocString) {
            return new BlockResolution(Block.DOC_STRING, null,
                    new DocConversion(true, List.of(), null, docStringAdapter));
        }
        if (transpose) {
            return new BlockResolution(Block.DATA_TABLE,
                    new TableConversion(true, tableConverter, tableDefault, null), null);
        }
        if (tableConverter != null || !docConverters.isEmpty()) {
            TableConversion table = tableConverter != null
                    ? new TableConversion(false, tableConverter, tableDefault, null) : null;
            DocConversion docString = !docConverters.isEmpty()
                    ? new DocConversion(false, docConverters, docDefault, null) : null;
            Block block = table != null && docString != null ? Block.ANY
                    : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            return new BlockResolution(block, table, docString);
        }
        if (docDefault != null) {
            return new BlockResolution(Block.ANY,
                    new TableConversion(false, null, tableDefault, null),
                    new DocConversion(false, List.of(), docDefault, null));
        }
        return new BlockResolution(Block.DATA_TABLE,
                new TableConversion(false, null, tableDefault, null), null);
    }

    private boolean isTransposed(VariableElement parameter) {
        for (GlueSource source : glueSources) {
            if (source.isTransposed(sourceContexts.apply(source), parameter)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Picks the default converter for a DataTable block of {@code type}: a scalar element list and a nested
     * map/list table use the cell role, an entry object uses the entry role. A generic {@code @DefaultConverter}
     * applies when no role-specific converter is visible.
     */
    private static @Nullable Converter tableDefault(TypeMirror type, GlueReader.Defaults defaults) {
        Converter entry = defaults.tableEntry();
        Converter cell = defaults.tableCell();
        if (entry == null && cell == null) {
            return defaults.any();
        }
        if (entry == null) {
            return cell;
        }
        if (cell == null) {
            return entry;
        }
        TypeMirror element = listElementType(type);
        if (element instanceof DeclaredType declared && declared.asElement() instanceof TypeElement elementType) {
            String name = elementType.getQualifiedName().toString();
            if (name.equals("java.util.Map") || name.equals("java.util.List") || name.startsWith("java.lang.")) {
                return cell;
            }
        }
        return entry;
    }

    private static @Nullable TypeMirror listElementType(TypeMirror type) {
        if (!(type instanceof DeclaredType declared)
                || !(declared.asElement() instanceof TypeElement element)) {
            return null;
        }
        String name = element.getQualifiedName().toString();
        if (!name.equals("java.util.List") && !name.equals("java.util.Collection")
                && !name.equals("java.lang.Iterable")) {
            return null;
        }
        List<? extends TypeMirror> arguments = declared.getTypeArguments();
        return arguments.size() == 1 ? arguments.get(0) : null;
    }

    private GlueSource.@Nullable TypeAdapter findDataTableAdapter(TypeMirror type) {
        for (GlueSource source : glueSources) {
            GlueSource.TypeAdapter adapter = source.dataTableAdapter(sourceContexts.apply(source), type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    private GlueSource.@Nullable TypeAdapter findDocStringAdapter(TypeMirror type) {
        for (GlueSource source : glueSources) {
            GlueSource.TypeAdapter adapter = source.docStringAdapter(sourceContexts.apply(source), type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    static String describe(String placeholder) {
        return placeholder.isEmpty() ? "a regular expression group (a String)" : placeholder;
    }
}
