package io.pickleflow.processor.cucumber;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.pickleflow.processor.api.GlueSource;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * {@link GlueSource} recognizing {@code io.cucumber.java} step definitions (including localized annotations marked
 * with {@code @StepDefinitionAnnotation}), lifecycle hooks ({@code @Before}, {@code @After}, {@code @BeforeAll},
 * {@code @AfterAll}), parameter/table/DocString converters, {@code @Transpose}, and Cucumber's {@code DataTable} and
 * {@code DocString} types.
 *
 * @since 0.1.0
 */
@ServiceProvider(GlueSource.class)
public final class CucumberGlueSource implements GlueSource {

    /** The owner of the codes this source reports problems with. */
    static final String OWNER = "cucumber";
    private static final String EXPRESSION_UNSUPPORTED = "EXPRESSION_UNSUPPORTED";
    private static final String HOOK_SIGNATURE_INVALID = "HOOK_SIGNATURE_INVALID";
    private static final String CONVERTER_SIGNATURE_INVALID = "CONVERTER_SIGNATURE_INVALID";
    private static final String CONVERTER_RETURNS_NOTHING = "CONVERTER_RETURNS_NOTHING";
    private static final String PARAMETER_TYPE_INVALID = "PARAMETER_TYPE_INVALID";
    private static final CodeCatalog CODES = new CodeCatalog(OWNER, List.of(
            new CodeCatalog.Code(EXPRESSION_UNSUPPORTED, DiagnosticReport.Severity.ERROR,
                    "A Cucumber step pattern using Cucumber Expression syntax PickleFlow step expressions lack", "",
                    List.of(new CodeCatalog.Argument("pattern", false, "the step pattern"))),
            new CodeCatalog.Code(HOOK_SIGNATURE_INVALID, DiagnosticReport.Severity.ERROR,
                    "A Cucumber hook method whose modifiers or parameters its annotation does not allow", "",
                    List.of(new CodeCatalog.Argument("annotation", false, "the hook annotation, such as @Before"))),
            new CodeCatalog.Code(CONVERTER_SIGNATURE_INVALID, DiagnosticReport.Severity.ERROR,
                    "A Cucumber converter or transformer method taking what its annotation does not convert from",
                    "", List.of()),
            new CodeCatalog.Code(CONVERTER_RETURNS_NOTHING, DiagnosticReport.Severity.ERROR,
                    "A Cucumber converter method returning void, so converting into nothing", "", List.of()),
            new CodeCatalog.Code(PARAMETER_TYPE_INVALID, DiagnosticReport.Severity.ERROR,
                    "A Cucumber @ParameterType whose regular expressions cannot capture what the method takes", "",
                    List.of(new CodeCatalog.Argument("regexp", false, "the regular expression, when one is at fault")))));

    private static final String STEP_DEFINITION_ANNOTATION = "io.cucumber.java.StepDefinitionAnnotation";
    private static final String STEP_DEFINITION_ANNOTATIONS = "io.cucumber.java.StepDefinitionAnnotations";
    private static final String BEFORE = "io.cucumber.java.Before";
    private static final String AFTER = "io.cucumber.java.After";
    private static final String BEFORE_ALL = "io.cucumber.java.BeforeAll";
    private static final String AFTER_ALL = "io.cucumber.java.AfterAll";
    private static final String PARAMETER_TYPE = "io.cucumber.java.ParameterType";
    private static final String DATA_TABLE_TYPE = "io.cucumber.java.DataTableType";
    private static final String DOC_STRING_TYPE = "io.cucumber.java.DocStringType";
    private static final String DEFAULT_PARAMETER_TRANSFORMER = "io.cucumber.java.DefaultParameterTransformer";
    private static final String DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER =
            "io.cucumber.java.DefaultDataTableEntryTransformer";
    private static final String DEFAULT_DATA_TABLE_CELL_TRANSFORMER =
            "io.cucumber.java.DefaultDataTableCellTransformer";
    private static final String TRANSPOSE = "io.cucumber.java.Transpose";

    private static final String SCENARIO = "io.cucumber.java.Scenario";
    private static final String CUCUMBER_DATA_TABLE = "io.cucumber.datatable.DataTable";
    private static final String CUCUMBER_DOC_STRING = "io.cucumber.docstring.DocString";
    private static final String PICKLEFLOW_DATA_TABLE = "io.pickleflow.gherkin.model.DataTable";

    private static final String ADAPTERS_CLASS = CucumberAdapters.class.getName();
    private static final TypeAdapter DATA_TABLE_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDataTable");
    private static final TypeAdapter DOC_STRING_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDocString");
    private static final TypeAdapter STRING_MAP_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toStringMap");
    private static final TypeAdapter STRING_LIST_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toStringList");
    private static final TypeAdapter STRING_MAP_LIST_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "toListOfStringMaps");
    private static final TypeAdapter STRING_LIST_LIST_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "toListOfStringLists");
    private static final TypeAdapter DEFAULT_CONVERTER_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "convertDefault");
    private static final TypeAdapter DEFAULT_STRING_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultString");
    private static final TypeAdapter DEFAULT_ENTRY_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultEntry");
    private static final TypeAdapter DEFAULT_CELL_OBJECT_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultCell");
    private static final TypeAdapter DEFAULT_CELL_STRING_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultCellString");

    /** Creates a new {@link CucumberGlueSource} for {@link java.util.ServiceLoader}. */
    public CucumberGlueSource() {}

    @Override
    public CodeCatalog problemCodes() {
        return CODES;
    }

    @Override
    public Contribution read(Context context, TypeElement owner, ExecutableElement method) {
        List<StepDeclaration> steps = new ArrayList<>();
        List<HookDeclaration> hooks = new ArrayList<>();
        List<ConverterDeclaration> converters = new ArrayList<>();

        for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
            collectSteps(context, method, annotation, steps);
            collectHooks(context, method, annotation, hooks);
            collectConverters(context, method, annotation, converters);
        }

        if (steps.isEmpty() && hooks.isEmpty() && converters.isEmpty()) {
            return Contribution.EMPTY;
        }
        return new Contribution(steps, hooks, converters);
    }

    @Override
    public boolean declaresGlue(Context context, ExecutableElement method) {
        for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
            TypeElement type = annotationType(annotation);
            if (type == null) {
                continue;
            }
            if (isStepAnnotation(context, type)
                    || hasAnnotation(context, type, STEP_DEFINITION_ANNOTATIONS)
                    || isAny(context, type, BEFORE, AFTER, BEFORE_ALL, AFTER_ALL,
                    PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE,
                    DEFAULT_PARAMETER_TRANSFORMER, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER,
                    DEFAULT_DATA_TABLE_CELL_TRANSFORMER)
                    || !repeated(context, annotation, BEFORE).isEmpty()
                    || !repeated(context, annotation, AFTER).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isTransposed(Context context, VariableElement parameter) {
        for (AnnotationMirror annotation : parameter.getAnnotationMirrors()) {
            TypeElement type = annotationType(annotation);
            if (type != null && isTypeName(context.elements(), type, TRANSPOSE)) {
                Object value = values(context.elements(), annotation).get("value");
                return !(value instanceof Boolean flag) || flag;
            }
        }
        return false;
    }

    @Override
    public @Nullable TypeAdapter dataTableAdapter(Context context, TypeMirror parameterType) {
        if (erased(parameterType).equals(CUCUMBER_DATA_TABLE)) {
            return DATA_TABLE_ADAPTER;
        }
        if (isStringMap(parameterType)) {
            return STRING_MAP_ADAPTER;
        }
        if (isListOfString(parameterType)) {
            return STRING_LIST_ADAPTER;
        }
        if (isListOfStringMap(parameterType)) {
            return STRING_MAP_LIST_ADAPTER;
        }
        if (isListOfStringList(parameterType)) {
            return STRING_LIST_LIST_ADAPTER;
        }
        return null;
    }

    private static boolean isStringMap(TypeMirror type) {
        if (!erased(type).equals("java.util.Map") || !(type instanceof DeclaredType declared)) {
            return false;
        }
        List<? extends TypeMirror> arguments = declared.getTypeArguments();
        return arguments.size() == 2
                && erased(arguments.get(0)).equals("java.lang.String")
                && erased(arguments.get(1)).equals("java.lang.String");
    }

    private static boolean isListOfString(TypeMirror type) {
        TypeMirror element = listElement(type);
        return element != null && erased(element).equals("java.lang.String");
    }

    private static boolean isListOfStringMap(TypeMirror type) {
        TypeMirror element = listElement(type);
        return element != null && isStringMap(element);
    }

    private static boolean isListOfStringList(TypeMirror type) {
        TypeMirror element = listElement(type);
        if (!(element instanceof DeclaredType declared) || !erased(declared).equals("java.util.List")) {
            return false;
        }
        List<? extends TypeMirror> arguments = declared.getTypeArguments();
        return arguments.size() == 1 && erased(arguments.get(0)).equals("java.lang.String");
    }

    private static @Nullable TypeMirror listElement(TypeMirror type) {
        if (!erased(type).equals("java.util.List") || !(type instanceof DeclaredType declared)) {
            return null;
        }
        List<? extends TypeMirror> arguments = declared.getTypeArguments();
        return arguments.size() == 1 ? arguments.get(0) : null;
    }

    @Override
    public @Nullable TypeAdapter docStringAdapter(Context context, TypeMirror parameterType) {
        return erased(parameterType).equals(CUCUMBER_DOC_STRING) ? DOC_STRING_ADAPTER : null;
    }

    private static void collectSteps(Context context, ExecutableElement method, AnnotationMirror annotation,
                                     List<StepDeclaration> steps) {
        TypeElement type = annotationType(annotation);
        if (type == null) {
            return;
        }
        if (isStepAnnotation(context, type)) {
            steps.add(readStep(context, method, annotation));
            return;
        }
        if (hasAnnotation(context, type, STEP_DEFINITION_ANNOTATIONS)) {
            for (AnnotationMirror nested : nestedAnnotations(context.elements(), annotation)) {
                TypeElement nestedType = annotationType(nested);
                if (nestedType != null && isStepAnnotation(context, nestedType)) {
                    steps.add(readStep(context, method, nested));
                }
            }
        }
    }

    private static StepDeclaration readStep(Context context, ExecutableElement method, AnnotationMirror annotation) {
        Object raw = values(context.elements(), annotation).get("value");
        String pattern = raw instanceof String text ? text.strip() : "";
        if (isSlashRegex(pattern)) {
            return new StepDeclaration(StepType.Kind.ANY, pattern.substring(1, pattern.length() - 1),
                    StepType.PatternKind.REGEX, "", "");
        }
        if (isRegex(pattern)) {
            return new StepDeclaration(StepType.Kind.ANY, pattern, StepType.PatternKind.REGEX, "", "");
        }
        if (usesCucumberExpressionOnlySyntax(pattern)) {
            context.report(method, EXPRESSION_UNSUPPORTED, "the step pattern '" + pattern + "' uses Cucumber "
                    + "Expression optional text, alternatives or escaping, which PickleFlow step expressions do not "
                    + "support; rewrite it as an anchored regular expression (^...$)", Map.of("pattern", pattern),
                    Map.of());
        }
        return new StepDeclaration(StepType.Kind.ANY, pattern, StepType.PatternKind.EXPRESSION, "", "");
    }

    private static boolean isRegex(String pattern) {
        return pattern.startsWith("^") || pattern.endsWith("$");
    }

    private static boolean isSlashRegex(String pattern) {
        return pattern.length() >= 2 && pattern.startsWith("/") && pattern.endsWith("/");
    }

    private static boolean usesCucumberExpressionOnlySyntax(String pattern) {
        boolean inPlaceholder = false;
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            if (ch == '{') {
                inPlaceholder = true;
            } else if (ch == '}') {
                inPlaceholder = false;
            } else if (!inPlaceholder && (ch == '(' || ch == ')' || ch == '|' || ch == '\\'
                    || (ch == '/' && i > 0 && i + 1 < pattern.length()
                            && !Character.isWhitespace(pattern.charAt(i - 1))
                            && !Character.isWhitespace(pattern.charAt(i + 1))))) {
                return true;
            }
        }
        return false;
    }

    private static void collectHooks(Context context, ExecutableElement method, AnnotationMirror annotation,
                                     List<HookDeclaration> hooks) {
        TypeElement type = annotationType(annotation);
        if (type == null) {
            return;
        }
        Elements elements = context.elements();
        if (isTypeName(elements, type, BEFORE)) {
            HookDeclaration hook = readScenarioHook(context, method, annotation, HookPhase.BEFORE);
            if (hook != null) {
                hooks.add(hook);
            }
        } else if (isTypeName(elements, type, AFTER)) {
            HookDeclaration hook = readScenarioHook(context, method, annotation, HookPhase.AFTER);
            if (hook != null) {
                hooks.add(hook);
            }
        } else if (isTypeName(elements, type, BEFORE_ALL)) {
            HookDeclaration hook = readRunHook(context, method, annotation, HookPhase.BEFORE, "@BeforeAll");
            if (hook != null) {
                hooks.add(hook);
            }
        } else if (isTypeName(elements, type, AFTER_ALL)) {
            HookDeclaration hook = readRunHook(context, method, annotation, HookPhase.AFTER, "@AfterAll");
            if (hook != null) {
                hooks.add(hook);
            }
        } else {
            for (AnnotationMirror repeated : repeated(context, annotation, BEFORE)) {
                HookDeclaration hook = readScenarioHook(context, method, repeated, HookPhase.BEFORE);
                if (hook != null) {
                    hooks.add(hook);
                }
            }
            for (AnnotationMirror repeated : repeated(context, annotation, AFTER)) {
                HookDeclaration hook = readScenarioHook(context, method, repeated, HookPhase.AFTER);
                if (hook != null) {
                    hooks.add(hook);
                }
            }
        }
    }

    private static @Nullable HookDeclaration readScenarioHook(Context context, ExecutableElement method,
                                                            AnnotationMirror annotation, HookPhase phase) {
        List<? extends VariableElement> parameters = method.getParameters();
        HookParameter hookParameter;
        if (parameters.isEmpty()) {
            hookParameter = new HookParameter.None();
        } else if (parameters.size() == 1 && erased(parameters.get(0).asType()).equals(SCENARIO)) {
            hookParameter = phase == HookPhase.BEFORE
                    ? new HookParameter.Adapted(ADAPTERS_CLASS, "beforeScenario", false)
                    : new HookParameter.Adapted(ADAPTERS_CLASS, "afterScenario", true);
        } else {
            String name = phase == HookPhase.BEFORE ? "@Before" : "@After";
            context.report(method, HOOK_SIGNATURE_INVALID, name + " takes no parameters or a single " + SCENARIO,
                    Map.of("annotation", name), Map.of());
            return null;
        }
        Map<String, Object> attrs = values(context.elements(), annotation);
        String tagExpression = attrs.get("value") instanceof String text ? text.strip() : "";
        int order = attrs.get("order") instanceof Integer number ? number : 10_000;
        return new HookDeclaration("scenario", phase, order, tagExpression, hookParameter);
    }

    private static @Nullable HookDeclaration readRunHook(Context context, ExecutableElement method,
                                                       AnnotationMirror annotation, HookPhase phase, String name) {
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            context.report(method, HOOK_SIGNATURE_INVALID, name + " method must be static",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        if (!method.getParameters().isEmpty()) {
            context.report(method, HOOK_SIGNATURE_INVALID, name + " takes no parameters",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        int order = values(context.elements(), annotation).get("order") instanceof Integer number ? number : 10_000;
        return new HookDeclaration("run", phase, order, "", new HookParameter.None());
    }

    private static void collectConverters(Context context, ExecutableElement method, AnnotationMirror annotation,
                                          List<ConverterDeclaration> converters) {
        TypeElement type = annotationType(annotation);
        if (type == null) {
            return;
        }
        Elements elements = context.elements();
        if (isTypeName(elements, type, PARAMETER_TYPE)) {
            ConverterDeclaration converter = readParameterType(context, method, annotation);
            if (converter != null) {
                converters.add(converter);
            }
        } else if (isTypeName(elements, type, DATA_TABLE_TYPE)) {
            ConverterDeclaration converter = readDataTableType(context, method);
            if (converter != null) {
                converters.add(converter);
            }
        } else if (isTypeName(elements, type, DOC_STRING_TYPE)) {
            ConverterDeclaration converter = readDocStringType(context, method, annotation);
            if (converter != null) {
                converters.add(converter);
            }
        } else if (isAny(context, type, DEFAULT_PARAMETER_TRANSFORMER,
                DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER, DEFAULT_DATA_TABLE_CELL_TRANSFORMER)) {
            ConverterDeclaration converter = readDefaultConverter(context, method, type);
            if (converter != null) {
                converters.add(converter);
            }
        }
    }

    private static @Nullable ConverterDeclaration readDefaultConverter(Context context, ExecutableElement method,
                                                                      TypeElement annotationType) {
        GlueSource.DefaultKind kind;
        if (isTypeName(context.elements(), annotationType, DEFAULT_PARAMETER_TRANSFORMER)) {
            kind = GlueSource.DefaultKind.PARAMETER;
        } else if (isTypeName(context.elements(), annotationType, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER)) {
            kind = GlueSource.DefaultKind.TABLE_ENTRY;
        } else {
            kind = GlueSource.DefaultKind.TABLE_CELL;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        TypeAdapter adapter = parameters.size() == 2
                && erased(parameters.get(1).asType()).equals("java.lang.reflect.Type")
                ? defaultAdapter(kind, parameters.get(0).asType())
                : null;
        if (adapter == null) {
            context.report(method, CONVERTER_SIGNATURE_INVALID, switch (kind) {
                case PARAMETER -> "a Cucumber default parameter transformer takes (Object or String, "
                        + "java.lang.reflect.Type)";
                case TABLE_ENTRY -> "a Cucumber default data table entry transformer takes "
                        + "(Object or Map<String, String>, java.lang.reflect.Type)";
                case TABLE_CELL -> "a Cucumber default data table cell transformer takes (Object or String, "
                        + "java.lang.reflect.Type)";
                default -> "a Cucumber default transformer takes (Object, java.lang.reflect.Type)";
            });
            return null;
        }
        if (method.getReturnType().getKind() == TypeKind.VOID) {
            context.report(method, CONVERTER_RETURNS_NOTHING, "a converter returns what it converts into");
            return null;
        }
        return new ConverterDeclaration.DefaultConverter(adapter, kind);
    }

    private static @Nullable TypeAdapter defaultAdapter(GlueSource.DefaultKind kind, TypeMirror first) {
        String firstErased = erased(first);
        return switch (kind) {
            case PARAMETER -> switch (firstErased) {
                case "java.lang.Object" -> DEFAULT_CONVERTER_ADAPTER;
                case "java.lang.String" -> DEFAULT_STRING_TRANSFORMER_ADAPTER;
                default -> null;
            };
            case TABLE_ENTRY -> switch (firstErased) {
                case "java.lang.Object" -> DEFAULT_CONVERTER_ADAPTER;
                case "java.util.Map" -> hasTypeArguments(first, "java.lang.String", "java.lang.String")
                        ? DEFAULT_ENTRY_TRANSFORMER_ADAPTER : null;
                default -> null;
            };
            case TABLE_CELL -> switch (firstErased) {
                case "java.lang.Object" -> DEFAULT_CELL_OBJECT_TRANSFORMER_ADAPTER;
                case "java.lang.String" -> DEFAULT_CELL_STRING_TRANSFORMER_ADAPTER;
                default -> null;
            };
            case ANY -> firstErased.equals("java.lang.Object") ? DEFAULT_CONVERTER_ADAPTER : null;
        };
    }

    private static @Nullable ConverterDeclaration readParameterType(Context context, ExecutableElement method,
                                                                  AnnotationMirror annotation) {
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.isEmpty() || !allStrings(parameters)) {
            context.report(method, CONVERTER_SIGNATURE_INVALID, "a @ParameterType method takes one or more String captures");
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            context.report(method, CONVERTER_RETURNS_NOTHING, "a converter returns what it converts into");
            return null;
        }
        Map<String, Object> attrs = values(context.elements(), annotation);
        String rawName = attrs.get("name") instanceof String text ? text.strip() : "";
        String name = rawName.isEmpty() ? method.getSimpleName().toString() : rawName;
        String placeholder = name.startsWith("{") && name.endsWith("}") ? name : "{" + name + "}";
        String regexp = attrs.get("value") instanceof String text ? text : "";
        try {
            int groupCount = Pattern.compile(regexp).matcher("").groupCount();
            // Cucumber hands a single-parameter transformer the first capturing group's value when the regexp has
            // one (its Group#getValues); only a multi-parameter transformer receives the whole match.
            int valueGroup = parameters.size() == 1 && groupCount > 0 ? 1 : 0;
            ParameterTypeSchema schema = new ParameterTypeSchema(placeholder, List.of(regexp), valueGroup, "",
                    simpleType(returned), "", "");
            if (parameters.size() > 1 && groupCount < parameters.size()) {
                context.report(method, PARAMETER_TYPE_INVALID, "@ParameterType regexp '" + regexp + "' needs at least "
                        + parameters.size() + " capturing groups", Map.of("regexp", regexp), Map.of());
                return null;
            }
            return new ConverterDeclaration.ParameterType(schema, returned);
        } catch (IllegalArgumentException e) {
            context.report(method, PARAMETER_TYPE_INVALID, String.valueOf(e.getMessage()));
            return null;
        }
    }

    private static boolean allStrings(List<? extends VariableElement> parameters) {
        for (VariableElement parameter : parameters) {
            if (!erased(parameter.asType()).equals("java.lang.String")) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable ConverterDeclaration readDataTableType(Context context, ExecutableElement method) {
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != 1) {
            context.report(method, CONVERTER_SIGNATURE_INVALID, "a @DataTableType method takes a single parameter (DataTable, "
                    + "Map<String, String>, or List<String>)");
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            context.report(method, CONVERTER_RETURNS_NOTHING, "a converter returns what it converts into");
            return null;
        }
        TypeMirror paramType = parameters.get(0).asType();
        String paramErased = erased(paramType);
        if (paramErased.equals(CUCUMBER_DATA_TABLE)) {
            return new ConverterDeclaration.DataTableType(returned,
                    new DataTableInput.AdaptedTable(DATA_TABLE_ADAPTER));
        }
        if (paramErased.equals(PICKLEFLOW_DATA_TABLE)) {
            return new ConverterDeclaration.DataTableType(returned, new DataTableInput.PickleFlowTable());
        }
        if (paramErased.equals("java.util.Map")) {
            if (!hasTypeArguments(paramType, "java.lang.String", "java.lang.String")) {
                context.report(method, CONVERTER_SIGNATURE_INVALID, "a @DataTableType entry converter takes Map<String, String>");
                return null;
            }
            TypeMirror listTarget = listOf(context, returned);
            return listTarget != null
                    ? new ConverterDeclaration.DataTableType(listTarget, new DataTableInput.EntryMap())
                    : null;
        }
        if (paramErased.equals("java.util.List")) {
            if (!hasTypeArguments(paramType, "java.lang.String")) {
                context.report(method, CONVERTER_SIGNATURE_INVALID, "a @DataTableType row converter takes List<String>");
                return null;
            }
            TypeMirror listTarget = listOf(context, returned);
            return listTarget != null
                    ? new ConverterDeclaration.DataTableType(listTarget, new DataTableInput.RowList())
                    : null;
        }
        if (paramErased.equals("java.lang.String")) {
            TypeMirror listTarget = listOf(context, returned);
            return listTarget != null
                    ? new ConverterDeclaration.DataTableType(listTarget, new DataTableInput.CellList())
                    : null;
        }
        context.report(method, CONVERTER_SIGNATURE_INVALID, "unsupported @DataTableType parameter type: " + paramType
                + "; expected io.cucumber.datatable.DataTable, Map<String, String>, List<String>, or String");
        return null;
    }

    private static @Nullable ConverterDeclaration readDocStringType(Context context, ExecutableElement method,
                                                                  AnnotationMirror annotation) {
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != 1 || !erased(parameters.get(0).asType()).equals("java.lang.String")) {
            context.report(method, CONVERTER_SIGNATURE_INVALID, "a @DocStringType method takes the DocString's body, a String");
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            context.report(method, CONVERTER_RETURNS_NOTHING, "a converter returns what it converts into");
            return null;
        }
        Object rawContentType = values(context.elements(), annotation).get("contentType");
        String contentType = rawContentType instanceof String text ? text.strip() : "";
        String effective = contentType.isEmpty() ? method.getSimpleName().toString() : contentType;
        return new ConverterDeclaration.DocStringType(returned,
                List.of(effective.toLowerCase(Locale.ROOT)));
    }

    private static @Nullable TypeMirror listOf(Context context, TypeMirror elementType) {
        TypeElement listElement = context.elements().getTypeElement("java.util.List");
        if (listElement == null) {
            return null;
        }
        Types types = context.types();
        TypeMirror boxed = elementType instanceof PrimitiveType primitive
                ? types.boxedClass(primitive).asType()
                : elementType;
        return types.getDeclaredType(listElement, boxed);
    }

    private static boolean hasTypeArguments(TypeMirror mirror, String... expectedErased) {
        if (!(mirror instanceof DeclaredType declared)) {
            return false;
        }
        List<? extends TypeMirror> args = declared.getTypeArguments();
        if (args.isEmpty()) {
            return true;
        }
        if (args.size() != expectedErased.length) {
            return false;
        }
        for (int i = 0; i < expectedErased.length; i++) {
            if (!erased(args.get(i)).equals(expectedErased[i])) {
                return false;
            }
        }
        return true;
    }

    private static List<AnnotationMirror> repeated(Context context, AnnotationMirror container, String targetName) {
        List<AnnotationMirror> matched = new ArrayList<>();
        for (AnnotationMirror nested : nestedAnnotations(context.elements(), container)) {
            TypeElement nestedType = annotationType(nested);
            if (nestedType != null && isTypeName(context.elements(), nestedType, targetName)) {
                matched.add(nested);
            }
        }
        return matched;
    }

    private static List<AnnotationMirror> nestedAnnotations(Elements elements, AnnotationMirror container) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(container).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals("value")
                    && entry.getValue().getValue() instanceof List<?> list) {
                List<AnnotationMirror> nested = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof AnnotationValue value
                            && value.getValue() instanceof AnnotationMirror mirror) {
                        nested.add(mirror);
                    }
                }
                return nested;
            }
        }
        return List.of();
    }

    private static boolean isStepAnnotation(Context context, TypeElement annotationType) {
        return hasAnnotation(context, annotationType, STEP_DEFINITION_ANNOTATION);
    }

    private static boolean hasAnnotation(Context context, Element element, String annotationName) {
        Elements elements = context.elements();
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            TypeElement type = annotationType(mirror);
            if (type != null && isTypeName(elements, type, annotationName)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAny(Context context, TypeElement type, String... names) {
        Elements elements = context.elements();
        for (String name : names) {
            if (isTypeName(elements, type, name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTypeName(Elements elements, TypeElement type, String name) {
        return elements.getBinaryName(type).toString().equals(name)
                || type.getQualifiedName().contentEquals(name);
    }

    private static @Nullable TypeElement annotationType(AnnotationMirror annotation) {
        return annotation.getAnnotationType().asElement() instanceof TypeElement type ? type : null;
    }

    private static Map<String, Object> values(Elements elements, AnnotationMirror annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        elements.getElementValuesWithDefaults(annotation)
                .forEach((method, value) -> values.put(method.getSimpleName().toString(), plain(value)));
        return values;
    }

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

    private static String erased(TypeMirror type) {
        return switch (type.getKind()) {
            case DECLARED -> ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().toString();
            case ARRAY -> erased(((ArrayType) type).getComponentType()) + "[]";
            case BOOLEAN, BYTE, SHORT, INT, LONG, CHAR, FLOAT, DOUBLE -> type.getKind().name().toLowerCase(Locale.ROOT);
            default -> type.toString();
        };
    }

    private static String simpleType(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return erased(type);
        }
        return ((DeclaredType) type).asElement().getSimpleName().toString();
    }
}
