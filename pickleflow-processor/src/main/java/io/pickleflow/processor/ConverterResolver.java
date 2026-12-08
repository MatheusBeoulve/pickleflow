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
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    ConverterResolver(Types types, ElementAnnotations annotations, ElementAnnotations.Diagnostics diagnostics) {
        this.types = types;
        this.annotations = annotations;
        this.diagnostics = diagnostics;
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
            diagnostics.report(method, "a method converts one way: it cannot be more than one of @ParameterType, "
                    + "@DataTableType, @DocStringType and @DefaultConverter");
            return null;
        }
        if (!ElementAnnotations.callable(owner, method, "converter", diagnostics)) {
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            diagnostics.report(method, "a converter returns what it converts into");
            return null;
        }
        Reach reach = annotations.reach(owner);
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameterType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.String")) {
                diagnostics.report(method, "a @ParameterType method takes the captured value, a String");
                return null;
            }
            Map<String, Object> values = annotations.values(parameterType);
            String placeholder = values.get("value") instanceof String text ? text : "";
            for (Converter other : known) {
                if (other.kind() == ConverterKind.PARAMETER_TYPE && other.parameterType() != null
                        && other.parameterType().placeholder().equals(placeholder) && other.reach().overlaps(reach)) {
                    diagnostics.report(method, "parameter type " + placeholder + " is declared twice, also by "
                            + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                    return null;
                }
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
                diagnostics.report(method, String.valueOf(e.getMessage()));
                return null;
            }
            return new Converter(owner, method, ConverterKind.PARAMETER_TYPE, bridgeName.get(), returned,
                    List.of(), reach, schema);
        }
        if (dataTableType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), GlueReader.DATA_TABLE)) {
                diagnostics.report(method, "a @DataTableType method takes the DataTable");
                return null;
            }
            for (Converter other : known) {
                if (other.kind() == ConverterKind.DATA_TABLE_TYPE && types.isSameType(other.type(), returned)
                        && other.reach().overlaps(reach)) {
                    diagnostics.report(method, "two @DataTableType methods convert into " + returned + ", also "
                            + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                    return null;
                }
            }
            return new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE, bridgeName.get(), returned,
                    List.of(), reach, null);
        }
        if (docStringType != null) {
            if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.String")) {
                diagnostics.report(method, "a @DocStringType method takes the DocString's body, a String");
                return null;
            }
            List<String> contentTypes = new ArrayList<>();
            for (String contentType : ElementAnnotations.strings(annotations.values(docStringType).get("value"))) {
                String normalized = contentType.strip().toLowerCase(Locale.ROOT);
                if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                    contentTypes.add(normalized);
                }
            }
            for (Converter other : known) {
                if (other.kind() == ConverterKind.DOC_STRING_TYPE && types.isSameType(other.type(), returned)
                        && other.reach().overlaps(reach)
                        && (contentTypes.isEmpty() ? other.contentTypes().isEmpty()
                        : other.contentTypes().stream().anyMatch(contentTypes::contains))) {
                    diagnostics.report(method, "two @DocStringType methods convert the same content type into "
                            + returned + ", also " + other.owner().getSimpleName() + "."
                            + other.method().getSimpleName());
                    return null;
                }
            }
            return new Converter(owner, method, ConverterKind.DOC_STRING_TYPE, bridgeName.get(), returned,
                    List.copyOf(contentTypes), reach, null);
        }
        if (parameters.size() != 2 || !ElementAnnotations.isType(parameters.get(0).asType(), "java.lang.Object")
                || !ElementAnnotations.isType(parameters.get(1).asType(), "java.lang.reflect.Type")) {
            diagnostics.report(method, "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        for (Converter other : known) {
            if (other.kind() == ConverterKind.DEFAULT && other.reach().overlaps(reach)) {
                diagnostics.report(method, "there is one @DefaultConverter, " + other.owner().getSimpleName() + "."
                        + other.method().getSimpleName());
                return null;
            }
        }
        return new Converter(owner, method, ConverterKind.DEFAULT, bridgeName.get(), returned, List.of(),
                reach, null);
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
        if (ElementAnnotations.isType(type, "java.lang.String")) {
            return new Conversion.Raw();
        }
        Converter declared = byPlaceholder.get(placeholder);
        if (declared != null && annotations.sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted(declared);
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
                                           @Nullable Converter defaultConverter) {
        TypeMirror type = last.asType();
        boolean isDataTable = ElementAnnotations.isType(type, GlueReader.DATA_TABLE);
        boolean isDocString = ElementAnnotations.isType(type, GlueReader.DOC_STRING);
        boolean transpose = annotations.annotation(last, GlueReader.TRANSPOSE) != null;
        Converter tableConverter = converters.stream()
                .filter(converter -> converter.kind() == ConverterKind.DATA_TABLE_TYPE
                        && types.isSameType(converter.type(), type))
                .findFirst()
                .orElse(null);
        List<Converter> docConverters = converters.stream()
                .filter(converter -> converter.kind() == ConverterKind.DOC_STRING_TYPE
                        && types.isSameType(converter.type(), type))
                .toList();
        StepType.Argument argument = StepType.Argument.resolve(isDataTable, isDocString, transpose,
                tableConverter != null, !docConverters.isEmpty(), defaultConverter != null);
        if (argument == null) {
            if (isDocString && transpose) {
                diagnostics.report(method, "@Transpose transposes a DataTable, not a DocString");
            } else if (transpose) {
                diagnostics.report(method, "its last parameter, of type " + type + ", takes a transposed DataTable, "
                        + "which needs a @DataTableType or a @DefaultConverter");
            } else {
                diagnostics.report(method, "its last parameter, of type " + type + ", is no capture of \"" + pattern
                        + "\"; as a table or DocString it needs a @DataTableType, a @DocStringType or a "
                        + "@DefaultConverter, unless it is a DataTable or a DocString");
            }
            return null;
        }
        if (isDataTable) {
            return new BlockResolution(Block.DATA_TABLE, new TableConversion(transpose, null, null), null);
        }
        if (isDocString) {
            return new BlockResolution(Block.DOC_STRING, null, new DocConversion(true, List.of(), null));
        }
        if (transpose) {
            return new BlockResolution(Block.DATA_TABLE,
                    new TableConversion(true, tableConverter, defaultConverter), null);
        }
        if (tableConverter != null || !docConverters.isEmpty()) {
            TableConversion table = tableConverter != null
                    ? new TableConversion(false, tableConverter, defaultConverter) : null;
            DocConversion docString = !docConverters.isEmpty()
                    ? new DocConversion(false, docConverters, defaultConverter) : null;
            Block block = table != null && docString != null ? Block.ANY
                    : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            return new BlockResolution(block, table, docString);
        }
        return new BlockResolution(Block.ANY,
                new TableConversion(false, null, defaultConverter),
                new DocConversion(false, List.of(), defaultConverter));
    }

    static String describe(String placeholder) {
        return placeholder.isEmpty() ? "a regular expression group (a String)" : placeholder;
    }
}
