package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/** How a step's capture becomes the value of its parameter. */
final class CaptureConversions {

    // An integer capture also widens to float and double, as reflection widens the Integer Cucumber passes to a
    // float or double parameter: never to Float or Double, which reflection does not convert to.
    private static final Map<String, String> INTEGERS = Map.ofEntries(
            Map.entry("byte", "Byte.parseByte"),
            Map.entry("java.lang.Byte", "Byte.valueOf"),
            Map.entry("short", "Short.parseShort"),
            Map.entry("java.lang.Short", "Short.valueOf"),
            Map.entry("int", "Integer.parseInt"),
            Map.entry("java.lang.Integer", "Integer.valueOf"),
            Map.entry("long", "Long.parseLong"),
            Map.entry("java.lang.Long", "Long.valueOf"),
            Map.entry("float", "Float.parseFloat"),
            Map.entry("double", "Double.parseDouble"),
            Map.entry("java.math.BigInteger", "new java.math.BigInteger"));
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
    /** By the type a built-in parameter type declares, the call parsing its capture into each type it fits. */
    private static final Map<String, Map<String, String>> PARSERS = Map.of(
            "byte", INTEGERS,
            "short", Map.of(
                    "short", "Short.parseShort", "java.lang.Short", "Short.valueOf",
                    "int", "Integer.parseInt", "java.lang.Integer", "Integer.valueOf",
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "float", "Float.parseFloat", "double", "Double.parseDouble",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "int", Map.of(
                    "int", "Integer.parseInt", "java.lang.Integer", "Integer.valueOf",
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "float", "Float.parseFloat", "double", "Double.parseDouble",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "long", Map.of(
                    "long", "Long.parseLong", "java.lang.Long", "Long.valueOf",
                    "float", "Float.parseFloat", "double", "Double.parseDouble",
                    "java.math.BigInteger", "new java.math.BigInteger"),
            "BigInteger", Map.of("java.math.BigInteger", "new java.math.BigInteger"),
            "float", FLOATS,
            "double", Map.of(
                    "double", "Double.parseDouble", "java.lang.Double", "Double.valueOf",
                    "java.math.BigDecimal", "new java.math.BigDecimal"),
            "BigDecimal", Map.of("java.math.BigDecimal", "new java.math.BigDecimal"),
            "any", SCALARS,
            "", SCALARS);

    private CaptureConversions() {}

    /**
     * How the capture of {@code placeholder} becomes a parameter of {@code type}: by the parameter type declared for
     * it, as the String it is, by a default converter of step captures when it is anonymous, parsed when a built-in
     * type's value fits, else by the default converter.
     *
     * @return how, or {@code null} when it cannot
     */
    static <C, M> @Nullable Conversion<C, M> of(String placeholder, JvmType type, int index,
                                                VisibleConverters<C, M> visible) {
        Converter<C, M> declared = visible.byPlaceholder().get(placeholder);
        if (declared != null && JvmTypes.sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted<>(declared);
        }
        String declaredType = visible.parameterTypes().stream()
                .filter(pt -> pt.placeholder().equals(placeholder))
                .map(ParameterTypeSchema::type)
                .findFirst()
                .orElse("");
        boolean anonymous = isAnonymous(placeholder, declaredType);
        Converter<C, M> captureDefault = visible.defaults().parameter();
        if (declared == null && anonymous && captureDefault != null) {
            // as Cucumber's default parameter transformer takes an anonymous capture before any built-in conversion,
            // a String's too
            return new Conversion.Defaulted<>(captureDefault, index);
        }
        if (JvmTypes.is(type, "java.lang.String")) {
            return new Conversion.Raw<>();
        }
        if (declared == null) {
            Map<String, String> parsers = PARSERS.get(declaredType);
            String call = parsers != null ? parsers.get(JvmTypes.erased(type)) : null;
            if (call != null) {
                return new Conversion.Parsed<>(call);
            }
        }
        Converter<C, M> fallback = visible.defaults().forCapture(anonymous);
        return fallback != null ? new Conversion.Defaulted<>(fallback, index) : null;
    }

    /**
     * Whether a capture is anonymous: a regular expression's group, or the anonymous parameter type's, which declares
     * no type of its own.
     */
    static boolean isAnonymous(String placeholder, String declaredType) {
        return placeholder.isEmpty() || declaredType.equals(ParameterTypeSchema.ANY);
    }
}
