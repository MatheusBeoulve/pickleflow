package io.github.pickleflow.compat.cucumber.glue;

import io.github.pickleflow.compat.cucumber.glue.internal.CucumberRegexGroups;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.Contribution.ConverterDeclaration;
import io.github.pickleflow.glue.model.api.Contribution.HookDeclaration;
import io.github.pickleflow.glue.model.api.Contribution.StepDeclaration;
import io.github.pickleflow.glue.model.api.DataTableInput;
import io.github.pickleflow.glue.model.api.DefaultKind;
import io.github.pickleflow.glue.model.api.DialectConfigurer;
import io.github.pickleflow.glue.model.api.DialectContext;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.HookParameter;
import io.github.pickleflow.glue.model.api.HookPhase;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The Cucumber {@link GlueDialect}: {@code io.cucumber.java} step definitions (localized annotations among them, as
 * {@code @StepDefinitionAnnotation} marks them), lifecycle hooks ({@code @Before}, {@code @After},
 * {@code @BeforeStep}, {@code @AfterStep}, {@code @BeforeAll}, {@code @AfterAll}), parameter, table and DocString
 * converters, default transformers, {@code @Transpose}, and Cucumber's {@code DataTable} and {@code DocString} types.
 * It is in use where {@code cucumber-java} is on the class path, and its glue reaches every build module, as
 * Cucumber's does.
 *
 * @since 0.1.0
 */
public final class CucumberGlueDialect implements GlueDialect {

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
    private static final String BEFORE_STEP = "io.cucumber.java.BeforeStep";
    private static final String AFTER_STEP = "io.cucumber.java.AfterStep";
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
    private static final String PICKLEFLOW_DATA_TABLE = "io.github.pickleflow.gherkin.model.DataTable";

    private static final Set<String> ANNOTATIONS = Set.of(STEP_DEFINITION_ANNOTATION, STEP_DEFINITION_ANNOTATIONS,
            BEFORE, AFTER, BEFORE_STEP, AFTER_STEP, BEFORE_ALL, AFTER_ALL, PARAMETER_TYPE, DATA_TABLE_TYPE,
            DOC_STRING_TYPE, DEFAULT_PARAMETER_TRANSFORMER, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER,
            DEFAULT_DATA_TABLE_CELL_TRANSFORMER, TRANSPOSE);
    private static final Set<String> GLUE_ANNOTATIONS = Set.of(BEFORE, AFTER, BEFORE_STEP, AFTER_STEP, BEFORE_ALL,
            AFTER_ALL, PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT_PARAMETER_TRANSFORMER,
            DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER, DEFAULT_DATA_TABLE_CELL_TRANSFORMER);

    /** The runtime adapters of {@code pickleflow-compat-cucumber-runtime}, which the generated code calls. */
    private static final String ADAPTERS_CLASS = "io.github.pickleflow.compat.cucumber.runtime.CucumberAdapters";
    private static final TypeAdapter DATA_TABLE_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDataTable");
    private static final TypeAdapter DOC_STRING_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDocString");
    private static final TypeAdapter DOC_STRING_CONTENT_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDocStringContent");
    // the adapter's return type is the parameter's in the call made to it
    private static final TypeAdapter DATA_TABLE_OBJECT_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDataTableObject");
    private static final TypeAdapter DOC_STRING_OBJECT_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toDocStringObject");
    private static final TypeAdapter STRING_MAP_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toStringMap");
    private static final TypeAdapter STRING_LIST_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "toStringList");
    private static final TypeAdapter STRING_MAP_LIST_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "toListOfStringMaps");
    private static final TypeAdapter STRING_LIST_LIST_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "toListOfStringLists");
    private static final String OBJECT = "java.lang.Object";
    private static final TypeAdapter DEFAULT_CONVERTER_ADAPTER = new TypeAdapter(ADAPTERS_CLASS, "convertDefault");
    private static final TypeAdapter DEFAULT_STRING_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultString");
    private static final TypeAdapter DEFAULT_ENTRY_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultEntry");
    private static final TypeAdapter DEFAULT_CELL_OBJECT_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultCell");
    private static final TypeAdapter DEFAULT_CELL_STRING_TRANSFORMER_ADAPTER =
            new TypeAdapter(ADAPTERS_CLASS, "convertDefaultCellString");

    private static final Map<String, String> BOXED = Map.of(
            "boolean", "java.lang.Boolean",
            "byte", "java.lang.Byte",
            "short", "java.lang.Short",
            "char", "java.lang.Character",
            "int", "java.lang.Integer",
            "long", "java.lang.Long",
            "float", "java.lang.Float",
            "double", "java.lang.Double");

    /** Creates the dialect, for {@link java.util.ServiceLoader}. */
    public CucumberGlueDialect() {}

    @Override
    public String id() {
        return OWNER;
    }

    @Override
    public String marker() {
        return STEP_DEFINITION_ANNOTATION;
    }

    @Override
    public Set<String> annotations() {
        return ANNOTATIONS;
    }

    @Override
    public CodeCatalog problemCodes() {
        return CODES;
    }

    @Override
    public <C, M, A> boolean declaresGlue(DialectContext<C, M, A> context, C owner) {
        GlueBackend<C, M, A> backend = context.backend();
        for (M method : backend.methods(owner)) {
            for (A annotation : backend.annotations(method)) {
                if (GLUE_ANNOTATIONS.contains(backend.annotationName(annotation))
                        || isStepAnnotation(backend, annotation) || isStepContainer(backend, annotation)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public <C, M, A> Contribution read(DialectContext<C, M, A> context, C owner, M method) {
        GlueBackend<C, M, A> backend = context.backend();
        List<StepDeclaration> steps = new ArrayList<>();
        List<HookDeclaration> hooks = new ArrayList<>();
        List<ConverterDeclaration> converters = new ArrayList<>();
        for (A annotation : backend.annotations(method)) {
            String name = backend.annotationName(annotation);
            switch (name) {
                case BEFORE -> addIfPresent(hooks, scenarioHook(context, owner, method, annotation, HookPhase.BEFORE));
                case AFTER -> addIfPresent(hooks, scenarioHook(context, owner, method, annotation, HookPhase.AFTER));
                case BEFORE_STEP -> addIfPresent(hooks,
                        hook(context, owner, method, annotation, HookPhase.BEFORE, "step", "@BeforeStep"));
                case AFTER_STEP -> addIfPresent(hooks,
                        hook(context, owner, method, annotation, HookPhase.AFTER, "step", "@AfterStep"));
                case BEFORE_ALL -> addIfPresent(hooks,
                        runHook(context, owner, method, annotation, HookPhase.BEFORE, "@BeforeAll"));
                case AFTER_ALL -> addIfPresent(hooks,
                        runHook(context, owner, method, annotation, HookPhase.AFTER, "@AfterAll"));
                case PARAMETER_TYPE -> addIfPresent(converters, parameterType(context, owner, method, annotation));
                case DATA_TABLE_TYPE -> addIfPresent(converters, dataTableType(context, owner, method));
                case DOC_STRING_TYPE -> addIfPresent(converters, docStringType(context, owner, method, annotation));
                case DEFAULT_PARAMETER_TRANSFORMER, DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER,
                        DEFAULT_DATA_TABLE_CELL_TRANSFORMER ->
                        addIfPresent(converters, defaultConverter(context, owner, method, name));
                default -> {
                    if (isStepAnnotation(backend, annotation)) {
                        addIfPresent(steps, step(context, owner, method, annotation));
                    } else if (isStepContainer(backend, annotation)) {
                        for (A nested : nestedValues(backend, annotation)) {
                            if (isStepAnnotation(backend, nested)) {
                                addIfPresent(steps, step(context, owner, method, nested));
                            }
                        }
                    } else if (!name.startsWith("java.")) {
                        repeatedHooks(context, owner, method, annotation, hooks);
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
    public <C, M, A> List<DialectConfigurer> configurers(DialectContext<C, M, A> context, C owner) {
        return List.of();
    }

    @Override
    public <C, M, A> boolean isTransposed(DialectContext<C, M, A> context, M method, int parameter) {
        GlueBackend<C, M, A> backend = context.backend();
        for (A annotation : backend.parameterAnnotations(method, parameter)) {
            if (backend.annotationName(annotation).equals(TRANSPOSE)) {
                return !(backend.explicitValues(annotation).get("value") instanceof Boolean value) || value;
            }
        }
        return false;
    }

    @Override
    public @Nullable TypeAdapter dataTableAdapter(JvmType parameterType) {
        if (erased(parameterType).equals(CUCUMBER_DATA_TABLE)) {
            return DATA_TABLE_ADAPTER;
        }
        // as Cucumber does, an Object takes Cucumber's DataTable
        if (erased(parameterType).equals(OBJECT)) {
            return DATA_TABLE_OBJECT_ADAPTER;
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
    public @Nullable TypeAdapter docStringAdapter(JvmType parameterType) {
        return switch (erased(parameterType)) {
            case CUCUMBER_DOC_STRING -> DOC_STRING_ADAPTER;
            // as Cucumber does, a String takes a DocString's text
            case "java.lang.String" -> DOC_STRING_CONTENT_ADAPTER;
            // and an Object Cucumber's DocString
            case OBJECT -> DOC_STRING_OBJECT_ADAPTER;
            default -> null;
        };
    }

    private static <T> void addIfPresent(List<T> list, @Nullable T item) {
        if (item != null) {
            list.add(item);
        }
    }

    private static <C, M, A> void repeatedHooks(DialectContext<C, M, A> context, C owner, M method, A annotation,
                                                List<HookDeclaration> hooks) {
        GlueBackend<C, M, A> backend = context.backend();
        for (A nested : nestedValues(backend, annotation)) {
            String name = backend.annotationName(nested);
            if (name.equals(BEFORE)) {
                addIfPresent(hooks, scenarioHook(context, owner, method, nested, HookPhase.BEFORE));
            } else if (name.equals(AFTER)) {
                addIfPresent(hooks, scenarioHook(context, owner, method, nested, HookPhase.AFTER));
            }
        }
    }

    /** The annotations an annotation's {@code value} array holds. */
    private static <C, M, A> List<A> nestedValues(GlueBackend<C, M, A> backend, A annotation) {
        List<A> nested = new ArrayList<>();
        if (backend.explicitValues(annotation).get("value") instanceof List<?> items) {
            for (Object item : items) {
                A found = item == null ? null : backend.nested(item);
                if (found != null) {
                    nested.add(found);
                }
            }
        }
        return nested;
    }

    /** Whether the annotation is a step annotation: its type carries {@code @StepDefinitionAnnotation}. */
    private static <C, M, A> boolean isStepAnnotation(GlueBackend<C, M, A> backend, A annotation) {
        C type = backend.annotationType(annotation);
        return type != null && carries(backend, type, STEP_DEFINITION_ANNOTATION);
    }

    /**
     * Whether the annotation holds repeated step annotations: its type carries {@code @StepDefinitionAnnotations}, or
     * its {@code value} is an array of a step annotation type.
     */
    private static <C, M, A> boolean isStepContainer(GlueBackend<C, M, A> backend, A annotation) {
        C type = backend.annotationType(annotation);
        if (type == null) {
            return false;
        }
        if (carries(backend, type, STEP_DEFINITION_ANNOTATIONS)) {
            return true;
        }
        for (M member : backend.methods(type)) {
            if (!backend.name(member).equals("value")) {
                continue;
            }
            JvmType returned = backend.returnType(member);
            JvmType component = returned.component();
            if (returned.kind() == JvmType.Kind.ARRAY && component != null
                    && component.kind() == JvmType.Kind.CLASS) {
                C element = backend.resolve(component.name());
                return element != null && backend.kind(element) == ClassKind.ANNOTATION
                        && carries(backend, element, STEP_DEFINITION_ANNOTATION);
            }
        }
        return false;
    }

    /** Whether the annotation type carries the meta-annotation. */
    private static <C, M, A> boolean carries(GlueBackend<C, M, A> backend, C type, String metaAnnotation) {
        for (A meta : backend.directAnnotations(type)) {
            if (backend.annotationName(meta).equals(metaAnnotation)) {
                return true;
            }
        }
        return false;
    }

    private static <C, M, A> @Nullable StepDeclaration step(DialectContext<C, M, A> context, C owner, M method,
                                                            A annotation) {
        Object value = context.backend().explicitValues(annotation).get("value");
        if (!(value instanceof String raw)) {
            // a pattern still being typed: the code does not compile yet
            return null;
        }
        String pattern = raw.strip();
        if (pattern.length() >= 2 && pattern.startsWith("/") && pattern.endsWith("/")) {
            return new StepDeclaration(StepType.Kind.ANY,
                    CucumberRegexGroups.asCucumberPasses(pattern.substring(1, pattern.length() - 1)),
                    StepType.PatternKind.REGEX, "", "");
        }
        if (pattern.startsWith("^") || pattern.endsWith("$")) {
            return new StepDeclaration(StepType.Kind.ANY, CucumberRegexGroups.asCucumberPasses(pattern),
                    StepType.PatternKind.REGEX, "", "");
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

    private static <C, M, A> @Nullable HookDeclaration scenarioHook(DialectContext<C, M, A> context, C owner,
                                                                    M method, A annotation, HookPhase phase) {
        return hook(context, owner, method, annotation, phase, "scenario",
                phase == HookPhase.BEFORE ? "@Before" : "@After");
    }

    /**
     * A hook of each lifetime of {@code scope}, or of each step for {@code step}, taking nothing or the scenario.
     */
    private static <C, M, A> @Nullable HookDeclaration hook(DialectContext<C, M, A> context, C owner, M method,
                                                            A annotation, HookPhase phase, String scope,
                                                            String name) {
        GlueBackend<C, M, A> backend = context.backend();
        List<JvmType> params = backend.parameterTypes(method);
        HookParameter parameter;
        if (params.isEmpty()) {
            parameter = new HookParameter.None();
        } else if (params.size() == 1 && erased(params.get(0)).equals(SCENARIO)) {
            parameter = phase == HookPhase.BEFORE
                    ? new HookParameter.Adapted(ADAPTERS_CLASS, "beforeScenario", false)
                    : new HookParameter.Adapted(ADAPTERS_CLASS, "afterScenario", true);
        } else {
            context.report(owner, method, HOOK_SIGNATURE_INVALID,
                    name + " takes no parameters or a single " + SCENARIO, Map.of("annotation", name), Map.of());
            return null;
        }
        Map<String, Object> values = backend.explicitValues(annotation);
        String tagExpression = values.get("value") instanceof String text ? text.strip() : "";
        int order = values.get("order") instanceof Integer value ? value : 10_000;
        return new HookDeclaration(scope, phase, order, tagExpression, parameter);
    }

    private static <C, M, A> @Nullable HookDeclaration runHook(DialectContext<C, M, A> context, C owner, M method,
                                                               A annotation, HookPhase phase, String name) {
        GlueBackend<C, M, A> backend = context.backend();
        if (!backend.methodModifiers(method).contains(JvmModifier.STATIC)) {
            context.report(owner, method, HOOK_SIGNATURE_INVALID, name + " method must be static",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        if (!backend.parameterTypes(method).isEmpty()) {
            context.report(owner, method, HOOK_SIGNATURE_INVALID, name + " takes no parameters",
                    Map.of("annotation", name), Map.of());
            return null;
        }
        int order = backend.explicitValues(annotation).get("order") instanceof Integer value ? value : 10_000;
        return new HookDeclaration("run", phase, order, "", new HookParameter.None());
    }

    private static <C, M, A> @Nullable ConverterDeclaration parameterType(DialectContext<C, M, A> context, C owner,
                                                                          M method, A annotation) {
        GlueBackend<C, M, A> backend = context.backend();
        List<JvmType> params = backend.parameterTypes(method);
        if (params.isEmpty() || !allStrings(params)) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @ParameterType method takes one or more String captures", Map.of(), Map.of());
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        Map<String, Object> values = backend.explicitValues(annotation);
        Object rawName = values.get("name");
        Object regexp = values.get("value");
        if (!(rawName == null || rawName instanceof String) || !(regexp == null || regexp instanceof String)) {
            // a value still being typed: the code does not compile yet
            return null;
        }
        String name = rawName == null || ((String) rawName).isBlank() ? backend.name(method) : ((String) rawName).strip();
        String placeholder = name.startsWith("{") && name.endsWith("}") ? name : "{" + name + "}";
        String pattern = regexp != null ? (String) regexp : "";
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
        } catch (PatternSyntaxException e) {
            context.report(owner, method, PARAMETER_TYPE_INVALID, String.valueOf(e.getMessage()),
                    Map.of("regexp", pattern), Map.of());
            return null;
        } catch (IllegalArgumentException e) {
            context.report(owner, method, PARAMETER_TYPE_INVALID, String.valueOf(e.getMessage()), Map.of(), Map.of());
            return null;
        }
    }

    private static <C, M, A> @Nullable ConverterDeclaration dataTableType(DialectContext<C, M, A> context, C owner,
                                                                          M method) {
        GlueBackend<C, M, A> backend = context.backend();
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @DataTableType method takes a single parameter (DataTable, Map<String, String>, or List<String>)",
                    Map.of(), Map.of());
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        JvmType paramType = params.get(0);
        String paramErased = erased(paramType);
        if (paramErased.equals(CUCUMBER_DATA_TABLE)) {
            return new ConverterDeclaration.DataTableType(returned,
                    new DataTableInput.AdaptedTable(DATA_TABLE_ADAPTER));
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

    private static <C, M, A> @Nullable ConverterDeclaration docStringType(DialectContext<C, M, A> context, C owner,
                                                                          M method, A annotation) {
        GlueBackend<C, M, A> backend = context.backend();
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1 || !erased(params.get(0)).equals("java.lang.String")) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "a @DocStringType method takes a single String body", Map.of(), Map.of());
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        Object contentType = backend.explicitValues(annotation).get("contentType");
        if (contentType != null && !(contentType instanceof String)) {
            // a value still being typed: the code does not compile yet
            return null;
        }
        String resolved = contentType == null || ((String) contentType).isBlank() ? backend.name(method)
                : ((String) contentType).strip();
        return new ConverterDeclaration.DocStringType(returned, List.of(resolved.toLowerCase(Locale.ROOT)));
    }

    private static <C, M, A> @Nullable ConverterDeclaration defaultConverter(DialectContext<C, M, A> context,
                                                                             C owner, M method, String annotation) {
        GlueBackend<C, M, A> backend = context.backend();
        DefaultKind kind = switch (annotation) {
            case DEFAULT_PARAMETER_TRANSFORMER -> DefaultKind.PARAMETER;
            case DEFAULT_DATA_TABLE_ENTRY_TRANSFORMER -> DefaultKind.TABLE_ENTRY;
            default -> DefaultKind.TABLE_CELL;
        };
        List<JvmType> params = backend.parameterTypes(method);
        TypeAdapter adapter = params.size() == 2 && erased(params.get(1)).equals("java.lang.reflect.Type")
                ? defaultAdapter(kind, params.get(0)) : null;
        if (adapter == null) {
            context.report(owner, method, CONVERTER_SIGNATURE_INVALID,
                    "invalid Cucumber default transformer signature", Map.of(), Map.of());
            return null;
        }
        if (backend.returnType(method).kind() == JvmType.Kind.VOID) {
            context.report(owner, method, CONVERTER_RETURNS_NOTHING,
                    "a converter returns what it converts into", Map.of(), Map.of());
            return null;
        }
        return new ConverterDeclaration.DefaultConverter(adapter, kind);
    }

    private static @Nullable TypeAdapter defaultAdapter(DefaultKind kind, JvmType first) {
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

    private static boolean allStrings(List<JvmType> params) {
        for (JvmType param : params) {
            if (!erased(param).equals("java.lang.String")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStringMap(JvmType type) {
        if (!erased(type).equals("java.util.Map") || type.arguments().size() != 2) {
            return false;
        }
        return erased(type.arguments().get(0)).equals("java.lang.String")
                && erased(type.arguments().get(1)).equals("java.lang.String");
    }

    private static boolean isListOfString(JvmType type) {
        JvmType element = listElement(type);
        return element != null && erased(element).equals("java.lang.String");
    }

    private static boolean isListOfStringMap(JvmType type) {
        JvmType element = listElement(type);
        return element != null && isStringMap(element);
    }

    private static boolean isListOfStringList(JvmType type) {
        JvmType element = listElement(type);
        return element != null && isListOfString(element);
    }

    private static @Nullable JvmType listElement(JvmType type) {
        return erased(type).equals("java.util.List") && type.arguments().size() == 1 ? type.arguments().get(0) : null;
    }

    private static JvmType listOf(JvmType element) {
        JvmType boxed = element.kind() == JvmType.Kind.PRIMITIVE
                ? new JvmType(JvmType.Kind.CLASS, BOXED.getOrDefault(element.name(), element.name()), List.of(), null)
                : element;
        return new JvmType(JvmType.Kind.CLASS, "java.util.List", List.of(boxed), null);
    }

    /** The erased type's canonical name, such as {@code java.util.Map} or {@code com.acme.Cart.Line}. */
    private static String erased(JvmType type) {
        JvmType component = type.component();
        return switch (type.kind()) {
            case CLASS -> type.name().replace('$', '.');
            case ARRAY -> (component == null ? "" : erased(component)) + "[]";
            case TYPE_VARIABLE, WILDCARD -> type.arguments().isEmpty() ? "java.lang.Object"
                    : erased(type.arguments().get(0));
            case PRIMITIVE, VOID, UNRESOLVED -> type.name();
        };
    }

    private static String simpleType(JvmType type) {
        String full = erased(type);
        int dot = full.lastIndexOf('.');
        return dot >= 0 ? full.substring(dot + 1) : full;
    }
}
