package io.pickleflow.cucumber;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.indexer.BytecodeGlueSource;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.MethodParameterInfo;
import org.jboss.jandex.ParameterizedType;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Polyglot {@link BytecodeGlueSource} recognizing {@code io.cucumber.java} step definitions (including localized
 * annotations marked with {@code @StepDefinitionAnnotation}), lifecycle hooks ({@code @Before}, {@code @After},
 * {@code @BeforeAll}, {@code @AfterAll}), parameter/table/DocString converters, {@code @Transpose}, and Cucumber's
 * {@code DataTable} and {@code DocString} types over Jandex bytecode metadata.
 *
 * @since 0.1.0
 */
@ServiceProvider(BytecodeGlueSource.class)
public final class CucumberBytecodeGlueSource implements BytecodeGlueSource {

    private static final String OWNER = "cucumber";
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

    private static final DotName STEP_DEF_NAME = DotName.createSimple(STEP_DEFINITION_ANNOTATION);
    private static final DotName STEP_DEFS_NAME = DotName.createSimple(STEP_DEFINITION_ANNOTATIONS);
    private static final DotName BEFORE_NAME = DotName.createSimple(BEFORE);
    private static final DotName AFTER_NAME = DotName.createSimple(AFTER);
    private static final DotName TRANSPOSE_NAME = DotName.createSimple(TRANSPOSE);
    private static final DotName LIST_NAME = DotName.createSimple("java.util.List");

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

    private static final Map<String, Boolean> STEP_ANNOTATION_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> STEP_CONTAINER_CACHE = new ConcurrentHashMap<>();

    /** Creates a new {@link CucumberBytecodeGlueSource} for {@link java.util.ServiceLoader}. */
    public CucumberBytecodeGlueSource() {}

    @Override
    public CodeCatalog problemCodes() {
        return CODES;
    }

    @Override
    public boolean declaresGlue(Context context, ClassInfo owner) {
        IndexView index = context.index();
        for (MethodInfo method : owner.methods()) {
            for (AnnotationInstance annotation : method.declaredAnnotations()) {
                String binaryName = annotation.name().toString();
                switch (binaryName) {
                    case BEFORE, AFTER, BEFORE_ALL, AFTER_ALL, PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE,
                            DEFAULT_PARAMETER_TRANSFORMER, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER,
                            DEFAULT_DATA_TABLE_CELL_TRANSFORMER -> {
                        return true;
                    }
                    default -> {
                        if (isCucumberStepAnnotation(index, annotation.name())
                                || isCucumberStepContainer(index, annotation.name())) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    @Override
    public Contribution read(Context context, ClassInfo owner, MethodInfo method) {
        List<StepDeclaration> steps = new ArrayList<>();
        List<HookDeclaration> hooks = new ArrayList<>();
        List<ConverterDeclaration> converters = new ArrayList<>();
        IndexView index = context.index();

        for (AnnotationInstance annotation : method.declaredAnnotations()) {
            String binaryName = annotation.name().toString();
            switch (binaryName) {
                case BEFORE -> addHook(hooks, readScenarioHook(context, owner, method, annotation, HookPhase.BEFORE));
                case AFTER -> addHook(hooks, readScenarioHook(context, owner, method, annotation, HookPhase.AFTER));
                case BEFORE_ALL -> addHook(hooks,
                        readRunHook(context, owner, method, annotation, HookPhase.BEFORE, "@BeforeAll"));
                case AFTER_ALL -> addHook(hooks,
                        readRunHook(context, owner, method, annotation, HookPhase.AFTER, "@AfterAll"));
                case PARAMETER_TYPE -> addConverter(converters, readParameterType(context, owner, method, annotation));
                case DATA_TABLE_TYPE -> addConverter(converters, readDataTableType(context, owner, method));
                case DOC_STRING_TYPE -> addConverter(converters, readDocStringType(context, owner, method, annotation));
                case DEFAULT_PARAMETER_TRANSFORMER, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER,
                        DEFAULT_DATA_TABLE_CELL_TRANSFORMER ->
                        addConverter(converters, readDefaultConverter(context, owner, method, binaryName));
                default -> {
                    if (isCucumberStepAnnotation(index, annotation.name())) {
                        steps.add(readStep(context, owner, method, annotation));
                    } else if (isCucumberStepContainer(index, annotation.name())) {
                        AnnotationValue value = annotation.value();
                        if (value != null && value.kind() == AnnotationValue.Kind.ARRAY) {
                            for (AnnotationValue item : value.asArrayList()) {
                                if (item.kind() == AnnotationValue.Kind.NESTED) {
                                    AnnotationInstance nested = item.asNested();
                                    if (isCucumberStepAnnotation(index, nested.name())) {
                                        steps.add(readStep(context, owner, method, nested));
                                    }
                                }
                            }
                        }
                    } else if (!binaryName.startsWith("java.")) {
                        collectRepeatedHooks(context, owner, method, annotation, hooks);
                    }
                }
            }
        }

        if (steps.isEmpty() && hooks.isEmpty() && converters.isEmpty()) {
            return Contribution.EMPTY;
        }
        return new Contribution(steps, hooks, converters);
    }

    @Override
    public boolean isTransposed(Context context, MethodParameterInfo parameter) {
        AnnotationInstance annotation = parameter.declaredAnnotation(TRANSPOSE_NAME);
        if (annotation == null) {
            return false;
        }
        AnnotationValue value = annotation.value();
        return value == null || value.kind() != AnnotationValue.Kind.BOOLEAN || value.asBoolean();
    }

    @Override
    public @Nullable TypeAdapter dataTableAdapter(Context context, Type parameterType) {
        String name = erased(parameterType);
        if (name.equals(CUCUMBER_DATA_TABLE)) {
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

    @Override
    public @Nullable TypeAdapter docStringAdapter(Context context, Type parameterType) {
        return erased(parameterType).equals(CUCUMBER_DOC_STRING) ? DOC_STRING_ADAPTER : null;
    }

    private static void addHook(List<HookDeclaration> hooks, @Nullable HookDeclaration hook) {
        if (hook != null) {
            hooks.add(hook);
        }
    }

    private static void addConverter(List<ConverterDeclaration> converters,
                                     @Nullable ConverterDeclaration converter) {
        if (converter != null) {
            converters.add(converter);
        }
    }

    private static void collectRepeatedHooks(Context context, ClassInfo owner, MethodInfo method,
                                             AnnotationInstance annotation, List<HookDeclaration> hooks) {
        AnnotationValue value = annotation.value();
        if (value == null || value.kind() != AnnotationValue.Kind.ARRAY) {
            return;
        }
        for (AnnotationValue item : value.asArrayList()) {
            if (item.kind() == AnnotationValue.Kind.NESTED) {
                AnnotationInstance nested = item.asNested();
                if (nested.name().equals(BEFORE_NAME)) {
                    addHook(hooks, readScenarioHook(context, owner, method, nested, HookPhase.BEFORE));
                } else if (nested.name().equals(AFTER_NAME)) {
                    addHook(hooks, readScenarioHook(context, owner, method, nested, HookPhase.AFTER));
                }
            }
        }
    }

    private static boolean isCucumberStepAnnotation(IndexView index, DotName name) {
        ClassInfo info = index.getClassByName(name);
        if (info != null) {
            return info.declaredAnnotation(STEP_DEF_NAME) != null;
        }
        String fqn = name.toString();
        if (!fqn.startsWith("io.cucumber.java.")) {
            return false;
        }
        return STEP_ANNOTATION_CACHE.computeIfAbsent(fqn, CucumberBytecodeGlueSource::hasStepDefinitionMetaAnnotation);
    }

    private static boolean isCucumberStepContainer(IndexView index, DotName name) {
        ClassInfo info = index.getClassByName(name);
        if (info != null) {
            return info.declaredAnnotation(STEP_DEFS_NAME) != null;
        }
        String fqn = name.toString();
        if (!fqn.startsWith("io.cucumber.java.")) {
            return false;
        }
        return STEP_CONTAINER_CACHE.computeIfAbsent(fqn, CucumberBytecodeGlueSource::hasStepDefinitionsMetaAnnotation);
    }

    private static boolean hasStepDefinitionMetaAnnotation(String fqn) {
        try {
            Class<?> type = Class.forName(fqn, false, CucumberBytecodeGlueSource.class.getClassLoader());
            for (Annotation meta : type.getDeclaredAnnotations()) {
                if (meta.annotationType().getName().equals(STEP_DEFINITION_ANNOTATION)) {
                    return true;
                }
            }
        } catch (ClassNotFoundException | LinkageError ignored) {
            // Not on classpath; treat as non-Cucumber annotation.
        }
        return false;
    }

    private static boolean hasStepDefinitionsMetaAnnotation(String fqn) {
        try {
            Class<?> type = Class.forName(fqn, false, CucumberBytecodeGlueSource.class.getClassLoader());
            for (Annotation meta : type.getDeclaredAnnotations()) {
                if (meta.annotationType().getName().equals(STEP_DEFINITION_ANNOTATIONS)) {
                    return true;
                }
            }
            var valueMethod = type.getDeclaredMethod("value");
            Class<?> component = valueMethod.getReturnType().getComponentType();
            if (component != null) {
                for (Annotation meta : component.getDeclaredAnnotations()) {
                    if (meta.annotationType().getName().equals(STEP_DEFINITION_ANNOTATION)) {
                        return true;
                    }
                }
            }
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ignored) {
            // Not on classpath or not a repeatable step container.
        }
        return false;
    }

    private static StepDeclaration readStep(Context context, ClassInfo owner, MethodInfo method,
                                            AnnotationInstance annotation) {
        String raw = stringValue(annotation, "value");
        String pattern = raw != null ? raw.strip() : "";
        if (pattern.length() >= 2 && pattern.startsWith("/") && pattern.endsWith("/")) {
            return new StepDeclaration(StepType.Kind.ANY, pattern.substring(1, pattern.length() - 1),
                    StepType.PatternKind.REGEX, "", "");
        }
        if (pattern.startsWith("^") || pattern.endsWith("$")) {
            return new StepDeclaration(StepType.Kind.ANY, pattern, StepType.PatternKind.REGEX, "", "");
        }
        if (usesCucumberExpressionOnlySyntax(pattern)) {
            context.report(owner, method, EXPRESSION_UNSUPPORTED,
                    "the step pattern '" + pattern + "' uses Cucumber Expression optional text, alternatives or "
                            + "escaping, which PickleFlow step expressions do not support; rewrite it as an anchored "
                            + "regular expression (^...$)",
                    Map.of("pattern", pattern), Map.of());
        }
        return new StepDeclaration(StepType.Kind.ANY, pattern, StepType.PatternKind.EXPRESSION, "", "");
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

    private static @Nullable HookDeclaration readScenarioHook(Context context, ClassInfo owner, MethodInfo method,
                                                            AnnotationInstance annotation, HookPhase phase) {
        List<Type> params = method.parameterTypes();
        HookParameter hookParameter;
        if (params.isEmpty()) {
            hookParameter = new HookParameter.None();
        } else if (params.size() == 1 && erased(params.get(0)).equals(SCENARIO)) {
            hookParameter = phase == HookPhase.BEFORE
                    ? new HookParameter.Adapted(ADAPTERS_CLASS, "beforeScenario", false)
                    : new HookParameter.Adapted(ADAPTERS_CLASS, "afterScenario", true);
        } else {
            String name = phase == HookPhase.BEFORE ? "@Before" : "@After";
            context.report(owner, method, HOOK_SIGNATURE_INVALID,
                    name + " takes no parameters or a single " + SCENARIO,
                    Map.of("annotation", name), Map.of());
            return null;
        }
        String rawTag = stringValue(annotation, "value");
        String tagExpression = rawTag != null ? rawTag.strip() : "";
        int order = intValue(annotation, "order", 10_000);
        return new HookDeclaration("scenario", phase, order, tagExpression, hookParameter);
    }

    private static @Nullable HookDeclaration readRunHook(Context context, ClassInfo owner, MethodInfo method,
                                                       AnnotationInstance annotation, HookPhase phase, String name) {
        if (!Modifier.isStatic(method.flags())) {
            context.report(owner, method, HOOK_SIGNATURE_INVALID, name + " method must be static",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        if (method.parametersCount() != 0) {
            context.report(owner, method, HOOK_SIGNATURE_INVALID, name + " takes no parameters",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        int order = intValue(annotation, "order", 10_000);
        return new HookDeclaration("run", phase, order, "", new HookParameter.None());
    }

    private static @Nullable ConverterDeclaration readParameterType(Context context, ClassInfo owner, MethodInfo method,
                                                                    AnnotationInstance annotation) {
        List<Type> params = method.parameterTypes();
        if (params.isEmpty() || !allStrings(params)) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @ParameterType method takes one or more String captures", Map.of(), Map.of());
            return null;
        }
        Type returned = method.returnType();
        if (returned.kind() == Type.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        String rawName = stringValue(annotation, "name");
        String name = rawName == null || rawName.isBlank() ? method.name() : rawName.strip();
        String placeholder = name.startsWith("{") && name.endsWith("}") ? name : "{" + name + "}";
        String regexp = stringValue(annotation, "value");
        String pattern = regexp != null ? regexp : "";
        try {
            int groupCount = Pattern.compile(pattern).matcher("").groupCount();
            int valueGroup = params.size() == 1 && groupCount > 0 ? 1 : 0;
            ParameterTypeSchema schema = new ParameterTypeSchema(placeholder, List.of(pattern), valueGroup, "",
                    simpleType(returned), "", "");
            if (params.size() > 1 && groupCount < params.size()) {
                context.report(owner, method, PARAMETER_TYPE_INVALID,
                        "@ParameterType regexp '" + pattern + "' needs at least " + params.size() + " capturing groups",
                        Map.of("regexp", pattern), Map.of());
                return null;
            }
            return new ConverterDeclaration.ParameterType(schema, returned);
        } catch (IllegalArgumentException e) {
            context.report(owner, method, PARAMETER_TYPE_INVALID, String.valueOf(e.getMessage()), Map.of(), Map.of());
            return null;
        }
    }

    private static @Nullable ConverterDeclaration readDataTableType(Context context, ClassInfo owner, MethodInfo method) {
        List<Type> params = method.parameterTypes();
        if (params.size() != 1) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @DataTableType method takes a single parameter (DataTable, Map<String, String>, or List<String>)",
                    Map.of(), Map.of());
            return null;
        }
        Type returned = method.returnType();
        if (returned.kind() == Type.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        Type paramType = params.get(0);
        String paramErased = erased(paramType);
        if (paramErased.equals(CUCUMBER_DATA_TABLE)) {
            return new ConverterDeclaration.DataTableType(returned, new DataTableInput.AdaptedTable(DATA_TABLE_ADAPTER));
        }
        if (paramErased.equals(PICKLEFLOW_DATA_TABLE)) {
            return new ConverterDeclaration.DataTableType(returned, new DataTableInput.PickleFlowTable());
        }
        if (paramErased.equals("java.util.Map")) {
            if (!isStringMap(paramType)) {
                context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                        "a @DataTableType entry converter takes Map<String, String>", Map.of(), Map.of());
                return null;
            }
            return new ConverterDeclaration.DataTableType(listOf(returned), new DataTableInput.EntryMap());
        }
        if (paramErased.equals("java.util.List")) {
            if (!isListOfString(paramType)) {
                context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                        "a @DataTableType row converter takes List<String>", Map.of(), Map.of());
                return null;
            }
            return new ConverterDeclaration.DataTableType(listOf(returned), new DataTableInput.RowList());
        }
        if (paramErased.equals("java.lang.String")) {
            return new ConverterDeclaration.DataTableType(listOf(returned), new DataTableInput.CellList());
        }
        context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                "unsupported @DataTableType parameter type; expected DataTable, Map<String, String>, List<String>, "
                        + "or String",
                Map.of(), Map.of());
        return null;
    }

    private static @Nullable ConverterDeclaration readDocStringType(Context context, ClassInfo owner, MethodInfo method,
                                                                    AnnotationInstance annotation) {
        List<Type> params = method.parameterTypes();
        if (params.size() != 1 || !erased(params.get(0)).equals("java.lang.String")) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @DocStringType method takes a single String body", Map.of(), Map.of());
            return null;
        }
        Type returned = method.returnType();
        if (returned.kind() == Type.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        String ct = stringValue(annotation, "contentType");
        String resolved = ct == null || ct.isBlank() ? method.name() : ct.strip();
        List<String> contentTypes = List.of(resolved.toLowerCase(Locale.ROOT));
        return new ConverterDeclaration.DocStringType(returned, contentTypes);
    }

    private static @Nullable ConverterDeclaration readDefaultConverter(Context context, ClassInfo owner,
                                                                       MethodInfo method, String binaryName) {
        DefaultKind kind = switch (binaryName) {
            case DEFAULT_PARAMETER_TRANSFORMER -> DefaultKind.PARAMETER;
            case DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER -> DefaultKind.TABLE_ENTRY;
            default -> DefaultKind.TABLE_CELL;
        };
        List<Type> params = method.parameterTypes();
        TypeAdapter adapter = params.size() == 2 && erased(params.get(1)).equals("java.lang.reflect.Type")
                ? defaultAdapter(kind, params.get(0))
                : null;
        if (adapter == null) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "invalid Cucumber default transformer signature", Map.of(), Map.of());
            return null;
        }
        if (method.returnType().kind() == Type.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        return new ConverterDeclaration.DefaultConverter(adapter, kind);
    }

    private static @Nullable TypeAdapter defaultAdapter(DefaultKind kind, Type first) {
        String firstErased = erased(first);
        return switch (kind) {
            case PARAMETER -> switch (firstErased) {
                case "java.lang.Object" -> DEFAULT_CONVERTER_ADAPTER;
                case "java.lang.String" -> DEFAULT_STRING_TRANSFORMER_ADAPTER;
                default -> null;
            };
            case TABLE_ENTRY -> switch (firstErased) {
                case "java.lang.Object" -> DEFAULT_CONVERTER_ADAPTER;
                case "java.util.Map" -> isStringMap(first) ? DEFAULT_ENTRY_TRANSFORMER_ADAPTER : null;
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

    private static boolean allStrings(List<Type> params) {
        for (Type param : params) {
            if (!erased(param).equals("java.lang.String")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStringMap(Type type) {
        if (!erased(type).equals("java.util.Map") || type.kind() != Type.Kind.PARAMETERIZED_TYPE) {
            return false;
        }
        List<Type> args = type.asParameterizedType().arguments();
        return args.size() == 2 && erased(args.get(0)).equals("java.lang.String")
                && erased(args.get(1)).equals("java.lang.String");
    }

    private static boolean isListOfString(Type type) {
        Type elem = listElement(type);
        return elem != null && erased(elem).equals("java.lang.String");
    }

    private static boolean isListOfStringMap(Type type) {
        Type elem = listElement(type);
        return elem != null && isStringMap(elem);
    }

    private static boolean isListOfStringList(Type type) {
        Type elem = listElement(type);
        if (elem == null || !erased(elem).equals("java.util.List") || elem.kind() != Type.Kind.PARAMETERIZED_TYPE) {
            return false;
        }
        List<Type> args = elem.asParameterizedType().arguments();
        return args.size() == 1 && erased(args.get(0)).equals("java.lang.String");
    }

    private static @Nullable Type listElement(Type type) {
        if (!erased(type).equals("java.util.List") || type.kind() != Type.Kind.PARAMETERIZED_TYPE) {
            return null;
        }
        List<Type> args = type.asParameterizedType().arguments();
        return args.size() == 1 ? args.get(0) : null;
    }

    private static Type listOf(Type element) {
        Type boxed = element.kind() == Type.Kind.PRIMITIVE ? Type.create(boxedName(element), Type.Kind.CLASS) : element;
        return ParameterizedType.builder(LIST_NAME).addArgument(boxed).build();
    }

    private static DotName boxedName(Type primitive) {
        return DotName.createSimple(switch (primitive.asPrimitiveType().primitive()) {
            case BOOLEAN -> "java.lang.Boolean";
            case BYTE -> "java.lang.Byte";
            case SHORT -> "java.lang.Short";
            case CHAR -> "java.lang.Character";
            case INT -> "java.lang.Integer";
            case LONG -> "java.lang.Long";
            case FLOAT -> "java.lang.Float";
            case DOUBLE -> "java.lang.Double";
        });
    }

    private static String erased(Type type) {
        return switch (type.kind()) {
            case CLASS, PARAMETERIZED_TYPE -> type.name().toString().replace('$', '.');
            case ARRAY -> erased(type.asArrayType().constituent()) + "[]".repeat(type.asArrayType().dimensions());
            case PRIMITIVE -> type.asPrimitiveType().name().toString();
            case VOID -> "void";
            default -> type.toString();
        };
    }

    private static String simpleType(Type type) {
        String full = erased(type);
        int dot = full.lastIndexOf('.');
        return dot >= 0 ? full.substring(dot + 1) : full;
    }

    private static @Nullable String stringValue(AnnotationInstance annotation, String name) {
        AnnotationValue value = annotation.value(name);
        return value != null && value.kind() == AnnotationValue.Kind.STRING ? value.asString() : null;
    }

    private static int intValue(AnnotationInstance annotation, String name, int fallback) {
        AnnotationValue value = annotation.value(name);
        return value != null && value.kind() == AnnotationValue.Kind.INTEGER ? value.asInt() : fallback;
    }
}
