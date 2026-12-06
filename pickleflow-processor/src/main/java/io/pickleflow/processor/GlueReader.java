package io.pickleflow.processor;

import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Messager;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads the step definitions of a compilation's sources: methods annotated with {@code @Step}, {@code @Given},
 * {@code @When}, {@code @Then}, or another annotation composing {@code @Step}, whose {@code @AliasFor} attributes
 * override the {@code @Step} attributes they name when given another value than their default.
 */
final class GlueReader {

    static final String STEP = "io.pickleflow.glue.annotation.api.Step";
    static final String ALIAS_FOR = "io.pickleflow.annotation.api.AliasFor";
    static final String DATA_TABLE = "io.pickleflow.gherkin.model.DataTable";
    static final String DOC_STRING = "io.pickleflow.gherkin.model.DocString";

    /** How a captured value becomes a step method's argument. */
    enum Conversion {
        /** The value as it is. */
        STRING(null),
        INT("Integer.parseInt"),
        INTEGER("Integer.valueOf"),
        BYTE("Byte.parseByte"),
        BYTE_OBJECT("Byte.valueOf"),
        SHORT("Short.parseShort"),
        SHORT_OBJECT("Short.valueOf"),
        LONG("Long.parseLong"),
        LONG_OBJECT("Long.valueOf"),
        FLOAT("Float.parseFloat"),
        FLOAT_OBJECT("Float.valueOf"),
        DOUBLE("Double.parseDouble"),
        DOUBLE_OBJECT("Double.valueOf"),
        BIG_INTEGER("new java.math.BigInteger"),
        BIG_DECIMAL("new java.math.BigDecimal");

        private final @Nullable String call;

        Conversion(@Nullable String call) {
            this.call = call;
        }

        /**
         * @param value an expression of a {@link String}
         * @return an expression of the converted value
         */
        String apply(String value) {
            return call == null ? value : call + "(" + value + ")";
        }
    }

    /** What the step method takes after its captures. */
    enum Block { NONE, DATA_TABLE, DOC_STRING }

    /**
     * A step definition: one binding of a glue method, as the vocabulary and the generated code see it.
     *
     * @param owner        the glue class
     * @param method       the step method
     * @param stepType     the step definition, its id unique in the compilation
     * @param conversions  how each capture becomes its argument, in order
     * @param block        what the method takes after its captures
     * @param bridgeMethod the name of the bridge method calling it
     */
    record GlueStep(TypeElement owner, ExecutableElement method, StepType stepType, List<Conversion> conversions,
                    Block block, String bridgeMethod) {

        boolean isStatic() {
            return method.getModifiers().contains(Modifier.STATIC);
        }
    }

    private static final Map<String, Map<String, Conversion>> BY_PARAMETER_TYPE = Map.of(
            "int", Map.of("int", Conversion.INT, "java.lang.Integer", Conversion.INTEGER),
            "byte", Map.of("byte", Conversion.BYTE, "java.lang.Byte", Conversion.BYTE_OBJECT),
            "short", Map.of("short", Conversion.SHORT, "java.lang.Short", Conversion.SHORT_OBJECT),
            "long", Map.of("long", Conversion.LONG, "java.lang.Long", Conversion.LONG_OBJECT),
            "float", Map.of("float", Conversion.FLOAT, "java.lang.Float", Conversion.FLOAT_OBJECT),
            "double", Map.of("double", Conversion.DOUBLE, "java.lang.Double", Conversion.DOUBLE_OBJECT),
            "BigInteger", Map.of("java.math.BigInteger", Conversion.BIG_INTEGER),
            "BigDecimal", Map.of("java.math.BigDecimal", Conversion.BIG_DECIMAL));

    private final Elements elements;
    private final Messager messager;
    private final List<ParameterTypeSchema> parameterTypes;
    private final Map<String, Boolean> carriers = new HashMap<>();
    private boolean failed;

    GlueReader(Elements elements, Messager messager, List<ParameterTypeSchema> parameterTypes) {
        this.elements = elements;
        this.messager = messager;
        this.parameterTypes = parameterTypes;
    }

    /**
     * @return whether a step definition had an error, reported on its method
     */
    boolean failed() {
        return failed;
    }

    /**
     * @param round the round whose sources are read
     * @return the step definitions, ordered by their glue class's name, then as declared
     */
    List<GlueStep> read(RoundEnvironment round) {
        List<TypeElement> types = new ArrayList<>();
        for (Element root : round.getRootElements()) {
            collectTypes(root, types);
        }
        types.sort(Comparator.comparing(type -> type.getQualifiedName().toString()));
        List<GlueStep> steps = new ArrayList<>();
        for (TypeElement type : types) {
            Map<String, Integer> names = new HashMap<>();
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                List<Map<String, Object>> bindings = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    collect(annotation, bindings);
                }
                if (bindings.isEmpty() || !accessible(type, method)) {
                    continue;
                }
                for (Map<String, Object> binding : bindings) {
                    String name = method.getSimpleName().toString();
                    int index = names.merge(name, 1, Integer::sum) - 1;
                    GlueStep step = step(type, method, binding, name + "_" + index);
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }
        }
        return steps;
    }

    private static void collectTypes(Element element, List<TypeElement> types) {
        if (element instanceof TypeElement type) {
            types.add(type);
            for (Element enclosed : type.getEnclosedElements()) {
                collectTypes(enclosed, types);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // @Step, composed or listed
    // ------------------------------------------------------------------------------------------------

    /** Adds the {@code @Step} attributes {@code annotation} gives, directly, composed, or as a list of them. */
    private void collect(AnnotationMirror annotation, List<Map<String, Object>> bindings) {
        TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
        if (type.getQualifiedName().contentEquals(STEP)) {
            bindings.add(values(annotation));
        } else if (isCarrier(type)) {
            Map<String, Object> step = stepOf(type, new HashSet<>());
            if (step != null) {
                Map<String, Object> merged = new LinkedHashMap<>(step);
                applyAliases(type, annotation, merged);
                bindings.add(merged);
            }
        } else if (value(annotation, "value") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof AnnotationValue nested && nested.getValue() instanceof AnnotationMirror mirror) {
                    TypeElement nestedType = (TypeElement) mirror.getAnnotationType().asElement();
                    if (nestedType.getQualifiedName().contentEquals(STEP) || isCarrier(nestedType)) {
                        collect(mirror, bindings);
                    }
                }
            }
        }
    }

    /** Whether {@code type} composes {@code @Step}: carries it, or an annotation that does. */
    private boolean isCarrier(TypeElement type) {
        String name = type.getQualifiedName().toString();
        Boolean known = carriers.get(name);
        if (known != null) {
            return known;
        }
        carriers.put(name, false); // a cycle composes nothing
        boolean carrier = false;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement annotationType = (TypeElement) annotation.getAnnotationType().asElement();
            if (annotationType.getQualifiedName().contentEquals(STEP)
                    || (!isBuiltIn(annotationType) && isCarrier(annotationType))) {
                carrier = true;
                break;
            }
        }
        carriers.put(name, carrier);
        return carrier;
    }

    /** The {@code @Step} attributes {@code type} stands for: its own {@code @Step}'s, or its nearest carrier's. */
    private @Nullable Map<String, Object> stepOf(TypeElement type, Set<String> visiting) {
        if (!visiting.add(type.getQualifiedName().toString())) {
            return null;
        }
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            if (((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName().contentEquals(STEP)) {
                return values(annotation);
            }
        }
        Map<String, Object> nearest = null;
        int nearestDepth = Integer.MAX_VALUE;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement carrier = (TypeElement) annotation.getAnnotationType().asElement();
            if (isBuiltIn(carrier) || !isCarrier(carrier)) {
                continue;
            }
            int depth = depth(carrier, new HashSet<>());
            if (depth < nearestDepth) {
                Map<String, Object> inherited = stepOf(carrier, new HashSet<>(visiting));
                if (inherited != null) {
                    Map<String, Object> merged = new LinkedHashMap<>(inherited);
                    applyAliases(carrier, annotation, merged);
                    nearest = merged;
                    nearestDepth = depth;
                }
            }
        }
        return nearest;
    }

    /** Annotation hops from {@code type} to a {@code @Step}. */
    private int depth(TypeElement type, Set<String> visiting) {
        if (!visiting.add(type.getQualifiedName().toString())) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement carrier = (TypeElement) annotation.getAnnotationType().asElement();
            if (carrier.getQualifiedName().contentEquals(STEP)) {
                return 0;
            }
            if (!isBuiltIn(carrier) && isCarrier(carrier)) {
                int below = depth(carrier, visiting);
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    /**
     * Puts into {@code step} each attribute of {@code type} that is an {@code @AliasFor} of a {@code @Step} attribute
     * and that {@code usage} gives a value other than its default.
     */
    private void applyAliases(TypeElement type, AnnotationMirror usage, Map<String, Object> step) {
        Map<String, Object> given = new HashMap<>();
        usage.getElementValues().forEach((method, value) ->
                given.put(method.getSimpleName().toString(), plain(value)));
        for (ExecutableElement attribute : ElementFilter.methodsIn(type.getEnclosedElements())) {
            AnnotationMirror alias = annotation(attribute, ALIAS_FOR);
            String name = attribute.getSimpleName().toString();
            if (alias == null || !given.containsKey(name)) {
                continue;
            }
            Object target = value(alias, "annotation");
            if (!(target instanceof TypeMirror targetType) || !targetType.toString().equals(STEP)) {
                continue;
            }
            Object targetAttribute = value(alias, "attribute");
            String targetName = targetAttribute instanceof String text && !text.isEmpty() ? text : name;
            AnnotationValue defaultValue = attribute.getDefaultValue();
            Object value = given.get(name);
            if (defaultValue == null || !Objects.equals(value, plain(defaultValue))) {
                step.put(targetName, value);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // One step definition
    // ------------------------------------------------------------------------------------------------

    private @Nullable GlueStep step(TypeElement owner, ExecutableElement method, Map<String, Object> binding,
                                    String bridgeMethod) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        if (pattern.isEmpty()) {
            return error(method, "a step definition needs a pattern");
        }
        StepType.Kind kind = enumValue(StepType.Kind.class, binding.get("kind"), StepType.Kind.ANY);
        StepType.PatternKind patternKind =
                enumValue(StepType.PatternKind.class, binding.get("patternKind"), StepType.PatternKind.EXPRESSION);
        List<String> captures;
        try {
            captures = StepMatcher.captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""), parameterTypes);
        } catch (IllegalArgumentException e) {
            return error(method, "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage());
        }
        List<? extends VariableElement> parameters = method.getParameters();
        Block block;
        if (parameters.size() == captures.size()) {
            block = Block.NONE;
        } else if (parameters.size() == captures.size() + 1) {
            String last = erased(parameters.get(parameters.size() - 1).asType());
            if (last.equals(DATA_TABLE)) {
                block = Block.DATA_TABLE;
            } else if (last.equals(DOC_STRING)) {
                block = Block.DOC_STRING;
            } else {
                return error(method, "its last parameter, of type " + last + ", is no capture of \"" + pattern
                        + "\"; as a table or DocString it must be a DataTable or a DocString");
            }
        } else {
            return error(method, "it takes " + parameters.size() + " parameters, but \"" + pattern + "\" captures "
                    + captures.size());
        }
        List<Conversion> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(parameters.size());
        for (int i = 0; i < captures.size(); i++) {
            VariableElement parameter = parameters.get(i);
            Conversion conversion = conversion(captures.get(i), parameter.asType());
            if (conversion == null) {
                return error(method, "parameter '" + parameter.getSimpleName() + "' is " + parameter.asType()
                        + ", which " + describe(captures.get(i)) + " cannot become");
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(parameter.getSimpleName().toString(),
                    simpleType(parameter.asType())));
        }
        if (block != Block.NONE) {
            VariableElement last = parameters.get(parameters.size() - 1);
            stepParameters.add(StepType.Parameter.of(last.getSimpleName().toString(), simpleType(last.asType())));
        }
        String deprecated = binding.get("deprecated") instanceof String text ? text : "";
        if (deprecated.isEmpty() && elements.isDeprecated(method)) {
            deprecated = "Deprecated";
        }
        String description = binding.get("description") instanceof String text ? text : "";
        StepType.Argument argument = switch (block) {
            case NONE -> StepType.Argument.NONE;
            case DATA_TABLE -> StepType.Argument.DATA_TABLE;
            case DOC_STRING -> StepType.Argument.DOC_STRING;
        };
        String id = elements.getBinaryName(owner) + "#" + bridgeMethod;
        try {
            StepType stepType = new StepType(id, kind, pattern, patternKind, stepParameters, argument, description,
                    deprecated);
            return new GlueStep(owner, method, stepType, List.copyOf(conversions), block, bridgeMethod);
        } catch (IllegalArgumentException e) {
            return error(method, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** The conversion of a capture of {@code placeholder} into {@code type}, or {@code null} when there is none. */
    private @Nullable Conversion conversion(String placeholder, TypeMirror type) {
        String name = erased(type);
        if (name.equals("java.lang.String")) {
            return Conversion.STRING;
        }
        String declared = parameterTypes.stream()
                .filter(parameterType -> parameterType.placeholder().equals(placeholder))
                .map(ParameterTypeSchema::type)
                .findFirst()
                .orElse("");
        Map<String, Conversion> byType = BY_PARAMETER_TYPE.get(declared);
        return byType != null ? byType.get(name) : null;
    }

    private static String describe(String placeholder) {
        return placeholder.isEmpty() ? "a regular expression group (a String)" : placeholder;
    }

    /** Glue the generated code can call: not private, and for an instance method a class a framework constructs. */
    private boolean accessible(TypeElement owner, ExecutableElement method) {
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error(method, "a step method cannot be private");
            return false;
        }
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            if (type.getModifiers().contains(Modifier.PRIVATE)) {
                error(method, "its class " + type.getSimpleName() + " cannot be private");
                return false;
            }
        }
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            boolean inner = owner.getNestingKind() != NestingKind.TOP_LEVEL
                    && !owner.getModifiers().contains(Modifier.STATIC);
            if (owner.getKind() != ElementKind.CLASS || owner.getModifiers().contains(Modifier.ABSTRACT) || inner) {
                error(method, "an instance step method must be in a concrete top-level or static nested class");
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------
    // Annotation values
    // ------------------------------------------------------------------------------------------------

    private Map<String, Object> values(AnnotationMirror annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        elements.getElementValuesWithDefaults(annotation).forEach((method, value) ->
                values.put(method.getSimpleName().toString(), plain(value)));
        return values;
    }

    private @Nullable Object value(AnnotationMirror annotation, String name) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(annotation).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) {
                return name.equals("value") && entry.getValue().getValue() instanceof List<?> list
                        ? list : plain(entry.getValue());
            }
        }
        return null;
    }

    /** A value as plain data: an enum constant as its name, a class as its name, an array as a list. */
    private static Object plain(AnnotationValue value) {
        Object raw = value.getValue();
        if (raw instanceof VariableElement constant) {
            return constant.getSimpleName().toString();
        }
        if (raw instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(item instanceof AnnotationValue nested ? plain(nested) : item);
            }
            return items;
        }
        return raw;
    }

    private static @Nullable AnnotationMirror annotation(Element element, String type) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            if (((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName().contentEquals(type)) {
                return annotation;
            }
        }
        return null;
    }

    private static boolean isBuiltIn(TypeElement type) {
        String name = type.getQualifiedName().toString();
        return name.startsWith("java.lang.annotation.") || name.equals("java.lang.Deprecated")
                || name.equals("java.lang.FunctionalInterface") || name.equals("java.lang.SafeVarargs");
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, @Nullable Object value, E fallback) {
        if (value instanceof String name) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(name)) {
                    return constant;
                }
            }
        }
        return fallback;
    }

    /** A type's name without its type arguments, such as {@code java.util.List} or {@code int}. */
    private static String erased(TypeMirror type) {
        String name = type.toString();
        int arguments = name.indexOf('<');
        return arguments < 0 ? name : name.substring(0, arguments);
    }

    private static String simpleType(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return type.toString();
        }
        String name = erased(type);
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private @Nullable GlueStep error(Element element, String message) {
        failed = true;
        messager.printMessage(Diagnostic.Kind.ERROR, "PickleFlow: " + message, element);
        return null;
    }
}
