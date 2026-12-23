package io.pickleflow.indexer;

import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.TagDefinition;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.MethodParameterInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads glue, converters, hooks, observers, and {@code @Meta} tags from a Jandex {@link IndexView} (Java, Kotlin,
 * Groovy, Scala, and cross-module {@code META-INF/jandex.idx} dependencies alike).
 */
final class JandexGlueReader {

    static final String STEP = "io.pickleflow.glue.annotation.api.Step";
    static final String AROUND = "io.pickleflow.glue.annotation.api.Around";
    static final String WHERE = "io.pickleflow.glue.annotation.api.Where";
    static final String EXECUTION = "io.pickleflow.platform.api.Execution";
    static final String MIDDLEWARE = "io.pickleflow.platform.api.Middleware";
    static final String CONFIGURER = "io.pickleflow.platform.api.Configurer";
    static final String POLICY_BY = "io.pickleflow.indexer.api.PolicyBy";
    static final String CONFIGURED_BY = "io.pickleflow.indexer.api.ConfiguredBy";
    static final String SHARED_RESOURCE = "io.pickleflow.indexer.api.SharedResource";
    static final String GROUP = "io.pickleflow.indexer.api.Group";
    static final String GLUE = "io.pickleflow.glue.annotation.api.Glue";
    static final String OBSERVER = "io.pickleflow.glue.annotation.api.Observer";
    static final String EVENT = "io.pickleflow.platform.api.Event";
    static final String PARAMETER_TYPE = "io.pickleflow.glue.annotation.api.ParameterType";
    static final String DATA_TABLE_TYPE = "io.pickleflow.glue.annotation.api.DataTableType";
    static final String DOC_STRING_TYPE = "io.pickleflow.glue.annotation.api.DocStringType";
    static final String DEFAULT_CONVERTER = "io.pickleflow.glue.annotation.api.DefaultConverter";
    static final String TRANSPOSE = "io.pickleflow.glue.annotation.api.Transpose";
    static final String DATA_TABLE = "io.pickleflow.gherkin.model.DataTable";
    static final String DOC_STRING = "io.pickleflow.gherkin.model.DocString";

    private static final DotName GLUE_NAME = DotName.createSimple(GLUE);
    private static final DotName WHERE_NAME = DotName.createSimple(WHERE);
    private static final DotName OBSERVER_NAME = DotName.createSimple(OBSERVER);
    private static final DotName PARAMETER_TYPE_NAME = DotName.createSimple(PARAMETER_TYPE);
    private static final DotName DATA_TABLE_TYPE_NAME = DotName.createSimple(DATA_TABLE_TYPE);
    private static final DotName DOC_STRING_TYPE_NAME = DotName.createSimple(DOC_STRING_TYPE);
    private static final DotName DEFAULT_CONVERTER_NAME = DotName.createSimple(DEFAULT_CONVERTER);
    private static final DotName TRANSPOSE_NAME = DotName.createSimple(TRANSPOSE);
    private static final DotName POLICY_BY_NAME = DotName.createSimple(POLICY_BY);
    private static final DotName SHARED_RESOURCE_NAME = DotName.createSimple(SHARED_RESOURCE);
    private static final DotName GROUP_NAME = DotName.createSimple(GROUP);

    static final Set<String> SCOPES = Set.of("run", "feature", "rule", "scenario");
    static final String RUN = "run";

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

    private static final Map<String, String> BOXED = Map.of(
            "boolean", "java.lang.Boolean",
            "byte", "java.lang.Byte",
            "short", "java.lang.Short",
            "char", "java.lang.Character",
            "int", "java.lang.Integer",
            "long", "java.lang.Long",
            "float", "java.lang.Float",
            "double", "java.lang.Double");

    /** What a converter method converts. */
    enum ConverterKind { PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT }

    /** What a step method accepts after its captures. */
    enum Block { NONE, DATA_TABLE, DOC_STRING, ANY }

    record Reach(String visibility, String packageName) {
        boolean reaches(String featurePackage) {
            return !visibility.equals("PACKAGE") || packageName.equals(featurePackage);
        }

        boolean overlaps(Reach other) {
            return !visibility.equals("PACKAGE") || !other.visibility.equals("PACKAGE")
                    || packageName.equals(other.packageName);
        }

        boolean covers(Reach target) {
            return !visibility.equals("PACKAGE")
                    || (target.visibility.equals("PACKAGE") && packageName.equals(target.packageName));
        }

        @Nullable String featurePackage() {
            return visibility.equals("PACKAGE") ? packageName : null;
        }
    }

    record Converter(ClassInfo owner, MethodInfo method, ConverterKind kind, String bridgeMethod,
                     Type type, List<String> contentTypes, Reach reach,
                     @Nullable ParameterTypeSchema parameterType, BytecodeGlueSource.DataTableInput dataTableInput,
                     BytecodeGlueSource.@Nullable TypeAdapter defaultAdapter,
                     BytecodeGlueSource.DefaultKind defaultKind) {

        boolean isStatic() {
            return Modifier.isStatic(method.flags());
        }

        boolean converts(@Nullable String contentType) {
            String normalized = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
            return contentTypes.isEmpty() ? normalized.isEmpty() : contentTypes.contains(normalized);
        }
    }

    sealed interface Conversion {
        record Raw() implements Conversion {}

        record Parsed(String call) implements Conversion {}

        record Converted(Converter converter) implements Conversion {}

        record Defaulted(Converter converter, int parameter) implements Conversion {}
    }

    record Defaults(@Nullable Converter any, @Nullable Converter parameter,
                    @Nullable Converter tableEntry, @Nullable Converter tableCell) {
        @Nullable Converter forCapture() {
            return parameter != null ? parameter : any;
        }

        @Nullable Converter forTable() {
            if (tableEntry != null) {
                return tableEntry;
            }
            return any != null ? any : tableCell;
        }

        @Nullable Converter forDocString() {
            return any;
        }
    }

    record TableConversion(boolean transpose, @Nullable Converter converter, @Nullable Converter defaultConverter,
                           BytecodeGlueSource.@Nullable TypeAdapter adapter) {}

    record DocConversion(boolean asIs, List<Converter> converters, @Nullable Converter defaultConverter,
                         BytecodeGlueSource.@Nullable TypeAdapter adapter) {}

    record GlueStep(ClassInfo owner, MethodInfo method, StepType stepType, List<Conversion> conversions,
                    Block block, @Nullable TableConversion table, @Nullable DocConversion docString,
                    String bridgeMethod, GlueFilter filter, Reach reach) {

        boolean isStatic() {
            return Modifier.isStatic(method.flags());
        }

        List<Converter> converters() {
            Set<Converter> found = new LinkedHashSet<>();
            for (Conversion conversion : conversions) {
                if (conversion instanceof Conversion.Converted converted) {
                    found.add(converted.converter());
                } else if (conversion instanceof Conversion.Defaulted defaulted) {
                    found.add(defaulted.converter());
                }
            }
            if (table != null) {
                if (table.converter() != null) {
                    found.add(table.converter());
                }
                if (table.defaultConverter() != null) {
                    found.add(table.defaultConverter());
                }
            }
            if (docString != null) {
                found.addAll(docString.converters());
                if (docString.defaultConverter() != null) {
                    found.add(docString.defaultConverter());
                }
            }
            return List.copyOf(found);
        }

        boolean needsParameterTypes() {
            return conversions.stream().anyMatch(Conversion.Defaulted.class::isInstance)
                    || (table != null && table.converter() == null && table.defaultConverter() != null)
                    || (docString != null && docString.defaultConverter() != null);
        }

        @Nullable List<String> docStringTypes() {
            if (docString == null || docString.asIs() || docString.adapter() != null
                    || docString.defaultConverter() != null) {
                return null;
            }
            Set<String> types = new LinkedHashSet<>();
            for (Converter converter : docString.converters()) {
                if (converter.contentTypes().isEmpty()) {
                    types.add("");
                } else {
                    converter.contentTypes().forEach(t -> types.add(t.toLowerCase(Locale.ROOT)));
                }
            }
            return List.copyOf(types);
        }
    }

    record GlueObserver(ClassInfo owner, MethodInfo method, Type event, int order, String bridgeMethod, Reach reach) {
        boolean isStatic() {
            return Modifier.isStatic(method.flags());
        }
    }

    record GlueAround(ClassInfo owner, MethodInfo method, String scope, int order, String bridgeMethod,
                      GlueFilter filter, Reach reach, BytecodeGlueSource.HookPhase phase,
                      BytecodeGlueSource.HookParameter parameter) {
        String displayName() {
            return owner.simpleName() + "." + method.name();
        }

        boolean isStatic() {
            return Modifier.isStatic(method.flags());
        }
    }

    record Policy(ClassInfo middleware, int order, GlueFilter filter) {}

    record Configurer(ClassInfo implementation, int order, GlueFilter filter, boolean takesTag) {}

    record TagDeclaration(TagType type, ClassInfo info, TagDefinition.@Nullable Resource resource,
                          TagDefinition.@Nullable Pool pool, @Nullable Policy policy, List<Configurer> configurers) {}

    record Glue(List<GlueStep> steps, List<Converter> converters, List<GlueAround> arounds,
                List<GlueObserver> observers, List<TagDeclaration> tags, List<ClassInfo> localGlue,
                List<ClassInfo> localTags, List<Configurer> configurers) {

        List<ParameterTypeSchema> parameterTypes(String featurePackage) {
            Map<String, ParameterTypeSchema> types = new LinkedHashMap<>();
            for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
                types.put(builtIn.placeholder(), builtIn);
            }
            for (Converter converter : converters) {
                if (converter.kind() == ConverterKind.PARAMETER_TYPE && converter.parameterType() != null
                        && converter.reach().reaches(featurePackage)) {
                    types.put(converter.parameterType().placeholder(), converter.parameterType());
                }
            }
            return List.copyOf(types.values());
        }

        List<String> docStringTypes(String featurePackage) {
            Set<String> types = new LinkedHashSet<>();
            for (Converter converter : converters) {
                if (converter.kind() == ConverterKind.DOC_STRING_TYPE && converter.reach().reaches(featurePackage)) {
                    types.addAll(converter.contentTypes());
                }
            }
            return List.copyOf(types);
        }
    }

    record Problem(JvmProblem code, String diagnosticCode, @Nullable ClassInfo owner, @Nullable MethodInfo method,
                   String message, Map<String, String> arguments, Map<String, List<String>> lists) {
        Problem(JvmProblem code, @Nullable ClassInfo owner, @Nullable MethodInfo method, String message) {
            this(code, code.code(), owner, method, message, Map.of(), Map.of());
        }
    }

    private record ReachConverters(List<Converter> visibleConverters, Map<String, Converter> byPlaceholder,
                                   Map<String, Converter> tableByReturn, Map<String, List<Converter>> docsByReturn,
                                   List<ParameterTypeSchema> parameterTypes, Defaults defaults,
                                   StepMatcher.Notation notation) {}

    private final IndexView index;
    private final JandexAnnotationModel annotations;
    private final JandexTagTypes tagTypes;
    private final List<BytecodeGlueSource> glueSources;
    private final IdentityHashMap<BytecodeGlueSource, BytecodeGlueSource.Context> sourceContexts =
            new IdentityHashMap<>();
    private final Map<DotName, String> externalProjects;
    private final String thisProject;
    private final List<Problem> problems = new ArrayList<>();
    private final Map<DotName, @Nullable TagType> tagTypesByName = new HashMap<>();
    private final Map<DotName, Reach> reachCache = new HashMap<>();
    private final Map<DotName, Map<String, List<String>>> sortedSignaturesByType = new HashMap<>();
    private final IdentityHashMap<MethodInfo, Integer> bindings = new IdentityHashMap<>();
    private final Set<MethodInfo> claimed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<String, List<Converter>> parameterTypesByPlaceholder = new HashMap<>();
    private final Map<String, List<Converter>> dataTableTypesByReturn = new HashMap<>();
    private final Map<String, List<Converter>> docStringTypesByContentType = new HashMap<>();
    private final Map<BytecodeGlueSource.DefaultKind, List<Converter>> defaultsByKind =
            new EnumMap<>(BytecodeGlueSource.DefaultKind.class);
    private final Map<Reach, ReachConverters> convertersByReach = new HashMap<>();
    private @Nullable ReachConverters globalConverters;
    private boolean hasPackageConverters;
    private boolean failed;

    JandexGlueReader(IndexView index, Map<DotName, String> externalProjects, String thisProject,
                     List<BytecodeGlueSource> glueSources) {
        this(index, externalProjects, thisProject, glueSources, null);
    }

    JandexGlueReader(IndexView index, Map<DotName, String> externalProjects, String thisProject,
                     List<BytecodeGlueSource> glueSources,
                     JandexAnnotationModel.@Nullable ClassBytesLookup lookup) {
        this.index = index;
        this.annotations = new JandexAnnotationModel(index, lookup);
        this.tagTypes = new JandexTagTypes(index, annotations);
        this.externalProjects = externalProjects;
        this.thisProject = thisProject;
        this.glueSources = List.copyOf(glueSources);
        for (BytecodeGlueSource source : this.glueSources) {
            CodeCatalog catalog = source.problemCodes();
            sourceContexts.put(source, context(catalog));
        }
    }

    List<Problem> problems() {
        return List.copyOf(problems);
    }

    boolean failed() {
        return failed;
    }

    Glue read(Set<DotName> localClasses) {
        Set<ClassInfo> all = new LinkedHashSet<>(index.getKnownClasses());
        List<ClassInfo> glueTypes = new ArrayList<>(all);
        glueTypes.sort(Comparator.comparing(info -> info.name().toString()));

        for (ClassInfo type : glueTypes) {
            if (localClasses.contains(type.name()) && type.isAnnotation()) {
                validateWhereAliases(type);
            }
        }

        List<TagDeclaration> tags = readTags(glueTypes);
        List<Converter> converters = readConverters(glueTypes);
        this.hasPackageConverters = converters.stream()
                .anyMatch(c -> c.reach().visibility().equals("PACKAGE"));
        List<GlueStep> steps = readSteps(glueTypes, converters);
        List<GlueAround> arounds = readArounds(glueTypes);
        List<GlueObserver> observers = readObservers(glueTypes);
        List<Configurer> configurers = readConfigured(glueTypes);

        Set<DotName> localGlueNames = new LinkedHashSet<>();
        steps.forEach(s -> localGlueNames.add(s.owner().name()));
        converters.forEach(c -> localGlueNames.add(c.owner().name()));
        arounds.forEach(a -> localGlueNames.add(a.owner().name()));
        observers.forEach(o -> localGlueNames.add(o.owner().name()));
        localGlueNames.retainAll(localClasses);

        List<ClassInfo> localGlue = new ArrayList<>(localGlueNames.size());
        for (DotName name : localGlueNames) {
            ClassInfo info = index.getClassByName(name);
            if (info != null) {
                localGlue.add(info);
            }
        }
        List<ClassInfo> localTags = tags.stream()
                .map(TagDeclaration::info)
                .filter(info -> localClasses.contains(info.name()))
                .toList();

        return new Glue(List.copyOf(steps), List.copyOf(converters), List.copyOf(arounds), List.copyOf(observers),
                List.copyOf(tags), List.copyOf(localGlue), localTags, List.copyOf(configurers));
    }

    private void validateWhereAliases(ClassInfo type) {
        if (!metaAnnotatedWithWhere(type, new HashSet<>())) {
            return;
        }
        for (AnnotationModel.Member member : annotations.attributes(type)) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
            if (alias == null || !WHERE.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if ("value".equals(target) && !member.hasDefault()) {
                MethodInfo method = type.method(member.name());
                report(JvmProblem.WHERE_MEMBER_DEFAULT_MISSING, type, method,
                        "@" + type.simpleName() + "." + member.name()
                        + "() overrides @Where.value() and must declare a default");
            }
        }
    }

    private boolean metaAnnotatedWithWhere(ClassInfo type, Set<DotName> seen) {
        if (!seen.add(type.name())) {
            return false;
        }
        for (AnnotationInstance annotation : type.declaredAnnotations()) {
            String name = annotation.name().toString();
            if (WHERE.equals(name)) {
                return true;
            }
            if (name.startsWith("java.lang.annotation.")) {
                continue;
            }
            ClassInfo annType = index.getClassByName(annotation.name());
            if (annType != null && metaAnnotatedWithWhere(annType, seen)) {
                return true;
            }
        }
        return false;
    }

    private List<TagDeclaration> readTags(List<ClassInfo> glueTypes) {
        List<TagDeclaration> tags = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            TagType tagType = tagType(type);
            if (tagType == null) {
                continue;
            }
            AnnotationInstance policyBy = type.declaredAnnotation(POLICY_BY_NAME);
            List<AnnotationInstance> configuredBy = configuredByAnnotations(type);
            Filter filter = policyBy != null || !configuredBy.isEmpty() ? tagFilter(type) : null;
            boolean filterRead = filter == null || !filter.failed();
            GlueFilter tagFilter = filter != null ? filter.data() : GlueFilter.NONE;
            Policy policy = policyBy != null && filterRead ? policy(type, policyBy, tagFilter) : null;
            List<Configurer> configurers = filterRead ? configurers(type, null, type, configuredBy, tagFilter)
                    : List.of();
            TagDefinition.Resource resource = resource(type);
            TagDefinition.Pool pool;
            try {
                pool = pool(type);
            } catch (IllegalArgumentException e) {
                if (!externalProjects.containsKey(type.name())) {
                    report(JvmProblem.TAG_POOL_INVALID, type, null, String.valueOf(e.getMessage()));
                }
                continue;
            }
            if ((policyBy == null || policy != null) && (configuredBy.isEmpty() || !configurers.isEmpty())) {
                tags.add(new TagDeclaration(tagType, type, resource, pool, policy, configurers));
            }
        }
        return tags;
    }

    private List<Configurer> readConfigured(List<ClassInfo> glueTypes) {
        List<Configurer> configured = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            if (type.isAnnotation() || !visible(type)) {
                continue;
            }
            addConfigured(type, null, type, configured);
            for (MethodInfo method : declaredMethods(type)) {
                addConfigured(type, method, method, configured);
            }
        }
        return configured;
    }

    private void addConfigured(ClassInfo owner, @Nullable MethodInfo method, AnnotationTarget target,
                               List<Configurer> configured) {
        List<AnnotationInstance> bindings = configuredByAnnotations(target);
        if (bindings.isEmpty()) {
            return;
        }
        Filter filter = filter(owner, method);
        if (!filter.failed()) {
            configured.addAll(configurers(owner, method, null, bindings, filter.data()));
        }
    }

    private List<AnnotationInstance> configuredByAnnotations(AnnotationTarget target) {
        List<AnnotationInstance> found = new ArrayList<>();
        collectConfiguredBy(target, found, new HashSet<>());
        return found;
    }

    private void collectConfiguredBy(AnnotationTarget target, List<AnnotationInstance> found, Set<DotName> seen) {
        for (AnnotationInstance annotation : JandexAnnotationModel.annotationsOf(target)) {
            String name = annotation.name().toString();
            if (name.equals(CONFIGURED_BY)) {
                found.add(annotation);
            } else if (name.equals(CONFIGURED_BY + ".List") || name.equals(CONFIGURED_BY + "$List")) {
                found.addAll(annotations.repeatedAnnotations(annotation));
            } else if (!name.startsWith("java.lang.annotation.") && seen.add(annotation.name())) {
                ClassInfo composed = index.getClassByName(annotation.name());
                if (composed != null && tagType(composed) == null) {
                    collectConfiguredBy(composed, found, seen);
                }
            }
        }
    }

    private List<Converter> readConverters(List<ClassInfo> glueTypes) {
        List<Converter> read = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            if (!visible(type) || type.isAnnotation()) {
                continue;
            }
            for (MethodInfo method : declaredMethods(type)) {
                Converter converter = readConverter(type, method);
                List<BytecodeGlueSource.ConverterDeclaration> contributed = contribution(type, method).converters();
                if (converter != null) {
                    if (!contributed.isEmpty()) {
                        report(JvmProblem.CONVERTER_ROLES, type, method,
                                "a method converts one way: it cannot declare multiple converter annotations");
                        continue;
                    }
                    read.add(converter);
                    claimed.add(method);
                } else if (!contributed.isEmpty()) {
                    boolean readAny = false;
                    for (BytecodeGlueSource.ConverterDeclaration declaration : contributed) {
                        Converter fromSource = readContributedConverter(type, method, declaration);
                        if (fromSource != null) {
                            read.add(fromSource);
                            readAny = true;
                        }
                    }
                    if (readAny) {
                        claimed.add(method);
                    }
                }
            }
        }
        return read;
    }

    private @Nullable Converter readConverter(ClassInfo owner, MethodInfo method) {
        AnnotationInstance parameterType = method.declaredAnnotation(PARAMETER_TYPE_NAME);
        AnnotationInstance dataTableType = method.declaredAnnotation(DATA_TABLE_TYPE_NAME);
        AnnotationInstance docStringType = method.declaredAnnotation(DOC_STRING_TYPE_NAME);
        AnnotationInstance defaultConverter = method.declaredAnnotation(DEFAULT_CONVERTER_NAME);
        int kinds = (parameterType != null ? 1 : 0) + (dataTableType != null ? 1 : 0)
                + (docStringType != null ? 1 : 0) + (defaultConverter != null ? 1 : 0);
        if (kinds == 0) {
            return null;
        }
        if (kinds > 1) {
            report(JvmProblem.CONVERTER_ROLES, owner, method,
                    "a method converts one way: it cannot be more than one of @ParameterType, @DataTableType, "
                    + "@DocStringType and @DefaultConverter");
            return null;
        }
        if (!callable(owner, method, "converter")) {
            return null;
        }
        Type returned = method.returnType();
        if (returned.kind() == Type.Kind.VOID) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reach(owner);
        List<Type> params = method.parameterTypes();
        if (parameterType != null) {
            if (params.size() != 1 || !isType(params.get(0), "java.lang.String")) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @ParameterType method takes the captured value, a String");
                return null;
            }
            Map<String, Object> values = annotations.values(parameterType);
            String placeholder = values.get("value") instanceof String text ? text : "";
            if (hasDuplicateParameterType(owner, method, placeholder, reach)) {
                return null;
            }
            ParameterTypeSchema schema;
            try {
                schema = new ParameterTypeSchema(placeholder,
                        JandexAnnotationModel.strings(values.get("regexps")),
                        values.get("valueGroup") instanceof Integer group ? group : 0,
                        values.get("escape") instanceof String escape ? escape : "",
                        JandexAnnotationModel.simpleType(returned),
                        values.get("description") instanceof String description ? description : "",
                        values.get("example") instanceof String example ? example : "");
            } catch (IllegalArgumentException e) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method, String.valueOf(e.getMessage()));
                return null;
            }
            Converter converter = new Converter(owner, method, ConverterKind.PARAMETER_TYPE, bridgeName(owner, method),
                    returned, List.of(), reach, schema, new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null,
                    BytecodeGlueSource.DefaultKind.ANY);
            indexConverter(converter);
            return converter;
        }
        if (dataTableType != null) {
            if (params.size() != 1 || !isType(params.get(0), DATA_TABLE)) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @DataTableType method takes the DataTable");
                return null;
            }
            if (hasDuplicateDataTableType(owner, method, returned, reach)) {
                return null;
            }
            Converter converter = new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE, bridgeName(owner, method),
                    returned, List.of(), reach, null, new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null,
                    BytecodeGlueSource.DefaultKind.ANY);
            indexConverter(converter);
            return converter;
        }
        if (docStringType != null) {
            if (params.size() != 1 || !isType(params.get(0), "java.lang.String")) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @DocStringType method takes the DocString's body, a String");
                return null;
            }
            List<String> contentTypes = new ArrayList<>();
            for (String contentType : JandexAnnotationModel.strings(annotations.values(docStringType).get("value"))) {
                String normalized = contentType.strip().toLowerCase(Locale.ROOT);
                if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                    contentTypes.add(normalized);
                }
            }
            if (hasDuplicateDocStringType(owner, method, returned, contentTypes, reach)) {
                return null;
            }
            Converter converter = new Converter(owner, method, ConverterKind.DOC_STRING_TYPE, bridgeName(owner, method),
                    returned, List.copyOf(contentTypes), reach, null,
                    new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null, BytecodeGlueSource.DefaultKind.ANY);
            indexConverter(converter);
            return converter;
        }
        if (params.size() != 2 || !isType(params.get(0), "java.lang.Object")
                || !isType(params.get(1), "java.lang.reflect.Type")) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        if (hasDuplicateDefault(owner, method, BytecodeGlueSource.DefaultKind.ANY, reach)) {
            return null;
        }
        Converter converter = new Converter(owner, method, ConverterKind.DEFAULT, bridgeName(owner, method), returned,
                List.of(), reach, null, new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null,
                BytecodeGlueSource.DefaultKind.ANY);
        indexConverter(converter);
        return converter;
    }

    private @Nullable Converter readContributedConverter(ClassInfo owner, MethodInfo method,
                                                         BytecodeGlueSource.ConverterDeclaration declaration) {
        if (!callable(owner, method, "converter")) {
            return null;
        }
        Type returned = method.returnType();
        if (returned.kind() == Type.Kind.VOID) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reach(owner);
        return switch (declaration) {
            case BytecodeGlueSource.ConverterDeclaration.ParameterType pt -> {
                if (hasDuplicateParameterType(owner, method, pt.schema().placeholder(), reach)) {
                    yield null;
                }
                Converter converter = new Converter(owner, method, ConverterKind.PARAMETER_TYPE,
                        bridgeName(owner, method), pt.targetType(), List.of(), reach, pt.schema(),
                        new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null,
                        BytecodeGlueSource.DefaultKind.ANY);
                indexConverter(converter);
                yield converter;
            }
            case BytecodeGlueSource.ConverterDeclaration.DataTableType dt -> {
                if (hasDuplicateDataTableType(owner, method, dt.targetType(), reach)) {
                    yield null;
                }
                Converter converter = new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE,
                        bridgeName(owner, method), dt.targetType(), List.of(), reach, null, dt.input(), null,
                        BytecodeGlueSource.DefaultKind.ANY);
                indexConverter(converter);
                yield converter;
            }
            case BytecodeGlueSource.ConverterDeclaration.DocStringType ds -> {
                if (hasDuplicateDocStringType(owner, method, ds.targetType(), ds.contentTypes(), reach)) {
                    yield null;
                }
                Converter converter = new Converter(owner, method, ConverterKind.DOC_STRING_TYPE,
                        bridgeName(owner, method), ds.targetType(), ds.contentTypes(), reach, null,
                        new BytecodeGlueSource.DataTableInput.PickleFlowTable(), null,
                        BytecodeGlueSource.DefaultKind.ANY);
                indexConverter(converter);
                yield converter;
            }
            case BytecodeGlueSource.ConverterDeclaration.DefaultConverter dc -> {
                if (hasDuplicateDefault(owner, method, dc.kind(), reach)) {
                    yield null;
                }
                Converter converter = new Converter(owner, method, ConverterKind.DEFAULT, bridgeName(owner, method),
                        returned, List.of(), reach, null, new BytecodeGlueSource.DataTableInput.PickleFlowTable(),
                        dc.adapter(), dc.kind());
                indexConverter(converter);
                yield converter;
            }
        };
    }

    private void indexConverter(Converter converter) {
        switch (converter.kind()) {
            case PARAMETER_TYPE -> {
                ParameterTypeSchema schema = converter.parameterType();
                if (schema != null) {
                    parameterTypesByPlaceholder.computeIfAbsent(schema.placeholder(), k -> new ArrayList<>())
                            .add(converter);
                }
            }
            case DATA_TABLE_TYPE -> dataTableTypesByReturn
                    .computeIfAbsent(JandexAnnotationModel.erased(converter.type()), k -> new ArrayList<>())
                    .add(converter);
            case DOC_STRING_TYPE -> {
                List<String> keys = converter.contentTypes().isEmpty() ? List.of("") : converter.contentTypes();
                for (String key : keys) {
                    docStringTypesByContentType.computeIfAbsent(key, k -> new ArrayList<>()).add(converter);
                }
            }
            case DEFAULT -> defaultsByKind.computeIfAbsent(converter.defaultKind(), k -> new ArrayList<>())
                    .add(converter);
        }
    }

    private boolean hasDuplicateDefault(ClassInfo owner, MethodInfo method, BytecodeGlueSource.DefaultKind kind,
                                        Reach reach) {
        for (Converter other : defaultsByKind.getOrDefault(kind, List.of())) {
            if (other.reach().overlaps(reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "there is one @DefaultConverter, " + other.owner().simpleName() + "." + other.method().name());
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateParameterType(ClassInfo owner, MethodInfo method, String placeholder, Reach reach) {
        for (Converter other : parameterTypesByPlaceholder.getOrDefault(placeholder, List.of())) {
            if (other.reach().overlaps(reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "parameter type " + placeholder + " is declared twice, also by "
                        + other.owner().simpleName() + "." + other.method().name());
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDataTableType(ClassInfo owner, MethodInfo method, Type targetType, Reach reach) {
        String key = JandexAnnotationModel.erased(targetType);
        for (Converter other : dataTableTypesByReturn.getOrDefault(key, List.of())) {
            if (sameType(other.type(), targetType) && other.reach().overlaps(reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "two @DataTableType methods convert into " + targetType + ", also "
                        + other.owner().simpleName() + "." + other.method().name());
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDocStringType(ClassInfo owner, MethodInfo method, Type targetType,
                                              List<String> contentTypes, Reach reach) {
        List<String> keys = contentTypes.isEmpty() ? List.of("") : contentTypes;
        for (String key : keys) {
            for (Converter other : docStringTypesByContentType.getOrDefault(key, List.of())) {
                if (sameType(other.type(), targetType) && other.reach().overlaps(reach)) {
                    report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                            "two @DocStringType methods convert the same content type into " + targetType
                            + ", also " + other.owner().simpleName() + "." + other.method().name());
                    return true;
                }
            }
        }
        return false;
    }

    private List<GlueStep> readSteps(List<ClassInfo> glueTypes, List<Converter> allConverters) {
        List<GlueStep> steps = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            if (!visible(type) || type.isAnnotation()) {
                continue;
            }
            for (MethodInfo method : declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (AnnotationInstance annotation : method.declaredAnnotations()) {
                    ComposedAnnotations.collectBindings(annotations, annotation, STEP, collected);
                }
                List<BytecodeGlueSource.StepDeclaration> contributed = contribution(type, method).steps();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !callable(type, method, "step")
                        || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    GlueStep step = step(type, method, binding, allConverters);
                    if (step != null) {
                        steps.add(step);
                    }
                }
                for (BytecodeGlueSource.StepDeclaration declaration : contributed) {
                    GlueStep step = step(type, method, declaration.kind(), declaration.pattern(),
                            declaration.patternKind(), declaration.description(), declaration.deprecatedReason(),
                            allConverters);
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }
        }
        return steps;
    }

    private @Nullable GlueStep step(ClassInfo owner, MethodInfo method, Map<String, Object> binding,
                                    List<Converter> allConverters) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        StepType.Kind kind = JandexAnnotationModel.enumValue(StepType.Kind.class, binding.get("kind"),
                StepType.Kind.ANY);
        StepType.PatternKind patternKind = JandexAnnotationModel.enumValue(StepType.PatternKind.class,
                binding.get("patternKind"), StepType.PatternKind.EXPRESSION);
        String deprecated = binding.get("deprecated") instanceof String text ? text : "";
        String description = binding.get("description") instanceof String text ? text : "";
        return step(owner, method, kind, pattern, patternKind, description, deprecated, allConverters);
    }

    private @Nullable GlueStep step(ClassInfo owner, MethodInfo method, StepType.Kind kind, String rawPattern,
                                    StepType.PatternKind patternKind, String description, String rawDeprecated,
                                    List<Converter> allConverters) {
        Reach stepReach = reach(owner);
        ReachConverters visible = reachConverters(stepReach, allConverters);
        String pattern = rawPattern.strip();
        if (pattern.isEmpty()) {
            report(JvmProblem.STEP_PATTERN_MISSING, owner, method, "a step definition needs a pattern");
            return null;
        }
        List<String> captures;
        try {
            captures = visible.notation().captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""));
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_PATTERN_INVALID, owner, method,
                    "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage());
            return null;
        }
        List<Type> params = method.parameterTypes();
        if (params.size() != captures.size() && params.size() != captures.size() + 1) {
            report(JvmProblem.STEP_PARAMETER_COUNT, owner, method,
                    "it takes " + params.size() + " parameters, but \"" + pattern + "\" captures " + captures.size());
            return null;
        }
        List<Conversion> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(params.size());
        for (int i = 0; i < captures.size(); i++) {
            Type paramType = params.get(i);
            String paramName = parameterName(method, i);
            Conversion conversion = captureConversion(captures.get(i), paramType, i, visible);
            if (conversion == null) {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "parameter '" + paramName + "' is " + paramType + ", which "
                        + (captures.get(i).isEmpty() ? "a regular expression group (a String)" : captures.get(i))
                        + " cannot become without a @DefaultConverter");
                return null;
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(paramName, JandexAnnotationModel.simpleType(paramType)));
        }
        Block block = Block.NONE;
        TableConversion table = null;
        DocConversion docString = null;
        if (params.size() == captures.size() + 1) {
            int last = params.size() - 1;
            BlockResolution resolved = resolveBlock(owner, method, last, pattern, visible);
            if (resolved == null) {
                return null;
            }
            block = resolved.block();
            table = resolved.table();
            docString = resolved.docString();
            stepParameters.add(StepType.Parameter.of(parameterName(method, last),
                    JandexAnnotationModel.simpleType(params.get(last))));
        }
        String deprecated = rawDeprecated;
        if (deprecated.isEmpty()
                && method.declaredAnnotation(DotName.createSimple(ComposedAnnotations.DEPRECATED)) != null) {
            deprecated = "Deprecated";
        }
        StepType.Argument argument = switch (block) {
            case NONE -> StepType.Argument.NONE;
            case DATA_TABLE -> StepType.Argument.DATA_TABLE;
            case DOC_STRING -> StepType.Argument.DOC_STRING;
            case ANY -> StepType.Argument.ANY;
        };
        Filter filter = filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        String bridgeMethod = bridgeName(owner, method);
        String id = owner.name() + "#" + bridgeMethod;
        try {
            StepType stepType = new StepType(id, kind, pattern, patternKind, stepParameters, argument, description,
                    deprecated, filter.where());
            return new GlueStep(owner, method, stepType, List.copyOf(conversions), block, table, docString,
                    bridgeMethod, filter.data(), stepReach);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_DEFINITION_INVALID, owner, method, String.valueOf(e.getMessage()));
            return null;
        }
    }

    private static @Nullable Conversion captureConversion(String placeholder, Type type, int index,
                                                          ReachConverters visible) {
        Converter declared = visible.byPlaceholder().get(placeholder);
        if (declared != null && sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted(declared);
        }
        if (isType(type, "java.lang.String")) {
            return new Conversion.Raw();
        }
        if (declared == null) {
            String declaredType = visible.parameterTypes().stream()
                    .filter(pt -> pt.placeholder().equals(placeholder))
                    .map(ParameterTypeSchema::type)
                    .findFirst()
                    .orElse("");
            Map<String, String> parsers = PARSERS.get(declaredType);
            String call = parsers != null ? parsers.get(JandexAnnotationModel.erased(type)) : null;
            if (call != null) {
                return new Conversion.Parsed(call);
            }
        }
        Converter def = visible.defaults().forCapture();
        return def != null ? new Conversion.Defaulted(def, index) : null;
    }

    private record BlockResolution(Block block, @Nullable TableConversion table, @Nullable DocConversion docString) {}

    private @Nullable BlockResolution resolveBlock(ClassInfo owner, MethodInfo method, int lastIndex, String pattern,
                                                   ReachConverters visible) {
        Type type = method.parameterType(lastIndex);
        boolean isPfTable = isType(type, DATA_TABLE);
        boolean isPfDoc = isType(type, DOC_STRING);
        BytecodeGlueSource.TypeAdapter tableAdapter = isPfTable ? null : findDataTableAdapter(type);
        BytecodeGlueSource.TypeAdapter docAdapter = isPfDoc ? null : findDocStringAdapter(type);
        boolean isDataTable = isPfTable || tableAdapter != null;
        boolean isDocString = isPfDoc || docAdapter != null;
        boolean transpose = hasParameterAnnotation(method, lastIndex, TRANSPOSE_NAME)
                || isTransposed(method.parameters().get(lastIndex));
        String erased = JandexAnnotationModel.erased(type);
        Converter tableConverter = visible.tableByReturn().get(erased);
        if (tableConverter != null && !sameType(tableConverter.type(), type)) {
            tableConverter = visible.visibleConverters().stream()
                    .filter(c -> c.kind() == ConverterKind.DATA_TABLE_TYPE && sameType(c.type(), type))
                    .findFirst()
                    .orElse(null);
        }
        List<Converter> docConverters = visible.docsByReturn().getOrDefault(erased, List.of()).stream()
                .filter(c -> sameType(c.type(), type))
                .toList();
        Converter tableDefault = tableDefault(type, visible.defaults());
        Converter docDefault = visible.defaults().forDocString();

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
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "@Transpose transposes a DataTable, not a DocString");
            } else if (transpose) {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "its last parameter, of type " + type + ", takes a transposed DataTable, which needs a "
                        + "@DataTableType or a @DefaultConverter");
            } else {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "its last parameter, of type " + type + ", is no capture of \"" + pattern + "\"; as a table "
                        + "or DocString it needs a @DataTableType, a @DocStringType or a @DefaultConverter, unless "
                        + "it is a DataTable or a DocString");
            }
            return null;
        }
        if (isDataTable) {
            return new BlockResolution(Block.DATA_TABLE,
                    new TableConversion(transpose, tableConverter, null, tableAdapter), null);
        }
        if (isDocString) {
            return new BlockResolution(Block.DOC_STRING, null,
                    new DocConversion(true, List.of(), null, docAdapter));
        }
        if (transpose) {
            return new BlockResolution(Block.DATA_TABLE,
                    new TableConversion(true, tableConverter, tableDefault, null), null);
        }
        if (tableConverter != null || !docConverters.isEmpty()) {
            TableConversion table = tableConverter != null
                    ? new TableConversion(false, tableConverter, tableDefault, null) : null;
            DocConversion doc = !docConverters.isEmpty()
                    ? new DocConversion(false, docConverters, docDefault, null) : null;
            Block block = table != null && doc != null ? Block.ANY
                    : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            return new BlockResolution(block, table, doc);
        }
        if (docDefault != null) {
            return new BlockResolution(Block.ANY,
                    new TableConversion(false, null, tableDefault, null),
                    new DocConversion(false, List.of(), docDefault, null));
        }
        return new BlockResolution(Block.DATA_TABLE,
                new TableConversion(false, null, tableDefault, null), null);
    }

    private static @Nullable Converter tableDefault(Type type, Defaults defaults) {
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
        if (type.kind() == Type.Kind.PARAMETERIZED_TYPE) {
            String raw = type.name().toString();
            if ((raw.equals("java.util.List") || raw.equals("java.util.Collection")
                    || raw.equals("java.lang.Iterable"))
                    && type.asParameterizedType().arguments().size() == 1) {
                String elem = JandexAnnotationModel.erased(type.asParameterizedType().arguments().get(0));
                if (elem.equals("java.util.Map") || elem.equals("java.util.List") || elem.startsWith("java.lang.")) {
                    return cell;
                }
            }
            // A map's keys and values are cells, one row each
            if (raw.equals("java.util.Map") && type.asParameterizedType().arguments().size() == 2) {
                return cell;
            }
        }
        return entry;
    }

    private List<GlueAround> readArounds(List<ClassInfo> glueTypes) {
        List<GlueAround> arounds = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            if (!visible(type) || type.isAnnotation()) {
                continue;
            }
            for (MethodInfo method : declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (AnnotationInstance annotation : method.declaredAnnotations()) {
                    ComposedAnnotations.collectBindings(annotations, annotation, AROUND, collected);
                }
                List<BytecodeGlueSource.HookDeclaration> contributed = contribution(type, method).hooks();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !callable(type, method, "around")
                        || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    GlueAround around = around(type, method, binding);
                    if (around != null) {
                        arounds.add(around);
                    }
                }
                for (BytecodeGlueSource.HookDeclaration declaration : contributed) {
                    GlueAround around = hook(type, method, declaration);
                    if (around != null) {
                        arounds.add(around);
                    }
                }
            }
        }
        return arounds;
    }

    private @Nullable GlueAround around(ClassInfo owner, MethodInfo method, Map<String, Object> binding) {
        String scope = binding.get("scope") instanceof String text ? text.strip() : "";
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, owner, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule and scenario");
            return null;
        }
        List<Type> params = method.parameterTypes();
        if (params.size() != 1 || !isType(params.get(0), EXECUTION)) {
            report(JvmProblem.HOOK_PARAMETERS_INVALID, owner, method,
                    "an around method takes the wrapped run, an " + EXECUTION);
            return null;
        }
        int order = binding.get("order") instanceof Integer number ? number : 0;
        return buildHook(owner, method, scope, BytecodeGlueSource.HookPhase.AROUND, order, "",
                new BytecodeGlueSource.HookParameter.ExecutionParameter());
    }

    private @Nullable GlueAround hook(ClassInfo owner, MethodInfo method,
                                      BytecodeGlueSource.HookDeclaration declaration) {
        String scope = declaration.scope().strip();
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, owner, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule and scenario");
            return null;
        }
        return buildHook(owner, method, scope, declaration.phase(), declaration.order(), declaration.tagExpression(),
                declaration.parameter());
    }

    private @Nullable GlueAround buildHook(ClassInfo owner, MethodInfo method, String scope,
                                           BytecodeGlueSource.HookPhase phase, int order, String tagExpression,
                                           BytecodeGlueSource.HookParameter parameter) {
        if (scope.equals(RUN)) {
            if (hasWhere(method)) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run around wraps the whole run: @Where does not apply to it");
                return null;
            }
            if (!tagExpression.isBlank()) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run hook wraps the whole run: a tag expression does not apply to it");
                return null;
            }
            return new GlueAround(owner, method, scope, order, bridgeName(owner, method), GlueFilter.NONE,
                    reach(owner), phase, parameter);
        }
        Filter filter = filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        GlueFilter data = filter.data();
        if (!tagExpression.isBlank()) {
            try {
                Queries.parse(tagExpression);
            } catch (QuerySyntaxException e) {
                report(JvmProblem.TAG_EXPRESSION_INVALID, owner, method,
                        "tag expression \"" + tagExpression + "\" cannot be read: " + e.getMessage());
                return null;
            }
            List<String> queries = new ArrayList<>(data.queries());
            queries.add(tagExpression);
            data = new GlueFilter(queries, data.conditions());
        }
        return new GlueAround(owner, method, scope, order, bridgeName(owner, method), data, reach(owner), phase,
                parameter);
    }

    private List<GlueObserver> readObservers(List<ClassInfo> glueTypes) {
        List<GlueObserver> observers = new ArrayList<>();
        for (ClassInfo type : glueTypes) {
            if (!visible(type) || type.isAnnotation()) {
                continue;
            }
            for (MethodInfo method : declaredMethods(type)) {
                AnnotationInstance observer = method.declaredAnnotation(OBSERVER_NAME);
                if (observer == null || !callable(type, method, "observer") || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                GlueObserver read = observer(type, method, observer);
                if (read != null) {
                    observers.add(read);
                }
            }
        }
        return observers;
    }

    private @Nullable GlueObserver observer(ClassInfo owner, MethodInfo method, AnnotationInstance observer) {
        List<Type> params = method.parameterTypes();
        if (params.size() != 1 || (params.get(0).kind() != Type.Kind.CLASS
                && params.get(0).kind() != Type.Kind.PARAMETERIZED_TYPE)) {
            report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        Type param = params.get(0);
        if (!isAssignableTo(param.name(), DotName.createSimple(EVENT))
                && !isAssignableTo(DotName.createSimple(EVENT), param.name())
                && !param.name().toString().equals("java.lang.Object")) {
            report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        if (hasWhere(method)) {
            report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                    "an observer sees the whole run: @Where does not apply to it");
            return null;
        }
        int order = annotations.values(observer).get("order") instanceof Integer number ? number : 0;
        return new GlueObserver(owner, method, param, order, bridgeName(owner, method), reach(owner));
    }

    private @Nullable Policy policy(ClassInfo tag, AnnotationInstance policyBy, GlueFilter filter) {
        Map<String, Object> values = annotations.values(policyBy);
        if (!(values.get("value") instanceof Type middlewareType)) {
            report(JvmProblem.POLICY_BY_CLASS_MISSING, tag, null, "@PolicyBy names no class");
            return null;
        }
        ClassInfo middleware = annotations.resolve(middlewareType.name());
        boolean valid = middleware != null && instantiableFromAnywhere(middleware)
                && isAssignableTo(middleware.name(), DotName.createSimple(MIDDLEWARE))
                && hasPublicConstructor(middleware, tag.name());
        if (!valid) {
            report(JvmProblem.POLICY_BY_CLASS_INVALID, tag, null,
                    "@PolicyBy(" + middlewareType.name().local() + ".class) needs a public, concrete Middleware "
                    + "class with a public constructor taking a @" + tag.simpleName());
            return null;
        }
        int order = values.get("order") instanceof Integer value ? value : 0;
        return new Policy(Objects.requireNonNull(middleware), order, filter);
    }

    private List<Configurer> configurers(ClassInfo whereOwner, @Nullable MethodInfo whereMethod,
                                         @Nullable ClassInfo tag, List<AnnotationInstance> bindings,
                                         GlueFilter filter) {
        List<Configurer> result = new ArrayList<>();
        DotName configurerRoot = DotName.createSimple(CONFIGURER);
        for (AnnotationInstance annotation : bindings) {
            Map<String, Object> values = annotations.values(annotation);
            if (!(values.get("value") instanceof Type implType)) {
                report(JvmProblem.CONFIGURED_BY_CLASS_MISSING, whereOwner, whereMethod, "@ConfiguredBy names no class");
                continue;
            }
            ClassInfo impl = annotations.resolve(implType.name());
            boolean takesTag = tag != null && impl != null && hasPublicConstructor(impl, tag.name());
            boolean noArgs = impl != null && hasPublicNoArgConstructor(impl);
            boolean constructible = tag != null ? takesTag || noArgs : noArgs;
            if (impl == null || !instantiableFromAnywhere(impl)
                    || !isAssignableTo(impl.name(), configurerRoot) || !constructible) {
                report(JvmProblem.CONFIGURED_BY_CLASS_INVALID, whereOwner, whereMethod,
                        "@ConfiguredBy(" + implType.name().local() + ".class) needs a public, concrete Configurer "
                        + "class");
                continue;
            }
            int order = values.get("order") instanceof Integer value ? value : 0;
            result.add(new Configurer(impl, order, filter, takesTag));
        }
        return result;
    }

    private TagDefinition.@Nullable Resource resource(ClassInfo tag) {
        AnnotationInstance shared = tag.declaredAnnotation(SHARED_RESOURCE_NAME);
        if (shared == null) {
            return null;
        }
        Map<String, Object> values = annotations.values(shared);
        String name = text(values.get("value"));
        String access = text(values.get("access"));
        String attr = text(values.get("accessAttribute"));
        return new TagDefinition.Resource(name,
                access.isEmpty() ? Lock.Access.WRITE : Lock.Access.valueOf(access), attr);
    }

    private TagDefinition.@Nullable Pool pool(ClassInfo tag) {
        AnnotationInstance group = tag.declaredAnnotation(GROUP_NAME);
        if (group == null) {
            return null;
        }
        Map<String, Object> values = annotations.values(group);
        String name = text(values.get("value"));
        return switch (text(values.get("strategy"))) {
            case "PARALLEL" -> null;
            case "POOL" -> {
                int size = values.get("concurrency") instanceof Integer concurrency ? concurrency : 0;
                if (size < 1) {
                    throw new IllegalArgumentException("@" + tag.simpleName() + " is a pool of " + size
                            + " permits; @Group(strategy = POOL) needs a positive concurrency");
                }
                yield new TagDefinition.Pool(name, size);
            }
            default -> new TagDefinition.Pool(name, 1);
        };
    }

    private record Filter(GlueFilter data, String where, boolean failed) {}

    private Filter filter(ClassInfo owner, @Nullable MethodInfo method) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = method != null && !conditions(owner, method, method, queries, tags, whereParts);
        for (ClassInfo current = owner; current != null;
             current = current.enclosingClass() == null ? null : index.getClassByName(current.enclosingClass())) {
            failed |= !conditions(current, null, current, queries, tags, whereParts);
        }
        String pkg = packageOf(owner.name().toString());
        if (!pkg.isEmpty()) {
            ClassInfo pkgInfo = index.getClassByName(DotName.createSimple(pkg + ".package-info"));
            if (pkgInfo != null) {
                failed |= !conditions(pkgInfo, null, pkgInfo, queries, tags, whereParts);
            }
        }
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    private Filter tagFilter(ClassInfo tag) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = !conditions(tag, null, tag, queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    private boolean conditions(ClassInfo owner, @Nullable MethodInfo method, AnnotationTarget target,
                               List<String> queries, List<GlueFilter.TagCondition> tags, List<String> whereParts) {
        boolean read = true;
        for (AnnotationInstance annotation : JandexAnnotationModel.annotationsOf(target)) {
            for (String query : whereQueries(annotation)) {
                try {
                    Queries.parse(query);
                    queries.add(query);
                    String parenthesized = QueryText.parenthesize(query);
                    if (!parenthesized.isEmpty()) {
                        whereParts.add(parenthesized);
                    }
                } catch (QuerySyntaxException e) {
                    report(JvmProblem.WHERE_INVALID, owner, method,
                            "@Where(\"" + query + "\") cannot be read: " + e.getMessage());
                    read = false;
                }
            }
            if (annotation.name().equals(WHERE_NAME)) {
                continue;
            }
            ClassInfo annType = index.getClassByName(annotation.name());
            TagType tagType = annType == null ? null : tagType(annType);
            if (tagType != null) {
                Map<String, Object> explicitByName = new LinkedHashMap<>();
                for (AnnotationValue entry : annotation.values()) {
                    TagAttribute attribute = tagType.attribute(entry.name()).orElse(null);
                    if (attribute == null) {
                        continue;
                    }
                    try {
                        explicitByName.put(attribute.name(),
                                TagValues.plain(JandexAnnotationModel.filterPlain(entry), attribute.type()));
                    } catch (RuntimeException e) {
                        report(JvmProblem.WHERE_INVALID, owner, method,
                                "@" + tagType.name() + "'s '" + entry.name() + "' cannot be read: " + e.getMessage());
                        read = false;
                    }
                }
                tags.add(new GlueFilter.TagCondition(tagType, explicitByName));
                whereParts.add(QueryText.tagQuery(tagType, explicitByName));
            }
        }
        return read;
    }

    private boolean hasWhere(AnnotationTarget target) {
        for (AnnotationInstance annotation : JandexAnnotationModel.annotationsOf(target)) {
            if (!whereQueries(annotation).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private List<String> whereQueries(AnnotationInstance annotation) {
        List<AnnotationInstance> found = new ArrayList<>();
        ComposedAnnotations.collectTargetAnnotations(annotations, annotation, WHERE, found);
        List<String> queries = new ArrayList<>(found.size());
        for (AnnotationInstance where : found) {
            if (annotations.values(where).get("value") instanceof String query) {
                queries.add(query);
            }
        }
        return queries;
    }

    private Reach reach(ClassInfo owner) {
        Reach cached = reachCache.get(owner.name());
        if (cached != null) {
            return cached;
        }
        String visibility = "PROJECT";
        boolean found = false;
        for (ClassInfo current = owner; current != null && !found;
             current = current.enclosingClass() == null ? null : index.getClassByName(current.enclosingClass())) {
            AnnotationInstance glue = current.declaredAnnotation(GLUE_NAME);
            if (glue != null) {
                visibility = String.valueOf(annotations.values(glue).get("visibility"));
                found = true;
            }
        }
        String pkg = packageOf(owner.name().toString());
        if (!found && !pkg.isEmpty()) {
            ClassInfo pkgInfo = index.getClassByName(DotName.createSimple(pkg + ".package-info"));
            AnnotationInstance pkgGlue = pkgInfo == null ? null : pkgInfo.declaredAnnotation(GLUE_NAME);
            if (pkgGlue != null) {
                visibility = String.valueOf(annotations.values(pkgGlue).get("visibility"));
            }
        }
        Reach reach = new Reach(visibility, pkg);
        reachCache.put(owner.name(), reach);
        return reach;
    }

    private ReachConverters reachConverters(Reach stepReach, List<Converter> allConverters) {
        if (!hasPackageConverters) {
            if (globalConverters == null) {
                globalConverters = buildReachConverters(stepReach, allConverters);
            }
            return globalConverters;
        }
        return convertersByReach.computeIfAbsent(stepReach, reach -> buildReachConverters(reach, allConverters));
    }

    private static ReachConverters buildReachConverters(Reach stepReach, List<Converter> allConverters) {
        List<Converter> visibleConverters = new ArrayList<>();
        Map<String, Converter> byPlaceholder = new HashMap<>();
        Map<String, Converter> tableByReturn = new HashMap<>();
        Map<String, List<Converter>> docsByReturn = new HashMap<>();
        Map<String, ParameterTypeSchema> visibleParameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            visibleParameterTypes.put(builtIn.placeholder(), builtIn);
        }
        Converter anyDefault = null;
        Converter parameterDefault = null;
        Converter tableEntryDefault = null;
        Converter tableCellDefault = null;
        for (Converter converter : allConverters) {
            if (!converter.reach().covers(stepReach)) {
                continue;
            }
            visibleConverters.add(converter);
            switch (converter.kind()) {
                case PARAMETER_TYPE -> {
                    if (converter.parameterType() != null) {
                        byPlaceholder.put(converter.parameterType().placeholder(), converter);
                        visibleParameterTypes.put(converter.parameterType().placeholder(), converter.parameterType());
                    }
                }
                case DATA_TABLE_TYPE -> tableByReturn.putIfAbsent(JandexAnnotationModel.erased(converter.type()),
                        converter);
                case DOC_STRING_TYPE -> docsByReturn
                        .computeIfAbsent(JandexAnnotationModel.erased(converter.type()), k -> new ArrayList<>())
                        .add(converter);
                case DEFAULT -> {
                    switch (converter.defaultKind()) {
                        case ANY -> anyDefault = anyDefault == null ? converter : anyDefault;
                        case PARAMETER -> parameterDefault = parameterDefault == null ? converter : parameterDefault;
                        case TABLE_ENTRY -> tableEntryDefault = tableEntryDefault == null
                                ? converter : tableEntryDefault;
                        case TABLE_CELL -> tableCellDefault = tableCellDefault == null ? converter : tableCellDefault;
                    }
                }
            }
        }
        Defaults defaults = new Defaults(anyDefault, parameterDefault, tableEntryDefault, tableCellDefault);
        List<ParameterTypeSchema> parameterTypes = List.copyOf(visibleParameterTypes.values());
        return new ReachConverters(List.copyOf(visibleConverters), Map.copyOf(byPlaceholder), tableByReturn,
                docsByReturn, parameterTypes, defaults, StepMatcher.notation(parameterTypes));
    }

    private boolean visible(ClassInfo type) {
        String project = externalProjects.get(type.name());
        return project == null || project.equals(thisProject) || reach(type).visibility().equals("LIBRARY")
                || declaredByGlueSource(type);
    }

    private boolean declaredByGlueSource(ClassInfo type) {
        for (BytecodeGlueSource source : glueSources) {
            if (source.declaresGlue(context(source), type)) {
                return true;
            }
        }
        return false;
    }

    private boolean callable(ClassInfo owner, MethodInfo method, String what) {
        if (Modifier.isPrivate(method.flags())) {
            report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method, "a " + what + " method cannot be private");
            return false;
        }
        for (ClassInfo current = owner; current != null;
             current = current.enclosingClass() == null ? null : index.getClassByName(current.enclosingClass())) {
            if (Modifier.isPrivate(current.flags())) {
                report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "its class " + current.simpleName() + " cannot be private");
                return false;
            }
        }
        if (!Modifier.isStatic(method.flags())) {
            boolean inner = owner.enclosingClass() != null && !Modifier.isStatic(owner.flags());
            if (owner.isInterface() || owner.isAnnotation() || Modifier.isAbstract(owner.flags()) || inner) {
                report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "an instance " + what + " method must be in a concrete top-level or static nested class");
                return false;
            }
        }
        return true;
    }

    private boolean instantiableFromAnywhere(ClassInfo type) {
        boolean reachable = !type.isInterface() && !type.isAnnotation() && !Modifier.isAbstract(type.flags());
        for (ClassInfo current = type; current != null;
             current = current.enclosingClass() == null ? null : index.getClassByName(current.enclosingClass())) {
            reachable &= Modifier.isPublic(current.flags())
                    && (current.enclosingClass() == null || Modifier.isStatic(current.flags()));
        }
        return reachable;
    }

    private boolean hasPublicConstructor(ClassInfo owner, DotName parameterType) {
        for (MethodInfo method : owner.methods()) {
            if (method.name().equals("<init>") && Modifier.isPublic(method.flags())
                    && method.parametersCount() == 1 && method.parameterType(0).name().equals(parameterType)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPublicNoArgConstructor(ClassInfo owner) {
        for (MethodInfo method : owner.methods()) {
            if (method.name().equals("<init>") && Modifier.isPublic(method.flags())
                    && method.parametersCount() == 0) {
                return true;
            }
        }
        return false;
    }

    private boolean isAssignableTo(DotName sub, DotName target) {
        if (sub.equals(target) || target.toString().equals("java.lang.Object")) {
            return true;
        }
        ClassInfo info = annotations.resolve(sub);
        if (info == null) {
            return false;
        }
        if (info.superName() != null && isAssignableTo(info.superName(), target)) {
            return true;
        }
        for (DotName iface : info.interfaceNames()) {
            if (isAssignableTo(iface, target)) {
                return true;
            }
        }
        return false;
    }

    private boolean onlyOneKind(ClassInfo owner, MethodInfo method) {
        if (claimed.contains(method)) {
            report(JvmProblem.GLUE_METHOD_ROLES, owner, method,
                    "a glue method is a converter, a step, an around or an observer, not more than one");
            return false;
        }
        return true;
    }

    private @Nullable TagType tagType(ClassInfo type) {
        if (tagTypesByName.containsKey(type.name())) {
            return tagTypesByName.get(type.name());
        }
        TagType read = null;
        try {
            read = tagTypes.tagType(type).orElse(null);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.META_UNREADABLE, type, null, "its @Meta cannot be read: " + e.getMessage());
        }
        tagTypesByName.put(type.name(), read);
        return read;
    }

    /** Returns non-synthetic, non-bridge, non-constructor methods — skipping Kotlin/Groovy/Scala synthetic helpers. */
    private static List<MethodInfo> declaredMethods(ClassInfo type) {
        List<MethodInfo> methods = new ArrayList<>();
        for (MethodInfo method : type.methods()) {
            int flags = method.flags();
            String name = method.name();
            if (name.startsWith("<")
                    || (flags & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0
                    || name.endsWith("$default")) {
                continue;
            }
            methods.add(method);
        }
        return methods;
    }

    private String bridgeName(ClassInfo owner, MethodInfo method) {
        String name = method.name();
        Map<String, List<String>> byName = sortedSignaturesByType.computeIfAbsent(owner.name(),
                ignored -> sortedSignatures(owner));
        List<String> signatures = byName.getOrDefault(name, List.of());
        int rank = signatures.indexOf(signature(method));
        int binding = bindings.merge(method, 1, Integer::sum) - 1;
        return name + "_" + Math.max(0, rank) + "_" + binding;
    }

    private static Map<String, List<String>> sortedSignatures(ClassInfo owner) {
        Map<String, List<String>> byName = new HashMap<>();
        for (MethodInfo candidate : declaredMethods(owner)) {
            byName.computeIfAbsent(candidate.name(), k -> new ArrayList<>()).add(signature(candidate));
        }
        byName.values().forEach(list -> list.sort(Comparator.naturalOrder()));
        return byName;
    }

    private static String signature(MethodInfo method) {
        List<String> params = new ArrayList<>(method.parametersCount());
        for (Type param : method.parameterTypes()) {
            params.add(JandexAnnotationModel.erased(param));
        }
        return String.join(",", params);
    }

    private static String parameterName(MethodInfo method, int index) {
        String name = method.parameterName(index);
        return name != null && !name.isEmpty() ? name : "arg" + index;
    }

    private static boolean hasParameterAnnotation(MethodInfo method, int index, DotName annotation) {
        for (AnnotationInstance instance : method.annotations()) {
            if (instance.target().kind() == AnnotationTarget.Kind.METHOD_PARAMETER
                    && instance.target().asMethodParameter().position() == index
                    && instance.name().equals(annotation)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isType(Type type, String fqn) {
        return JandexAnnotationModel.erased(type).equals(fqn);
    }

    private static boolean sameType(Type first, Type second) {
        return first.equals(second);
    }

    private static boolean sameOrBoxed(Type first, Type second) {
        String a = JandexAnnotationModel.erased(first);
        String b = JandexAnnotationModel.erased(second);
        a = BOXED.getOrDefault(a, a);
        b = BOXED.getOrDefault(b, b);
        if (!a.equals(b)) {
            return false;
        }
        if (first.kind() == Type.Kind.PARAMETERIZED_TYPE && second.kind() == Type.Kind.PARAMETERIZED_TYPE) {
            return first.asParameterizedType().arguments().equals(second.asParameterizedType().arguments());
        }
        return first.kind() != Type.Kind.PARAMETERIZED_TYPE && second.kind() != Type.Kind.PARAMETERIZED_TYPE;
    }

    private static String packageOf(String className) {
        int dot = className.lastIndexOf('.');
        return dot < 0 ? "" : className.substring(0, dot);
    }

    private static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private BytecodeGlueSource.Contribution contribution(ClassInfo owner, MethodInfo method) {
        if (glueSources.isEmpty()) {
            return BytecodeGlueSource.Contribution.EMPTY;
        }
        List<BytecodeGlueSource.StepDeclaration> steps = new ArrayList<>();
        List<BytecodeGlueSource.HookDeclaration> hooks = new ArrayList<>();
        List<BytecodeGlueSource.ConverterDeclaration> convs = new ArrayList<>();
        for (BytecodeGlueSource source : glueSources) {
            BytecodeGlueSource.Contribution part = source.read(context(source), owner, method);
            steps.addAll(part.steps());
            hooks.addAll(part.hooks());
            convs.addAll(part.converters());
        }
        return steps.isEmpty() && hooks.isEmpty() && convs.isEmpty()
                ? BytecodeGlueSource.Contribution.EMPTY
                : new BytecodeGlueSource.Contribution(steps, hooks, convs);
    }

    private boolean isTransposed(MethodParameterInfo parameter) {
        for (BytecodeGlueSource source : glueSources) {
            if (source.isTransposed(context(source), parameter)) {
                return true;
            }
        }
        return false;
    }

    private BytecodeGlueSource.@Nullable TypeAdapter findDataTableAdapter(Type type) {
        for (BytecodeGlueSource source : glueSources) {
            BytecodeGlueSource.TypeAdapter adapter = source.dataTableAdapter(context(source), type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    private BytecodeGlueSource.@Nullable TypeAdapter findDocStringAdapter(Type type) {
        for (BytecodeGlueSource source : glueSources) {
            BytecodeGlueSource.TypeAdapter adapter = source.docStringAdapter(context(source), type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    private BytecodeGlueSource.Context context(BytecodeGlueSource source) {
        return Objects.requireNonNull(sourceContexts.get(source));
    }

    private BytecodeGlueSource.Context context(@Nullable CodeCatalog catalog) {
        return new BytecodeGlueSource.Context() {
            @Override
            public IndexView index() {
                return index;
            }

            @Override
            public void report(ClassInfo owner, @Nullable MethodInfo method, String code, String message,
                               Map<String, String> arguments, Map<String, List<String>> lists) {
                if (catalog == null) {
                    throw new IllegalArgumentException("a glue source without codes reported " + code);
                }
                failed = true;
                String fullCode = code.contains("/") ? code : catalog.owner() + "/" + code;
                problems.add(new Problem(JvmProblem.GLUE_SOURCE_ERROR, fullCode, owner, method, message,
                        Map.copyOf(arguments), Map.copyOf(lists)));
            }

            @Override
            public void reportError(ClassInfo owner, @Nullable MethodInfo method, String message) {
                JandexGlueReader.this.report(JvmProblem.GLUE_SOURCE_ERROR, owner, method, message);
            }
        };
    }

    private void report(JvmProblem problem, @Nullable ClassInfo owner, @Nullable MethodInfo method, String message) {
        failed = true;
        problems.add(new Problem(problem, owner, method, message));
    }
}
