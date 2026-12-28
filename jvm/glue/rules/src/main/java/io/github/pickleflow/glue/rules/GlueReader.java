package io.github.pickleflow.glue.rules;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryText;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.glue.model.api.Block;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DataTableInput;
import io.github.pickleflow.glue.model.api.DefaultKind;
import io.github.pickleflow.glue.model.api.DialectConfigurer;
import io.github.pickleflow.glue.model.api.DialectContext;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.GlueProblem;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.HookParameter;
import io.github.pickleflow.glue.model.api.HookPhase;
import io.github.pickleflow.glue.model.api.JvmModifier;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.model.api.Policy;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.TagDeclaration;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.glue.model.api.Unresolved;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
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
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Reads PickleFlow glue (steps, converters, hooks, observers, {@code @Meta} tags and their behavior) and the glue of
 * the {@link GlueDialect dialects} in use, over a {@link GlueBackend}: the one implementation of the JVM glue rules,
 * which every host reads glue with.
 *
 * <p>A dialect is in use when its {@linkplain GlueDialect#marker() marker} class resolves through the backend. One
 * reader reads once: make another to read again.</p>
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 * @since 0.1.0
 */
public final class GlueReader<C, M, A> {

    /** {@code @Step}. */
    public static final String STEP = "io.github.pickleflow.glue.annotation.api.Step";
    /** {@code @Around}. */
    public static final String AROUND = "io.github.pickleflow.glue.annotation.api.Around";
    /** {@code @Where}. */
    public static final String WHERE = "io.github.pickleflow.glue.annotation.api.Where";
    /** {@code @Glue}. */
    public static final String GLUE = "io.github.pickleflow.glue.annotation.api.Glue";
    /** The argument of a problem naming the step pattern at fault, as written but stripped. */
    public static final String PATTERN = "pattern";
    /** The argument of a problem naming the method parameter at fault. */
    public static final String PARAMETER = "parameter";
    /** The argument of a problem naming the annotation attribute at fault. */
    public static final String ATTRIBUTE = "attribute";
    /** The argument of a problem naming the {@code @Where} query at fault. */
    public static final String QUERY = "query";
    /** The argument of a problem naming the hook scope at fault, as written but stripped. */
    public static final String SCOPE = "scope";
    /**
     * The argument of a problem naming the annotation at fault, by its binary name, as it is written on the class,
     * field or method: itself, or the composed annotation carrying it.
     */
    public static final String ANNOTATION = "annotation";
    /** {@code @Observer}. */
    public static final String OBSERVER = "io.github.pickleflow.glue.annotation.api.Observer";
    /** {@code @ParameterType}. */
    public static final String PARAMETER_TYPE = "io.github.pickleflow.glue.annotation.api.ParameterType";
    /** {@code @DataTableType}. */
    public static final String DATA_TABLE_TYPE = "io.github.pickleflow.glue.annotation.api.DataTableType";
    /** {@code @DocStringType}. */
    public static final String DOC_STRING_TYPE = "io.github.pickleflow.glue.annotation.api.DocStringType";
    /** {@code @DefaultConverter}. */
    public static final String DEFAULT_CONVERTER = "io.github.pickleflow.glue.annotation.api.DefaultConverter";
    /** {@code @Transpose}. */
    public static final String TRANSPOSE = "io.github.pickleflow.glue.annotation.api.Transpose";
    /** {@code @PolicyBy}. */
    public static final String POLICY_BY = "io.github.pickleflow.platform.api.PolicyBy";
    /** {@code @ConfiguredBy}. */
    public static final String CONFIGURED_BY = "io.github.pickleflow.platform.api.ConfiguredBy";
    /** {@code @SharedResource}. */
    public static final String SHARED_RESOURCE = "io.github.pickleflow.platform.api.SharedResource";
    /** {@code @Group}. */
    public static final String GROUP = "io.github.pickleflow.platform.api.Group";
    /** {@code @Meta}. */
    public static final String META = "io.github.pickleflow.gherkin.annotation.api.Meta";
    /** The run an around wraps. */
    public static final String EXECUTION = "io.github.pickleflow.platform.api.Execution";
    /** What a policy is. */
    public static final String MIDDLEWARE = "io.github.pickleflow.platform.api.Middleware";
    /** What a configurer is. */
    public static final String CONFIGURER = "io.github.pickleflow.platform.api.Configurer";
    /** {@code ContextConfigurer}: a configurer giving a scenario its context, one per scenario. */
    public static final String CONTEXT_CONFIGURER = "io.github.pickleflow.platform.api.ContextConfigurer";
    /** What an observer observes. */
    public static final String EVENT = "io.github.pickleflow.platform.api.Event";
    /** A step's table. */
    public static final String DATA_TABLE = "io.github.pickleflow.gherkin.model.DataTable";
    /** A step's DocString. */
    public static final String DOC_STRING = "io.github.pickleflow.gherkin.model.DocString";

    /** The scopes a hook may wrap. */
    public static final Set<String> SCOPES = Set.of("run", "feature", "rule", "scenario", "step");
    /** The scope of the whole run. */
    public static final String RUN = "run";

    /** The annotations PickleFlow glue and tags are declared with, directly or composed. */
    public static final Set<String> ROOTS = Set.of(STEP, AROUND, WHERE, GLUE, OBSERVER, PARAMETER_TYPE,
            DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT_CONVERTER, POLICY_BY, CONFIGURED_BY, SHARED_RESOURCE, GROUP,
            META);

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

    /** The containers a table of records converts into, whose element names the table's columns. */
    private static final Set<String> COLLECTIONS = Set.of("java.util.List", "java.util.Set",
            "java.util.Collection", "java.lang.Iterable");

    private record Defaults<C, M>(@Nullable Converter<C, M> any, @Nullable Converter<C, M> parameter,
                                  @Nullable Converter<C, M> tableEntry, @Nullable Converter<C, M> tableCell) {

        @Nullable Converter<C, M> forCapture() {
            return parameter != null ? parameter : any;
        }

        @Nullable Converter<C, M> forDocString() {
            return any;
        }
    }

    private record ReachConverters<C, M>(List<Converter<C, M>> visibleConverters,
                                         Map<String, Converter<C, M>> byPlaceholder,
                                         Map<String, Converter<C, M>> tableByReturn,
                                         Map<String, List<Converter<C, M>>> docsByReturn,
                                         List<ParameterTypeSchema> parameterTypes, Defaults<C, M> defaults,
                                         StepMatcher.Notation notation) {}

    private record BlockResolution<C, M>(Block block, @Nullable TableConversion<C, M> table,
                                         @Nullable DocConversion<C, M> docString) {}

    private record Filter(GlueFilter data, String where, boolean failed) {}

    private final GlueBackend<C, M, A> backend;
    private final List<GlueDialect> dialects;
    private final IdentityHashMap<GlueDialect, DialectContext<C, M, A>> dialectContexts = new IdentityHashMap<>();
    private final List<GlueProblem<C, M>> problems = new ArrayList<>();
    private final Map<String, @Nullable TagType> tagTypesByName = new HashMap<>();
    private final Map<String, Reach> reachCache = new HashMap<>();
    private final Map<String, Map<String, List<String>>> sortedSignaturesByType = new HashMap<>();
    private final Map<M, Integer> bindings = new HashMap<>();
    private final Set<M> claimed = new HashSet<>();
    /** Steps read with converters their reach does not cover: refused, each with a problem saying why. */
    private final List<GlueStep<C, M>> brokenSteps = new ArrayList<>();
    private @Nullable ReachConverters<C, M> everyConverter;
    /** While above zero, problems are not reported: a step is being tried. */
    private int quiet;
    /**
     * The annotations {@code @ConfiguredBy(exclusive = ...)} keeps to the classes its configurers are made with, by
     * binary name, with those classes as problems name them, by binary name.
     */
    private final Map<String, Map<String, String>> exclusive = new TreeMap<>();
    /** The annotations {@code @ConfiguredBy(exclusiveOnClass = ...)} keeps so, where they annotate a class. */
    private final Map<String, Map<String, String>> exclusiveOnClass = new TreeMap<>();
    /**
     * The annotations {@code @ConfiguredBy(unsupported = ...)} names, by binary name, with the annotations marking a
     * class its framework makes, which may carry them, by simple name.
     */
    private final Map<String, Set<String>> unsupported = new TreeMap<>();
    /** The annotations {@code @ConfiguredBy(managed = ...)} names, by binary name, with their simple names. */
    private final Map<String, String> managed = new TreeMap<>();
    /** What the dialects declare of each method, read once: a dialect reports a problem as it reads. */
    private final Map<M, Contribution> contributions = new HashMap<>();
    private final Set<String> stepIds = new HashSet<>();
    private final Map<String, List<Converter<C, M>>> parameterTypesByPlaceholder = new HashMap<>();
    private final Map<String, List<Converter<C, M>>> dataTableTypesByReturn = new HashMap<>();
    private final Map<String, List<Converter<C, M>>> docStringTypesByContentType = new HashMap<>();
    private final Map<DefaultKind, List<Converter<C, M>>> defaultsByKind = new EnumMap<>(DefaultKind.class);
    private final Map<Reach, ReachConverters<C, M>> convertersByReach = new HashMap<>();
    private @Nullable ReachConverters<C, M> globalConverters;
    private boolean hasPackageConverters;
    private boolean read;

    /**
     * @param backend  what reads the host's code
     * @param dialects the dialects that may be in use; those whose marker does not resolve are not
     */
    public GlueReader(GlueBackend<C, M, A> backend, List<GlueDialect> dialects) {
        // annotations in one order whatever the host, so what is read of them is the same everywhere
        this.backend = new OrderedBackend<>(Objects.requireNonNull(backend, "backend"));
        List<GlueDialect> inUse = new ArrayList<>();
        for (GlueDialect dialect : dialects) {
            if (backend.resolve(dialect.marker()) != null) {
                inUse.add(dialect);
                dialectContexts.put(dialect, context(dialect.problemCodes()));
            }
        }
        this.dialects = List.copyOf(inUse);
    }

    /**
     * @return the dialects in use
     */
    public List<GlueDialect> dialects() {
        return dialects;
    }

    /**
     * Reads the glue.
     *
     * @return the glue, and what is wrong with it
     * @throws IllegalStateException if this reader read already
     */
    public Glue<C, M> read() {
        if (read) {
            throw new IllegalStateException("a glue reader reads once");
        }
        read = true;
        Set<String> roots = new LinkedHashSet<>(ROOTS);
        for (GlueDialect dialect : dialects) {
            roots.addAll(dialect.annotations());
        }
        Map<String, C> byName = new HashMap<>();
        for (C type : backend.classes(roots)) {
            byName.putIfAbsent(backend.binaryName(type), type);
        }
        List<C> glueTypes = new ArrayList<>(byName.values());
        glueTypes.sort(Comparator.comparing(backend::binaryName));

        for (C type : glueTypes) {
            if (backend.origin(type) == GlueBackend.Origin.LOCAL && backend.kind(type) == ClassKind.ANNOTATION) {
                validateWhereAliases(type);
            }
        }

        List<TagDeclaration<C>> tags = readTags(glueTypes);
        List<Converter<C, M>> converters = readConverters(glueTypes);
        this.hasPackageConverters = converters.stream()
                .anyMatch(c -> c.reach().visibility() == Visibility.PACKAGE);
        List<GlueStep<C, M>> steps = readSteps(glueTypes, converters);
        List<Hook<C, M>> hooks = readHooks(glueTypes);
        List<Observer<C, M>> observers = readObservers(glueTypes);
        List<Configurer<C>> configurers = readConfigured(glueTypes);
        checkContexts(configurers);

        Map<String, C> localGlue = new LinkedHashMap<>();
        steps.forEach(s -> addLocal(localGlue, s.owner()));
        converters.forEach(c -> addLocal(localGlue, c.owner()));
        hooks.forEach(h -> addLocal(localGlue, h.owner()));
        observers.forEach(o -> addLocal(localGlue, o.owner()));
        checkExclusive(localGlue.values());
        checkUnsupported(localGlue.values());
        List<C> localTags = tags.stream()
                .map(TagDeclaration::declaration)
                .filter(type -> backend.origin(type) == GlueBackend.Origin.LOCAL)
                .toList();
        return new Glue<>(steps, converters, hooks, observers, tags, configurers, List.copyOf(localGlue.values()),
                localTags, problems, brokenSteps);
    }

    private void addLocal(Map<String, C> localGlue, C owner) {
        if (backend.origin(owner) == GlueBackend.Origin.LOCAL) {
            localGlue.putIfAbsent(backend.binaryName(owner), owner);
        }
    }

    private void validateWhereAliases(C type) {
        if (!metaAnnotatedWithWhere(type, new HashSet<>())) {
            return;
        }
        for (AnnotationModel.Member member : backend.attributes(type)) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
            if (alias == null || !WHERE.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if ("value".equals(target) && !member.hasDefault()) {
                M method = backend.methods(type).stream()
                        .filter(candidate -> backend.name(candidate).equals(member.name()))
                        .findFirst()
                        .orElse(null);
                report(JvmProblem.WHERE_MEMBER_DEFAULT_MISSING, type, method,
                        "@" + backend.simpleName(type) + "." + member.name()
                        + "() overrides @Where.value() and must declare a default");
            }
        }
    }

    private boolean metaAnnotatedWithWhere(C type, Set<String> seen) {
        if (!seen.add(backend.binaryName(type))) {
            return false;
        }
        for (A annotation : backend.directAnnotations(type)) {
            String name = backend.annotationName(annotation);
            if (WHERE.equals(name)) {
                return true;
            }
            if (name.startsWith("java.lang.annotation.")) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            if (annotationType != null && metaAnnotatedWithWhere(annotationType, seen)) {
                return true;
            }
        }
        return false;
    }

    private List<TagDeclaration<C>> readTags(List<C> glueTypes) {
        List<TagDeclaration<C>> tags = new ArrayList<>();
        for (C type : glueTypes) {
            TagType tagType = tagType(type);
            if (tagType == null) {
                continue;
            }
            A policyBy = backend.directAnnotation(type, POLICY_BY);
            List<A> configuredBy = configuredByAnnotations(backend.directAnnotations(type));
            Filter filter = policyBy != null || !configuredBy.isEmpty() ? tagFilter(type) : null;
            boolean filterRead = filter == null || !filter.failed();
            GlueFilter tagFilter = filter != null ? filter.data() : GlueFilter.NONE;
            Policy<C> policy = policyBy != null && filterRead ? policy(type, policyBy, tagFilter) : null;
            List<Configurer<C>> configurers = filterRead
                    ? configurers(type, null, type, null, configuredBy, tagFilter) : List.of();
            A shared = backend.directAnnotation(type, SHARED_RESOURCE);
            A group = backend.directAnnotation(type, GROUP);
            if ((shared != null && unresolved(backend.annotationValues(shared)))
                    || (group != null && unresolved(backend.annotationValues(group)))) {
                continue;
            }
            TagDefinition.Resource resource = shared == null ? null : resource(shared);
            TagDefinition.Pool pool;
            try {
                pool = group == null ? null : pool(type, group);
            } catch (IllegalArgumentException e) {
                if (backend.origin(type) == GlueBackend.Origin.LOCAL) {
                    report(JvmProblem.TAG_POOL_INVALID, type, null, String.valueOf(e.getMessage()));
                }
                continue;
            }
            if ((policyBy == null || policy != null) && (configuredBy.isEmpty() || !configurers.isEmpty())) {
                tags.add(new TagDeclaration<C>(tagType, type, resource, pool, policy, configurers));
            }
        }
        return tags;
    }

    /**
     * Reports the context configurers applying to every scenario when there is more than one: a scenario has one
     * context, and a narrowed one only wins over those that apply everywhere. Two narrowed ones are found where a
     * scenario both match, when the run builds its tree.
     */
    private void checkContexts(List<Configurer<C>> configurers) {
        List<Configurer<C>> everywhere = configurers.stream()
                .filter(configurer -> configurer.filter().equals(GlueFilter.NONE))
                .filter(configurer -> isAssignableTo(backend.binaryName(configurer.implementation()),
                        CONTEXT_CONFIGURER))
                .toList();
        if (everywhere.size() < 2) {
            return;
        }
        List<String> names = everywhere.stream().map(this::contextName).sorted().toList();
        for (Configurer<C> configurer : everywhere) {
            C subject = configurer.subject();
            report(JvmProblem.CONTEXT_CONFIGURER_AMBIGUOUS, subject != null ? subject : configurer.implementation(),
                    null, "every scenario gets its context from one configurer, and " + names.size()
                            + " apply to every scenario: " + String.join(", ", names)
                            + "; narrow all but one with @Where");
        }
    }

    /** Keeps the annotations {@code names} lists to {@code onClass}, which {@code impl} is made with. */
    private void keepExclusive(Map<String, Map<String, String>> kept, @Nullable Object names, C onClass, C impl) {
        if (!(names instanceof List<?> listed)) {
            return;
        }
        for (Object name : listed) {
            if (name instanceof String annotation && !annotation.isBlank()) {
                kept.computeIfAbsent(annotation, k -> new TreeMap<>()).put(backend.binaryName(onClass),
                        backend.simpleName(onClass) + " (" + backend.simpleName(impl) + ")");
            }
        }
    }

    /** Keeps what {@code unsupported} names, which a class {@code managed} names marks may carry. */
    private void keepUnsupported(@Nullable Object names, @Nullable Object managedNames) {
        Set<String> marking = new TreeSet<>();
        if (managedNames instanceof List<?> listed) {
            for (Object name : listed) {
                if (name instanceof String annotation && !annotation.isBlank()) {
                    String simple = simpleName(annotation);
                    managed.put(annotation, simple);
                    marking.add(simple);
                }
            }
        }
        if (names instanceof List<?> listed) {
            for (Object name : listed) {
                if (name instanceof String annotation && !annotation.isBlank()) {
                    unsupported.computeIfAbsent(annotation, k -> new TreeSet<>()).addAll(marking);
                }
            }
        }
    }

    /**
     * Reports the glue of what is being read carrying, on itself, a field or a method, an annotation a configurer keeps
     * to the classes it is made with, or on itself one it keeps so where it annotates a class: such as a mock or a
     * context's properties, which a framework reads from the test class alone, and elsewhere would leave out of the
     * scenario's context.
     *
     * @param localGlue the classes of what is being read declaring steps, converters, hooks or observers
     */
    private void checkExclusive(Collection<C> localGlue) {
        if (exclusive.isEmpty() && exclusiveOnClass.isEmpty()) {
            return;
        }
        for (C type : localGlue) {
            List<A> onClass = new ArrayList<>(backend.directAnnotations(type));
            onClass.addAll(backend.fieldAnnotations(type));
            reportExclusive(type, null, onClass, false);
            reportExclusive(type, null, backend.directAnnotations(type), true);
            for (M method : declaredMethods(type)) {
                reportExclusive(type, method, backend.annotations(method), false);
            }
        }
    }

    /**
     * Reports the glue of what is being read carrying, on itself, a field or a method, an annotation that works only on
     * objects its framework makes, unless an annotation of its class marks it as one the framework makes.
     */
    private void checkUnsupported(Collection<C> localGlue) {
        if (unsupported.isEmpty()) {
            return;
        }
        for (C type : localGlue) {
            if (markedManaged(backend.directAnnotations(type), new HashSet<>())) {
                continue;
            }
            List<A> onClass = new ArrayList<>(backend.directAnnotations(type));
            onClass.addAll(backend.fieldAnnotations(type));
            reportUnsupported(type, null, onClass);
            for (M method : declaredMethods(type)) {
                reportUnsupported(type, method, backend.annotations(method));
            }
        }
    }

    private boolean markedManaged(List<A> annotations, Set<String> seen) {
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            if (managed.containsKey(name)) {
                return true;
            }
            if (!seen.add(name) || name.startsWith("java.lang.annotation.")) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            if (annotationType != null && markedManaged(backend.directAnnotations(annotationType), seen)) {
                return true;
            }
        }
        return false;
    }

    private void reportUnsupported(C owner, @Nullable M method, List<A> annotations) {
        Set<String> reported = new HashSet<>();
        for (A annotation : annotations) {
            String directName = backend.annotationName(annotation);
            String foundName = findUnsupported(annotation, new HashSet<>());
            if (foundName == null || !reported.add(foundName)) {
                continue;
            }
            Set<String> marking = unsupported.get(foundName);
            String fix = marking == null || marking.isEmpty() ? "" : "; mark the class " + marking.stream()
                    .map(simple -> "@" + simple).collect(Collectors.joining(" or "))
                    + " to have the framework make it";
            String via = foundName.equals(directName) ? "" : " (via @" + simpleName(directName) + ")";
            report(JvmProblem.UNSUPPORTED_ANNOTATION_ON_GLUE, owner, method, "@" + simpleName(foundName) + via
                    + " works only on objects the framework makes, which this glue is not" + fix,
                    Map.of(ANNOTATION, directName));
        }
    }

    private @Nullable String findUnsupported(A annotation, Set<String> seen) {
        String name = backend.annotationName(annotation);
        if (unsupported.containsKey(name)) {
            return name;
        }
        if (!seen.add(name) || name.startsWith("java.lang.annotation.")) {
            return null;
        }
        C annotationType = backend.annotationType(annotation);
        if (annotationType == null) {
            return null;
        }
        for (A meta : backend.directAnnotations(annotationType)) {
            String metaFound = findUnsupported(meta, seen);
            if (metaFound != null) {
                return metaFound;
            }
        }
        return null;
    }

    private static String simpleName(String binaryName) {
        return binaryName.substring(Math.max(binaryName.lastIndexOf('.'), binaryName.lastIndexOf('$')) + 1);
    }

    private void reportExclusive(C owner, @Nullable M method, List<A> annotations, boolean classOnly) {
        Set<String> reported = new HashSet<>();
        Map<String, Map<String, String>> table = classOnly ? exclusiveOnClass : exclusive;
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            Map<String, String> allowed = findKept(table, annotation, new HashSet<>());
            if (allowed == null || allowed.containsKey(backend.binaryName(owner)) || !reported.add(name)) {
                continue;
            }
            String simple = simpleName(name);
            report(JvmProblem.EXCLUSIVE_ANNOTATION_MISPLACED, owner, method, "@" + simple
                    + " belongs only on " + String.join(", ", allowed.values())
                    + "; move it there so the scenario context reads it", Map.of(ANNOTATION, name));
        }
    }

    /**
     * The classes {@code annotation} is kept to by {@code kept}: as it is named there, or as an annotation it is
     * meta-annotated with is, such as a framework's test annotations sharing one meta-annotation.
     */
    private @Nullable Map<String, String> findKept(Map<String, Map<String, String>> kept, A annotation,
                                                   Set<String> seen) {
        String name = backend.annotationName(annotation);
        Map<String, String> found = kept.get(name);
        if (found != null || !seen.add(name) || name.startsWith("java.lang.annotation.")) {
            return found;
        }
        C annotationType = backend.annotationType(annotation);
        if (annotationType == null) {
            return null;
        }
        for (A meta : backend.directAnnotations(annotationType)) {
            Map<String, String> metaFound = findKept(kept, meta, seen);
            if (metaFound != null) {
                return metaFound;
            }
        }
        return null;
    }

    /** A context configurer as a problem names it: the class it is made with, else its own. */
    private String contextName(Configurer<C> configurer) {
        C subject = configurer.subject();
        return subject != null ? backend.simpleName(subject) + " (" + backend.simpleName(configurer.implementation())
                + ")" : backend.simpleName(configurer.implementation());
    }

    private List<Configurer<C>> readConfigured(List<C> glueTypes) {
        List<Configurer<C>> configured = new ArrayList<>();
        for (C type : glueTypes) {
            if (backend.kind(type) == ClassKind.ANNOTATION || !visible(type)) {
                continue;
            }
            addConfigured(type, null, backend.directAnnotations(type), configured);
            for (M method : declaredMethods(type)) {
                addConfigured(type, method, backend.annotations(method), configured);
            }
            for (GlueDialect dialect : dialects) {
                for (DialectConfigurer bound : dialect.configurers(context(dialect), type)) {
                    configured.add(dialectConfigurer(dialect, type, bound));
                }
            }
        }
        return configured;
    }

    /**
     * What {@code dialect} binds to {@code subject}: a configurer made with the class, for every scenario.
     *
     * @throws IllegalStateException if the dialect names a class that is not a public, concrete configurer with a
     *                               public constructor taking a {@link Class}: a dialect names its own configurers,
     *                               and reports one missing from the class path itself
     */
    private Configurer<C> dialectConfigurer(GlueDialect dialect, C subject, DialectConfigurer bound) {
        C impl = backend.resolve(bound.implementation());
        if (impl == null || !instantiableFromAnywhere(impl) || !isAssignableTo(bound.implementation(), CONFIGURER)
                || !hasPublicConstructor(impl, "java.lang.Class")) {
            throw new IllegalStateException("The " + dialect.id() + " dialect binds " + bound.implementation()
                    + " to " + backend.binaryName(subject) + ", which is not a public, concrete Configurer with a "
                    + "public constructor taking a Class");
        }
        return new Configurer<>(impl, bound.order(), GlueFilter.NONE, false, subject);
    }

    private void addConfigured(C owner, @Nullable M method, List<A> annotations, List<Configurer<C>> configured) {
        List<A> found = configuredByAnnotations(annotations);
        if (found.isEmpty()) {
            return;
        }
        Filter filter = filter(owner, method);
        if (!filter.failed()) {
            configured.addAll(configurers(owner, method, null, method == null ? owner : null, found, filter.data()));
        }
    }

    private List<A> configuredByAnnotations(List<A> annotations) {
        List<A> found = new ArrayList<>();
        collectConfiguredBy(annotations, found, new HashSet<>());
        return found;
    }

    private void collectConfiguredBy(List<A> annotations, List<A> found, Set<String> seen) {
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            if (name.equals(CONFIGURED_BY)) {
                found.add(annotation);
            } else if (name.equals(CONFIGURED_BY + ".List") || name.equals(CONFIGURED_BY + "$List")) {
                found.addAll(backend.repeatedAnnotations(annotation));
            } else if (!name.startsWith("java.lang.annotation.") && seen.add(name)) {
                C composed = backend.annotationType(annotation);
                if (composed != null && tagType(composed) == null) {
                    collectConfiguredBy(backend.directAnnotations(composed), found, seen);
                }
            }
        }
    }

    private List<Converter<C, M>> readConverters(List<C> glueTypes) {
        List<Converter<C, M>> read = new ArrayList<>();
        for (C type : glueTypes) {
            if (!visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : declaredMethods(type)) {
                List<Contribution.ConverterDeclaration> contributed = contribution(type, method).converters();
                boolean declared = hasConverterAnnotation(method);
                if (declared) {
                    if (!contributed.isEmpty()) {
                        report(JvmProblem.CONVERTER_ROLES, type, method,
                                "a method converts one way: it cannot declare multiple converter annotations");
                        continue;
                    }
                    Converter<C, M> converter = readConverter(type, method);
                    if (converter != null) {
                        read.add(converter);
                        claimed.add(method);
                    }
                } else if (!contributed.isEmpty()) {
                    boolean readAny = false;
                    for (Contribution.ConverterDeclaration declaration : contributed) {
                        Converter<C, M> fromDialect = readContributedConverter(type, method, declaration);
                        if (fromDialect != null) {
                            read.add(fromDialect);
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

    private boolean hasConverterAnnotation(M method) {
        return annotation(method, PARAMETER_TYPE) != null || annotation(method, DATA_TABLE_TYPE) != null
                || annotation(method, DOC_STRING_TYPE) != null || annotation(method, DEFAULT_CONVERTER) != null;
    }

    private @Nullable Converter<C, M> readConverter(C owner, M method) {
        A parameterType = annotation(method, PARAMETER_TYPE);
        A dataTableType = annotation(method, DATA_TABLE_TYPE);
        A docStringType = annotation(method, DOC_STRING_TYPE);
        A defaultConverter = annotation(method, DEFAULT_CONVERTER);
        int kinds = (parameterType != null ? 1 : 0) + (dataTableType != null ? 1 : 0)
                + (docStringType != null ? 1 : 0) + (defaultConverter != null ? 1 : 0);
        if (kinds > 1) {
            report(JvmProblem.CONVERTER_ROLES, owner, method,
                    "a method converts one way: it cannot be more than one of @ParameterType, @DataTableType, "
                    + "@DocStringType and @DefaultConverter");
            return null;
        }
        if (!callable(owner, method, "converter")) {
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reach(owner);
        List<JvmType> params = backend.parameterTypes(method);
        if (parameterType != null) {
            if (params.size() != 1 || !JvmTypes.is(params.get(0), "java.lang.String")) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @ParameterType method takes the captured value, a String");
                return null;
            }
            Map<String, Object> values = backend.annotationValues(parameterType);
            if (unresolved(values)) {
                return null;
            }
            String placeholder = values.get("value") instanceof String text ? text : "";
            if (hasDuplicateParameterType(owner, method, placeholder, reach)) {
                return null;
            }
            ParameterTypeSchema schema;
            String example = values.get("example") instanceof String text ? text : "";
            try {
                schema = new ParameterTypeSchema(placeholder,
                        strings(values.get("regexps")),
                        values.get("valueGroup") instanceof Integer group ? group : 0,
                        values.get("escape") instanceof String escape ? escape : "",
                        JvmTypes.simple(returned),
                        values.get("description") instanceof String description ? description : "",
                        "");
            } catch (IllegalArgumentException e) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method, String.valueOf(e.getMessage()));
                return null;
            }
            if (!example.isEmpty()) {
                try {
                    schema = new ParameterTypeSchema(schema.placeholder(), schema.regexps(), schema.valueGroup(),
                            schema.escape(), schema.type(), schema.description(), example);
                } catch (IllegalArgumentException e) {
                    // the type still serves its steps, its example left out: what is wrong is the example alone
                    report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method, String.valueOf(e.getMessage()),
                            Map.of(ATTRIBUTE, "example"));
                }
            }
            return indexed(converter(owner, method, ConverterKind.PARAMETER_TYPE, returned, List.of(), reach,
                    schema, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
        }
        if (dataTableType != null) {
            if (params.size() != 1 || !JvmTypes.is(params.get(0), DATA_TABLE)) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @DataTableType method takes the DataTable");
                return null;
            }
            if (hasDuplicateDataTableType(owner, method, returned, reach)) {
                return null;
            }
            return indexed(converter(owner, method, ConverterKind.DATA_TABLE_TYPE, returned, List.of(), reach,
                    null, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
        }
        if (docStringType != null) {
            if (params.size() != 1 || !JvmTypes.is(params.get(0), "java.lang.String")) {
                report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @DocStringType method takes the DocString's body, a String");
                return null;
            }
            Map<String, Object> values = backend.annotationValues(docStringType);
            if (unresolved(values)) {
                return null;
            }
            List<String> contentTypes = new ArrayList<>();
            for (String contentType : strings(values.get("value"))) {
                String normalized = contentType.strip().toLowerCase(Locale.ROOT);
                if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                    contentTypes.add(normalized);
                }
            }
            if (hasDuplicateDocStringType(owner, method, returned, contentTypes, reach)) {
                return null;
            }
            return indexed(converter(owner, method, ConverterKind.DOC_STRING_TYPE, returned, contentTypes, reach,
                    null, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
        }
        if (params.size() != 2 || !JvmTypes.is(params.get(0), "java.lang.Object")
                || !JvmTypes.is(params.get(1), "java.lang.reflect.Type")) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        if (hasDuplicateDefault(owner, method, DefaultKind.ANY, reach)) {
            return null;
        }
        return indexed(converter(owner, method, ConverterKind.DEFAULT, returned, List.of(), reach, null,
                new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
    }

    private @Nullable Converter<C, M> readContributedConverter(C owner, M method,
                                                               Contribution.ConverterDeclaration declaration) {
        if (!callable(owner, method, "converter")) {
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reach(owner);
        return switch (declaration) {
            case Contribution.ConverterDeclaration.ParameterType pt ->
                    hasDuplicateParameterType(owner, method, pt.schema().placeholder(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.PARAMETER_TYPE, pt.targetType(),
                                    List.of(), reach, pt.schema(), new DataTableInput.PickleFlowTable(), null,
                                    DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DataTableType dt ->
                    hasDuplicateDataTableType(owner, method, dt.targetType(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DATA_TABLE_TYPE, dt.targetType(),
                                    List.of(), reach, null, dt.input(), null, DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DocStringType ds ->
                    hasDuplicateDocStringType(owner, method, ds.targetType(), ds.contentTypes(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DOC_STRING_TYPE, ds.targetType(),
                                    ds.contentTypes(), reach, null, new DataTableInput.PickleFlowTable(), null,
                                    DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DefaultConverter dc ->
                    hasDuplicateDefault(owner, method, dc.kind(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DEFAULT, returned, List.of(), reach,
                                    null, new DataTableInput.PickleFlowTable(), dc.adapter(), dc.kind()));
        };
    }

    private Converter<C, M> converter(C owner, M method, ConverterKind kind, JvmType type, List<String> contentTypes,
                                      Reach reach, @Nullable ParameterTypeSchema parameterType,
                                      DataTableInput input, @Nullable TypeAdapter defaultAdapter,
                                      DefaultKind defaultKind) {
        return new Converter<>(owner, method, isStatic(method), kind, bridgeName(owner, method), type, contentTypes,
                reach, parameterType, input, defaultAdapter, defaultKind);
    }

    private Converter<C, M> indexed(Converter<C, M> converter) {
        switch (converter.kind()) {
            case PARAMETER_TYPE -> {
                ParameterTypeSchema schema = converter.parameterType();
                if (schema != null) {
                    parameterTypesByPlaceholder.computeIfAbsent(schema.placeholder(), k -> new ArrayList<>())
                            .add(converter);
                }
            }
            case DATA_TABLE_TYPE -> dataTableTypesByReturn
                    .computeIfAbsent(JvmTypes.erased(converter.type()), k -> new ArrayList<>())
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
        return converter;
    }

    private boolean hasDuplicateDefault(C owner, M method, DefaultKind kind, Reach reach) {
        for (Converter<C, M> other : defaultsByKind.getOrDefault(kind, List.of())) {
            if (Reaches.overlaps(other.reach(), reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "there is one @DefaultConverter, " + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateParameterType(C owner, M method, String placeholder, Reach reach) {
        for (Converter<C, M> other : parameterTypesByPlaceholder.getOrDefault(placeholder, List.of())) {
            if (Reaches.overlaps(other.reach(), reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "parameter type " + placeholder + " is declared twice, also by " + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDataTableType(C owner, M method, JvmType targetType, Reach reach) {
        for (Converter<C, M> other : dataTableTypesByReturn.getOrDefault(JvmTypes.erased(targetType), List.of())) {
            if (other.type().equals(targetType) && Reaches.overlaps(other.reach(), reach)) {
                report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "two @DataTableType methods convert into " + JvmTypes.display(targetType) + ", also "
                        + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDocStringType(C owner, M method, JvmType targetType, List<String> contentTypes,
                                              Reach reach) {
        List<String> keys = contentTypes.isEmpty() ? List.of("") : contentTypes;
        for (String key : keys) {
            for (Converter<C, M> other : docStringTypesByContentType.getOrDefault(key, List.of())) {
                if (other.type().equals(targetType) && Reaches.overlaps(other.reach(), reach)) {
                    report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                            "two @DocStringType methods convert the same content type into "
                            + JvmTypes.display(targetType) + ", also " + overlapping(other, reach));
                    return true;
                }
            }
        }
        return false;
    }

    private String describe(Converter<C, M> converter) {
        return backend.simpleName(converter.owner()) + "." + backend.name(converter.method());
    }

    /** The converter a new one clashes with, and why: their reaches overlap. */
    private String overlapping(Converter<C, M> other, Reach reach) {
        return describe(other) + " (" + Reaches.describe(other.reach()) + "), whose reach overlaps this "
                + Reaches.describe(reach);
    }

    private List<GlueStep<C, M>> readSteps(List<C> glueTypes, List<Converter<C, M>> allConverters) {
        List<GlueStep<C, M>> steps = new ArrayList<>();
        for (C type : glueTypes) {
            if (!visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (A annotation : backend.annotations(method)) {
                    ComposedAnnotations.collectBindings(backend, annotation, STEP, collected);
                }
                List<Contribution.StepDeclaration> contributed = contribution(type, method).steps();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !callable(type, method, "step")
                        || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    if (unresolved(binding)) {
                        continue;
                    }
                    GlueStep<C, M> step = step(type, method, binding, allConverters);
                    if (step != null) {
                        steps.add(step);
                    }
                }
                for (Contribution.StepDeclaration declaration : contributed) {
                    GlueStep<C, M> step = step(type, method, declaration.kind(), declaration.pattern(),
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

    private @Nullable GlueStep<C, M> step(C owner, M method, Map<String, Object> binding,
                                          List<Converter<C, M>> allConverters) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        StepType.Kind kind = enumValue(StepType.Kind.class, binding.get("kind"), StepType.Kind.ANY);
        StepType.PatternKind patternKind = enumValue(StepType.PatternKind.class, binding.get("patternKind"),
                StepType.PatternKind.EXPRESSION);
        String deprecated = binding.get("deprecated") instanceof String text ? text : "";
        String description = binding.get("description") instanceof String text ? text : "";
        return step(owner, method, kind, pattern, patternKind, description, deprecated, allConverters);
    }

    private @Nullable GlueStep<C, M> step(C owner, M method, StepType.Kind kind, String rawPattern,
                                          StepType.PatternKind patternKind, String description,
                                          String rawDeprecated, List<Converter<C, M>> allConverters) {
        Reach stepReach = reach(owner);
        ReachConverters<C, M> visible = reachConverters(stepReach, allConverters);
        String pattern = rawPattern.strip();
        Bound<C, M> bound = quietly(() -> bind(owner, method, kind, pattern, patternKind, visible));
        if (bound == null && hasPackageConverters) {
            // converters the step's reach does not cover may be what it needs: it is read with them, to be shown
            // for what it is, and refused
            ReachConverters<C, M> every = everyConverter(allConverters);
            Bound<C, M> outOfReach = quietly(() -> bind(owner, method, kind, pattern, patternKind, every));
            if (outOfReach != null) {
                GlueStep<C, M> broken = finish(owner, method, kind, pattern, patternKind, description,
                        rawDeprecated, outOfReach, stepReach);
                if (broken != null) {
                    brokenSteps.add(broken);
                    report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                            "it needs " + outOfReachConverters(broken) + ", which reaches none of the features it "
                            + "reaches");
                }
                return null;
            }
        }
        if (bound == null) {
            // read again, to report why it cannot be bound
            bind(owner, method, kind, pattern, patternKind, visible);
            return null;
        }
        return finish(owner, method, kind, pattern, patternKind, description, rawDeprecated, bound, stepReach);
    }

    /** What a step is bound to: how each capture and its block convert. */
    private record Bound<C, M>(List<Conversion<C, M>> conversions, List<StepType.Parameter> parameters, Block block,
                               @Nullable TableConversion<C, M> table, @Nullable DocConversion<C, M> docString,
                               StepType.TableHeader header) {}

    /**
     * Binds a step's captures and block with the converters given, reporting why it cannot be; changes nothing
     * else, so it can be tried quietly.
     */
    private @Nullable Bound<C, M> bind(C owner, M method, StepType.Kind kind, String pattern,
                                       StepType.PatternKind patternKind, ReachConverters<C, M> visible) {
        if (pattern.isEmpty()) {
            report(JvmProblem.STEP_PATTERN_MISSING, owner, method, "a step definition needs a pattern",
                    Map.of(PATTERN, pattern));
            return null;
        }
        List<String> captures;
        try {
            captures = visible.notation().captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""));
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_PATTERN_INVALID, owner, method,
                    "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage(), Map.of(PATTERN, pattern));
            return null;
        }
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != captures.size() && params.size() != captures.size() + 1) {
            report(JvmProblem.STEP_PARAMETER_COUNT, owner, method,
                    "it takes " + params.size() + (params.size() == 1 ? " parameter" : " parameters") + ", but \""
                    + pattern + "\" captures " + captures.size() + ": it should take " + captures.size() + ", or "
                    + (captures.size() + 1) + " with a table or DocString", Map.of(PATTERN, pattern));
            return null;
        }
        List<Conversion<C, M>> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(params.size());
        for (int i = 0; i < captures.size(); i++) {
            JvmType paramType = params.get(i);
            String paramName = parameterName(method, i);
            Conversion<C, M> conversion = captureConversion(captures.get(i), paramType, i, visible);
            if (conversion == null) {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "parameter '" + paramName + "' is " + JvmTypes.display(paramType) + ", which "
                        + (captures.get(i).isEmpty() ? "a regular expression group (a String)" : captures.get(i))
                        + " cannot become without a @DefaultConverter", Map.of(PARAMETER, paramName));
                return null;
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(paramName, JvmTypes.simple(paramType)));
        }
        Block block = Block.NONE;
        TableConversion<C, M> table = null;
        DocConversion<C, M> docString = null;
        StepType.TableHeader header = StepType.TableHeader.NONE;
        if (params.size() == captures.size() + 1) {
            int last = params.size() - 1;
            BlockResolution<C, M> resolved = resolveBlock(owner, method, last, pattern, visible);
            if (resolved == null) {
                return null;
            }
            block = resolved.block();
            table = resolved.table();
            docString = resolved.docString();
            stepParameters.add(StepType.Parameter.of(parameterName(method, last), JvmTypes.simple(params.get(last))));
            // a header names what a converter makes records of; a DataTable or an adapted table has none
            if (table != null && (table.converter() != null || table.defaultConverter() != null)) {
                header = tableHeader(params.get(last), table.transpose());
            }
        }
        return new Bound<>(conversions, stepParameters, block, table, docString, header);
    }

    /** Makes a bound step: its filter, bridge and id. */
    private @Nullable GlueStep<C, M> finish(C owner, M method, StepType.Kind kind, String pattern,
                                            StepType.PatternKind patternKind, String description,
                                            String rawDeprecated, Bound<C, M> bound, Reach stepReach) {
        String deprecated = rawDeprecated;
        if (deprecated.isEmpty() && annotation(method, ComposedAnnotations.DEPRECATED) != null) {
            deprecated = "Deprecated";
        }
        StepType.Argument argument = switch (bound.block()) {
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
        try {
            StepType stepType = new StepType(stepId(owner, method), kind, pattern, patternKind, bound.parameters(),
                    argument, description, deprecated, filter.where(), bound.header());
            return new GlueStep<>(owner, method, isStatic(method), stepType, bound.conversions(), bound.block(),
                    bound.table(), bound.docString(), bridgeMethod, filter.data(), stepReach);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_DEFINITION_INVALID, owner, method, String.valueOf(e.getMessage()));
            return null;
        }
    }

    /** Runs {@code read} with no problem reported. */
    private <T> @Nullable T quietly(Supplier<@Nullable T> read) {
        quiet++;
        try {
            return read.get();
        } finally {
            quiet--;
        }
    }

    /** Every converter, whatever its reach: what a step could be bound to if its glue reached further. */
    private ReachConverters<C, M> everyConverter(List<Converter<C, M>> allConverters) {
        ReachConverters<C, M> every = everyConverter;
        if (every == null) {
            every = buildReachConverters(allConverters, converter -> true);
            everyConverter = every;
        }
        return every;
    }

    /** The converters a step is bound to that do not cover its reach, as {@code Owner.method}s. */
    private String outOfReachConverters(GlueStep<C, M> step) {
        Set<String> names = new LinkedHashSet<>();
        for (Converter<C, M> converter : GlueQueries.converters(step)) {
            if (!Reaches.covers(converter.reach(), step.reach())) {
                names.add(describe(converter) + " (" + converter.reach().visibility().name().toLowerCase(Locale.ROOT)
                        + " glue of " + converter.reach().packageName() + ")");
            }
        }
        return String.join(" and ", names);
    }

    /** {@code owner#method}, then {@code owner#method#2} and on for the next bindings of the name in the class. */
    private String stepId(C owner, M method) {
        String base = backend.binaryName(owner) + "#" + backend.name(method);
        String id = base;
        for (int suffix = 2; !stepIds.add(id); suffix++) {
            id = base + "#" + suffix;
        }
        return id;
    }

    /**
     * The header a table converted into {@code type} is expected to have: the components of the record it is, or of
     * the record a {@code List}, {@code Set}, {@code Collection} or {@code Iterable} of it holds, as an object mapper
     * names columns; down the first column when the table is transposed.
     */
    private StepType.TableHeader tableHeader(JvmType type, boolean transposed) {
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

    private static <C, M> @Nullable Conversion<C, M> captureConversion(String placeholder, JvmType type, int index,
                                                                       ReachConverters<C, M> visible) {
        Converter<C, M> declared = visible.byPlaceholder().get(placeholder);
        if (declared != null && JvmTypes.sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted<>(declared);
        }
        if (JvmTypes.is(type, "java.lang.String")) {
            return new Conversion.Raw<>();
        }
        if (declared == null) {
            String declaredType = visible.parameterTypes().stream()
                    .filter(pt -> pt.placeholder().equals(placeholder))
                    .map(ParameterTypeSchema::type)
                    .findFirst()
                    .orElse("");
            Map<String, String> parsers = PARSERS.get(declaredType);
            String call = parsers != null ? parsers.get(JvmTypes.erased(type)) : null;
            if (call != null) {
                return new Conversion.Parsed<>(call);
            }
        }
        Converter<C, M> fallback = visible.defaults().forCapture();
        return fallback != null ? new Conversion.Defaulted<>(fallback, index) : null;
    }

    private @Nullable BlockResolution<C, M> resolveBlock(C owner, M method, int lastIndex, String pattern,
                                                         ReachConverters<C, M> visible) {
        JvmType type = backend.parameterTypes(method).get(lastIndex);
        boolean isPfTable = JvmTypes.is(type, DATA_TABLE);
        boolean isPfDoc = JvmTypes.is(type, DOC_STRING);
        TypeAdapter tableAdapter = isPfTable ? null : dataTableAdapter(type);
        TypeAdapter docAdapter = isPfDoc ? null : docStringAdapter(type);
        boolean isDataTable = isPfTable || tableAdapter != null;
        boolean isDocString = isPfDoc || docAdapter != null;
        boolean transpose = hasParameterAnnotation(method, lastIndex, TRANSPOSE) || isTransposed(method, lastIndex);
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
                        "@Transpose transposes a DataTable, not a DocString",
                        Map.of(PARAMETER, parameterName(method, lastIndex)));
            } else if (transpose) {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "its last parameter, of type " + JvmTypes.display(type) + ", takes a transposed DataTable, "
                        + "which needs a @DataTableType or a @DefaultConverter",
                        Map.of(PARAMETER, parameterName(method, lastIndex)));
            } else {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "its last parameter, of type " + JvmTypes.display(type) + ", is no capture of \"" + pattern
                        + "\"; as a table or DocString it needs a @DataTableType, a @DocStringType or a "
                        + "@DefaultConverter, unless it is a DataTable or a DocString",
                        Map.of(PARAMETER, parameterName(method, lastIndex)));
            }
            return null;
        }
        if (isDataTable) {
            return new BlockResolution<>(Block.DATA_TABLE,
                    new TableConversion<>(transpose, tableConverter, null, tableAdapter), null);
        }
        if (isDocString) {
            return new BlockResolution<>(Block.DOC_STRING, null,
                    new DocConversion<>(true, List.of(), null, docAdapter));
        }
        if (transpose) {
            return new BlockResolution<>(Block.DATA_TABLE,
                    new TableConversion<>(true, tableConverter, tableDefault, null), null);
        }
        if (tableConverter != null || !docConverters.isEmpty()) {
            TableConversion<C, M> table = tableConverter != null
                    ? new TableConversion<>(false, tableConverter, tableDefault, null) : null;
            DocConversion<C, M> doc = !docConverters.isEmpty()
                    ? new DocConversion<>(false, docConverters, docDefault, null) : null;
            Block block = table != null && doc != null ? Block.ANY
                    : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            return new BlockResolution<>(block, table, doc);
        }
        if (docDefault != null) {
            return new BlockResolution<>(Block.ANY,
                    new TableConversion<>(false, null, tableDefault, null),
                    new DocConversion<>(false, List.of(), docDefault, null));
        }
        return new BlockResolution<>(Block.DATA_TABLE,
                new TableConversion<>(false, null, tableDefault, null), null);
    }

    private static <C, M> @Nullable Converter<C, M> tableDefault(JvmType type, Defaults<C, M> defaults) {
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

    private List<Hook<C, M>> readHooks(List<C> glueTypes) {
        List<Hook<C, M>> hooks = new ArrayList<>();
        for (C type : glueTypes) {
            if (!visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (A annotation : backend.annotations(method)) {
                    ComposedAnnotations.collectBindings(backend, annotation, AROUND, collected);
                }
                List<Contribution.HookDeclaration> contributed = contribution(type, method).hooks();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !callable(type, method, "around")
                        || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    if (unresolved(binding)) {
                        continue;
                    }
                    Hook<C, M> around = around(type, method, binding);
                    if (around != null) {
                        hooks.add(around);
                    }
                }
                for (Contribution.HookDeclaration declaration : contributed) {
                    Hook<C, M> hook = hook(type, method, declaration);
                    if (hook != null) {
                        hooks.add(hook);
                    }
                }
            }
        }
        return hooks;
    }

    private @Nullable Hook<C, M> around(C owner, M method, Map<String, Object> binding) {
        String scope = binding.get("scope") instanceof String text ? text.strip() : "";
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, owner, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule, scenario and step",
                    Map.of(SCOPE, scope));
            return null;
        }
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1 || !JvmTypes.is(params.get(0), EXECUTION)) {
            report(JvmProblem.HOOK_PARAMETERS_INVALID, owner, method,
                    "an around method takes the wrapped run, an " + EXECUTION);
            return null;
        }
        int order = binding.get("order") instanceof Integer number ? number : 0;
        return buildHook(owner, method, scope, HookPhase.AROUND, order, "", new HookParameter.ExecutionParameter());
    }

    private @Nullable Hook<C, M> hook(C owner, M method, Contribution.HookDeclaration declaration) {
        String scope = declaration.scope().strip();
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, owner, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule, scenario and step",
                    Map.of(SCOPE, scope));
            return null;
        }
        return buildHook(owner, method, scope, declaration.phase(), declaration.order(), declaration.tagExpression(),
                declaration.parameter());
    }

    private @Nullable Hook<C, M> buildHook(C owner, M method, String scope, HookPhase phase, int order,
                                           String tagExpression, HookParameter parameter) {
        if (scope.equals(RUN)) {
            A where = firstWhere(backend.annotations(method));
            if (where != null) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run around wraps the whole run: @Where does not apply to it",
                        Map.of(ANNOTATION, backend.annotationName(where)));
                return null;
            }
            if (!tagExpression.isBlank()) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run hook wraps the whole run: a tag expression does not apply to it");
                return null;
            }
            return new Hook<>(owner, method, isStatic(method), scope, order, bridgeName(owner, method),
                    GlueFilter.NONE, reach(owner), phase, parameter);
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
        return new Hook<>(owner, method, isStatic(method), scope, order, bridgeName(owner, method), data,
                reach(owner), phase, parameter);
    }

    private List<Observer<C, M>> readObservers(List<C> glueTypes) {
        List<Observer<C, M>> observers = new ArrayList<>();
        for (C type : glueTypes) {
            if (!visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : declaredMethods(type)) {
                A observer = annotation(method, OBSERVER);
                if (observer == null || !callable(type, method, "observer") || !onlyOneKind(type, method)) {
                    continue;
                }
                claimed.add(method);
                Map<String, Object> values = backend.annotationValues(observer);
                if (unresolved(values)) {
                    continue;
                }
                Observer<C, M> read = observer(type, method, values);
                if (read != null) {
                    observers.add(read);
                }
            }
        }
        return observers;
    }

    private @Nullable Observer<C, M> observer(C owner, M method, Map<String, Object> values) {
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1 || params.get(0).kind() != JvmType.Kind.CLASS) {
            report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        JvmType param = params.get(0);
        if (!isAssignableTo(param.name(), EVENT) && !isAssignableTo(EVENT, param.name())
                && !param.name().equals("java.lang.Object")) {
            report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        A where = firstWhere(backend.annotations(method));
        if (where != null) {
            report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                    "an observer sees the whole run: @Where does not apply to it",
                    Map.of(ANNOTATION, backend.annotationName(where)));
            return null;
        }
        int order = values.get("order") instanceof Integer number ? number : 0;
        return new Observer<>(owner, method, isStatic(method), param, order, bridgeName(owner, method), reach(owner));
    }

    private @Nullable Policy<C> policy(C tag, A policyBy, GlueFilter filter) {
        Map<String, Object> values = backend.annotationValues(policyBy);
        if (unresolved(values)) {
            return null;
        }
        if (!(values.get("value") instanceof JvmType middlewareType) || middlewareType.kind() != JvmType.Kind.CLASS) {
            report(JvmProblem.POLICY_BY_CLASS_MISSING, tag, null, "@PolicyBy names no class");
            return null;
        }
        C middleware = backend.resolve(middlewareType.name());
        boolean valid = middleware != null && instantiableFromAnywhere(middleware)
                && isAssignableTo(middlewareType.name(), MIDDLEWARE)
                && hasPublicConstructor(middleware, backend.binaryName(tag));
        if (!valid) {
            report(JvmProblem.POLICY_BY_CLASS_INVALID, tag, null,
                    "@PolicyBy(" + JvmTypes.simple(middlewareType) + ".class) needs a public, concrete Middleware "
                    + "class with a public constructor taking a @" + backend.simpleName(tag));
            return null;
        }
        int order = values.get("order") instanceof Integer value ? value : 0;
        return new Policy<>(Objects.requireNonNull(middleware), order, filter);
    }

    /**
     * The configurers {@code found} names: made from {@code tag} when it is given and they take it, else with
     * {@code onClass}, the class carrying them, when it is given and they take a {@link Class}, else by their public
     * no-argument constructor.
     */
    private List<Configurer<C>> configurers(C whereOwner, @Nullable M whereMethod, @Nullable C tag,
                                            @Nullable C onClass, List<A> found, GlueFilter filter) {
        List<Configurer<C>> result = new ArrayList<>();
        for (A annotation : found) {
            Map<String, Object> values = backend.annotationValues(annotation);
            if (unresolved(values)) {
                continue;
            }
            if (!(values.get("value") instanceof JvmType implType) || implType.kind() != JvmType.Kind.CLASS) {
                report(JvmProblem.CONFIGURED_BY_CLASS_MISSING, whereOwner, whereMethod, "@ConfiguredBy names no class");
                continue;
            }
            C impl = backend.resolve(implType.name());
            boolean takesTag = tag != null && impl != null && hasPublicConstructor(impl, backend.binaryName(tag));
            boolean takesClass = tag == null && onClass != null && impl != null
                    && hasPublicConstructor(impl, "java.lang.Class");
            boolean noArgs = impl != null && hasPublicNoArgConstructor(impl);
            boolean constructible = takesTag || takesClass || noArgs;
            if (impl == null || !instantiableFromAnywhere(impl)
                    || !isAssignableTo(implType.name(), CONFIGURER) || !constructible) {
                report(JvmProblem.CONFIGURED_BY_CLASS_INVALID, whereOwner, whereMethod,
                        "@ConfiguredBy(" + JvmTypes.simple(implType) + ".class) needs a public, concrete Configurer "
                        + "class");
                continue;
            }
            int order = values.get("order") instanceof Integer value ? value : 0;
            if (takesClass) {
                C targetClass = Objects.requireNonNull(onClass);
                keepExclusive(exclusive, values.get("exclusive"), targetClass, impl);
                keepExclusive(exclusiveOnClass, values.get("exclusiveOnClass"), targetClass, impl);
                keepUnsupported(values.get("unsupported"), values.get("managed"));
            }
            result.add(new Configurer<C>(impl, order, filter, takesTag, takesClass ? onClass : null));
        }
        return result;
    }

    private TagDefinition.Resource resource(A shared) {
        Map<String, Object> values = backend.annotationValues(shared);
        String name = text(values.get("value"));
        String access = text(values.get("access"));
        String attribute = text(values.get("accessAttribute"));
        return new TagDefinition.Resource(name,
                access.isEmpty() ? Lock.Access.WRITE : Lock.Access.valueOf(access), attribute);
    }

    private TagDefinition.@Nullable Pool pool(C tag, A group) {
        Map<String, Object> values = backend.annotationValues(group);
        String name = text(values.get("value"));
        return switch (text(values.get("strategy"))) {
            case "PARALLEL" -> null;
            case "POOL" -> {
                int size = values.get("concurrency") instanceof Integer concurrency ? concurrency : 0;
                if (size < 1) {
                    throw new IllegalArgumentException("@" + backend.simpleName(tag) + " is a pool of " + size
                            + " permits; @Group(strategy = POOL) needs a positive concurrency");
                }
                yield new TagDefinition.Pool(name, size);
            }
            default -> new TagDefinition.Pool(name, 1);
        };
    }

    private Filter filter(C owner, @Nullable M method) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = method != null
                && !conditions(owner, method, backend.annotations(method), queries, tags, whereParts);
        for (C current = owner; current != null; current = backend.enclosingClass(current)) {
            failed |= !conditions(current, null, backend.directAnnotations(current), queries, tags, whereParts);
        }
        failed |= !conditions(owner, null, backend.packageAnnotations(owner), queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    private Filter tagFilter(C tag) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = !conditions(tag, null, backend.directAnnotations(tag), queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    /**
     * Adds the {@code @Where} queries and tag conditions of {@code annotations} to the lists.
     *
     * @return whether all of them were read; a value the backend cannot evaluate fails them without a problem
     */
    private boolean conditions(C owner, @Nullable M method, List<A> annotations, List<String> queries,
                               List<GlueFilter.TagCondition> tags, List<String> whereParts) {
        boolean read = true;
        for (A annotation : annotations) {
            for (Object query : whereQueries(annotation)) {
                if (!(query instanceof String text)) {
                    read = false;
                    continue;
                }
                try {
                    Queries.parse(text);
                    queries.add(text);
                    String parenthesized = QueryText.parenthesize(text);
                    if (!parenthesized.isEmpty()) {
                        whereParts.add(parenthesized);
                    }
                } catch (QuerySyntaxException e) {
                    report(JvmProblem.WHERE_INVALID, owner, method,
                            "@Where(\"" + text + "\") cannot be read: " + e.getMessage(), Map.of(QUERY, text));
                    read = false;
                }
            }
            if (backend.annotationName(annotation).equals(WHERE)) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            TagType tagType = annotationType == null ? null : tagType(annotationType);
            if (tagType != null) {
                Map<String, Object> explicitByName = new LinkedHashMap<>();
                for (Map.Entry<String, Object> entry : backend.explicitValues(annotation).entrySet()) {
                    TagAttribute attribute = tagType.attribute(entry.getKey()).orElse(null);
                    if (attribute == null) {
                        continue;
                    }
                    if (containsUnresolved(entry.getValue())) {
                        read = false;
                        continue;
                    }
                    try {
                        explicitByName.put(attribute.name(),
                                TagValues.plain(filterPlain(entry.getValue()), attribute.type()));
                    } catch (RuntimeException e) {
                        report(JvmProblem.WHERE_INVALID, owner, method,
                                "@" + tagType.name() + "'s '" + entry.getKey() + "' cannot be read: "
                                + e.getMessage());
                        read = false;
                    }
                }
                tags.add(new GlueFilter.TagCondition(tagType, explicitByName));
                whereParts.add(QueryText.tagQuery(tagType, explicitByName));
            }
        }
        return read;
    }

    /** A tag attribute value as filters match it: a class by its canonical name, a nested annotation as its map. */
    private Object filterPlain(Object value) {
        if (value instanceof JvmType type) {
            return JvmTypes.erased(type);
        }
        if (value instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(filterPlain(Objects.requireNonNull(item)));
            }
            return items;
        }
        A nested = backend.nested(value);
        if (nested != null) {
            Map<String, Object> entries = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : backend.explicitValues(nested).entrySet()) {
                entries.put(entry.getKey(), filterPlain(entry.getValue()));
            }
            return entries;
        }
        return value;
    }

    /** @return the first of {@code annotations} that is or composes a {@code @Where}, or {@code null} */
    private @Nullable A firstWhere(List<A> annotations) {
        for (A annotation : annotations) {
            if (!whereQueries(annotation).isEmpty()) {
                return annotation;
            }
        }
        return null;
    }

    /** The {@code value}s of the {@code @Where}s {@code annotation} is or composes: strings, or unresolved values. */
    private List<Object> whereQueries(A annotation) {
        List<A> found = new ArrayList<>();
        ComposedAnnotations.collectTargetAnnotations(backend, annotation, WHERE, found);
        List<Object> queries = new ArrayList<>(found.size());
        for (A where : found) {
            Object value = backend.annotationValues(where).get("value");
            if (value instanceof String || value instanceof Unresolved) {
                queries.add(value);
            }
        }
        return queries;
    }

    private Reach reach(C owner) {
        String ownerName = backend.binaryName(owner);
        Reach cached = reachCache.get(ownerName);
        if (cached != null) {
            return cached;
        }
        Reach reach = Reaches.of(backend, owner);
        reachCache.put(ownerName, reach);
        return reach;
    }

    private ReachConverters<C, M> reachConverters(Reach stepReach, List<Converter<C, M>> allConverters) {
        if (!hasPackageConverters) {
            ReachConverters<C, M> global = globalConverters;
            if (global == null) {
                global = buildReachConverters(stepReach, allConverters);
                globalConverters = global;
            }
            return global;
        }
        return convertersByReach.computeIfAbsent(stepReach, reach -> buildReachConverters(reach, allConverters));
    }

    private static <C, M> ReachConverters<C, M> buildReachConverters(Reach stepReach,
                                                                     List<Converter<C, M>> allConverters) {
        return buildReachConverters(allConverters, converter -> Reaches.covers(converter.reach(), stepReach));
    }

    private static <C, M> ReachConverters<C, M> buildReachConverters(List<Converter<C, M>> allConverters,
                                                                     Predicate<Converter<C, M>> serves) {
        List<Converter<C, M>> visibleConverters = new ArrayList<>();
        Map<String, Converter<C, M>> byPlaceholder = new HashMap<>();
        Map<String, Converter<C, M>> tableByReturn = new HashMap<>();
        Map<String, List<Converter<C, M>>> docsByReturn = new HashMap<>();
        Map<String, ParameterTypeSchema> visibleParameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            visibleParameterTypes.put(builtIn.placeholder(), builtIn);
        }
        Converter<C, M> anyDefault = null;
        Converter<C, M> parameterDefault = null;
        Converter<C, M> tableEntryDefault = null;
        Converter<C, M> tableCellDefault = null;
        for (Converter<C, M> converter : allConverters) {
            if (!serves.test(converter)) {
                continue;
            }
            visibleConverters.add(converter);
            switch (converter.kind()) {
                case PARAMETER_TYPE -> {
                    ParameterTypeSchema schema = converter.parameterType();
                    if (schema != null) {
                        byPlaceholder.put(schema.placeholder(), converter);
                        visibleParameterTypes.put(schema.placeholder(), schema);
                    }
                }
                case DATA_TABLE_TYPE -> tableByReturn.putIfAbsent(JvmTypes.erased(converter.type()), converter);
                case DOC_STRING_TYPE -> docsByReturn
                        .computeIfAbsent(JvmTypes.erased(converter.type()), k -> new ArrayList<>())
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
        Defaults<C, M> defaults = new Defaults<>(anyDefault, parameterDefault, tableEntryDefault, tableCellDefault);
        List<ParameterTypeSchema> parameterTypes = List.copyOf(visibleParameterTypes.values());
        return new ReachConverters<>(List.copyOf(visibleConverters), Map.copyOf(byPlaceholder), tableByReturn,
                docsByReturn, parameterTypes, defaults, StepMatcher.notation(parameterTypes));
    }

    /** Glue of another build module applies only when it is library glue, or a dialect's. */
    private boolean visible(C type) {
        return backend.origin(type) != GlueBackend.Origin.EXTERNAL
                || reach(type).visibility() == Visibility.LIBRARY
                || declaredByDialect(type);
    }

    private boolean declaredByDialect(C type) {
        for (GlueDialect dialect : dialects) {
            if (dialect.declaresGlue(context(dialect), type)) {
                return true;
            }
        }
        return false;
    }

    private boolean callable(C owner, M method, String what) {
        if (backend.methodModifiers(method).contains(JvmModifier.PRIVATE)) {
            report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method, "a " + what + " method cannot be private");
            return false;
        }
        for (C current = owner; current != null; current = backend.enclosingClass(current)) {
            if (backend.classModifiers(current).contains(JvmModifier.PRIVATE)) {
                report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "its class " + backend.simpleName(current) + " cannot be private");
                return false;
            }
        }
        if (!isStatic(method)) {
            Set<JvmModifier> modifiers = backend.classModifiers(owner);
            ClassKind kind = backend.kind(owner);
            boolean inner = backend.enclosingClass(owner) != null && !modifiers.contains(JvmModifier.STATIC);
            if (kind == ClassKind.INTERFACE || kind == ClassKind.ANNOTATION
                    || modifiers.contains(JvmModifier.ABSTRACT) || inner) {
                report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, owner, method,
                        "an instance " + what + " method must be in a concrete top-level or static nested class");
                return false;
            }
        }
        return true;
    }

    private boolean instantiableFromAnywhere(C type) {
        ClassKind kind = backend.kind(type);
        boolean reachable = kind != ClassKind.INTERFACE && kind != ClassKind.ANNOTATION
                && !backend.classModifiers(type).contains(JvmModifier.ABSTRACT);
        for (C current = type; current != null; current = backend.enclosingClass(current)) {
            Set<JvmModifier> modifiers = backend.classModifiers(current);
            reachable &= modifiers.contains(JvmModifier.PUBLIC)
                    && (backend.enclosingClass(current) == null || modifiers.contains(JvmModifier.STATIC));
        }
        return reachable;
    }

    private boolean hasPublicConstructor(C owner, String parameterType) {
        for (M constructor : backend.constructors(owner)) {
            List<JvmType> params = backend.parameterTypes(constructor);
            if (backend.methodModifiers(constructor).contains(JvmModifier.PUBLIC) && params.size() == 1
                    && params.get(0).kind() == JvmType.Kind.CLASS && params.get(0).name().equals(parameterType)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPublicNoArgConstructor(C owner) {
        for (M constructor : backend.constructors(owner)) {
            if (backend.methodModifiers(constructor).contains(JvmModifier.PUBLIC)
                    && backend.parameterTypes(constructor).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private boolean isAssignableTo(String sub, String target) {
        return isAssignableTo(sub, target, new HashSet<>());
    }

    private boolean isAssignableTo(String sub, String target, Set<String> seen) {
        if (sub.equals(target) || target.equals("java.lang.Object")) {
            return true;
        }
        if (!seen.add(sub)) {
            return false;
        }
        C info = backend.resolve(sub);
        if (info == null) {
            return false;
        }
        for (String supertype : backend.supertypes(info)) {
            if (isAssignableTo(supertype, target, seen)) {
                return true;
            }
        }
        return false;
    }

    private boolean onlyOneKind(C owner, M method) {
        if (claimed.contains(method)) {
            report(JvmProblem.GLUE_METHOD_ROLES, owner, method,
                    "a glue method is a converter, a step, an around or an observer, not more than one");
            return false;
        }
        return true;
    }

    private @Nullable TagType tagType(C type) {
        String name = backend.binaryName(type);
        if (tagTypesByName.containsKey(name)) {
            return tagTypesByName.get(name);
        }
        TagType read = null;
        try {
            read = backend.tagType(type);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.META_UNREADABLE, type, null, "its @Meta cannot be read: " + e.getMessage());
        }
        tagTypesByName.put(name, read);
        return read;
    }

    /** The methods of a class that may be glue: those written in it, but for the twins of static glue. */
    private List<M> declaredMethods(C type) {
        List<M> methods = new ArrayList<>(writtenMethods(type));
        methods.removeIf(method -> hasStaticTwin(type, method));
        return methods;
    }

    /**
     * Whether an instance method of a nested class stands in for a static method of its enclosing class with the
     * same name and parameters, as a Kotlin companion object's {@code @JvmStatic} function does: the static method,
     * which carries its annotations too, is the glue.
     */
    private boolean hasStaticTwin(C type, M method) {
        C enclosing = backend.enclosingClass(type);
        if (enclosing == null || isStatic(method)) {
            return false;
        }
        String name = backend.name(method);
        String signature = signature(method);
        for (M candidate : writtenMethods(enclosing)) {
            if (isStatic(candidate) && backend.name(candidate).equals(name) && signature(candidate).equals(signature)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The methods written in a class, without constructors and the methods compilers generate (synthetic, bridge and
     * Kotlin {@code $default} methods), by name and erased parameter types.
     */
    private List<M> writtenMethods(C type) {
        List<M> methods = new ArrayList<>();
        for (M method : backend.methods(type)) {
            Set<JvmModifier> modifiers = backend.methodModifiers(method);
            String name = backend.name(method);
            if (name.startsWith("<")
                    || modifiers.contains(JvmModifier.SYNTHETIC) || modifiers.contains(JvmModifier.BRIDGE)
                    || name.endsWith("$default")) {
                continue;
            }
            methods.add(method);
        }
        methods.sort(Comparator.comparing(backend::name).thenComparing(this::signature));
        return methods;
    }

    private String bridgeName(C owner, M method) {
        String name = backend.name(method);
        Map<String, List<String>> byName = sortedSignaturesByType.computeIfAbsent(backend.binaryName(owner),
                ignored -> sortedSignatures(owner));
        List<String> signatures = byName.getOrDefault(name, List.of());
        int rank = signatures.indexOf(signature(method));
        int binding = bindings.merge(method, 1, Integer::sum) - 1;
        return name + "_" + Math.max(0, rank) + "_" + binding;
    }

    private Map<String, List<String>> sortedSignatures(C owner) {
        Map<String, List<String>> byName = new HashMap<>();
        for (M candidate : writtenMethods(owner)) {
            byName.computeIfAbsent(backend.name(candidate), k -> new ArrayList<>()).add(signature(candidate));
        }
        byName.values().forEach(list -> list.sort(Comparator.naturalOrder()));
        return byName;
    }

    private String signature(M method) {
        List<String> params = new ArrayList<>();
        for (JvmType param : backend.parameterTypes(method)) {
            params.add(JvmTypes.erased(param));
        }
        return String.join(",", params);
    }

    private boolean isStatic(M method) {
        return backend.methodModifiers(method).contains(JvmModifier.STATIC);
    }

    private String parameterName(M method, int index) {
        String name = backend.parameterName(method, index);
        return name != null && !name.isEmpty() ? name : "arg" + index;
    }

    private @Nullable A annotation(M method, String name) {
        for (A annotation : backend.annotations(method)) {
            if (backend.annotationName(annotation).equals(name)) {
                return annotation;
            }
        }
        return null;
    }

    private boolean hasParameterAnnotation(M method, int index, String name) {
        for (A annotation : backend.parameterAnnotations(method, index)) {
            if (backend.annotationName(annotation).equals(name)) {
                return true;
            }
        }
        return false;
    }

    private Contribution contribution(C owner, M method) {
        if (dialects.isEmpty()) {
            return Contribution.EMPTY;
        }
        Contribution read = contributions.get(method);
        if (read == null) {
            read = readContribution(owner, method);
            contributions.put(method, read);
        }
        return read;
    }

    private Contribution readContribution(C owner, M method) {
        List<Contribution.StepDeclaration> steps = new ArrayList<>();
        List<Contribution.HookDeclaration> hooks = new ArrayList<>();
        List<Contribution.ConverterDeclaration> converters = new ArrayList<>();
        for (GlueDialect dialect : dialects) {
            Contribution part = dialect.read(context(dialect), owner, method);
            steps.addAll(part.steps());
            hooks.addAll(part.hooks());
            converters.addAll(part.converters());
        }
        return steps.isEmpty() && hooks.isEmpty() && converters.isEmpty()
                ? Contribution.EMPTY : new Contribution(steps, hooks, converters);
    }

    private boolean isTransposed(M method, int parameter) {
        for (GlueDialect dialect : dialects) {
            if (dialect.isTransposed(context(dialect), method, parameter)) {
                return true;
            }
        }
        return false;
    }

    private @Nullable TypeAdapter dataTableAdapter(JvmType type) {
        for (GlueDialect dialect : dialects) {
            TypeAdapter adapter = dialect.dataTableAdapter(type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    private @Nullable TypeAdapter docStringAdapter(JvmType type) {
        for (GlueDialect dialect : dialects) {
            TypeAdapter adapter = dialect.docStringAdapter(type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    private DialectContext<C, M, A> context(GlueDialect dialect) {
        return Objects.requireNonNull(dialectContexts.get(dialect));
    }

    private DialectContext<C, M, A> context(@Nullable CodeCatalog catalog) {
        return new DialectContext<>() {
            @Override
            public GlueBackend<C, M, A> backend() {
                return backend;
            }

            @Override
            public void report(C owner, @Nullable M method, String code, String message,
                               Map<String, String> arguments, Map<String, List<String>> lists) {
                if (catalog == null || catalog.code(code).isEmpty()) {
                    throw new IllegalArgumentException("a glue dialect reported " + code + ", none of its codes");
                }
                problems.add(new GlueProblem<>(JvmProblem.GLUE_SOURCE_ERROR, catalog.owner() + "/" + code, owner,
                        method, message, arguments, lists));
            }
        };
    }

    private void report(JvmProblem problem, @Nullable C owner, @Nullable M method, String message) {
        report(problem, owner, method, message, Map.of());
    }

    /** Reports a problem with the arguments {@link JvmProblems#catalog()} declares for its code. */
    private void report(JvmProblem problem, @Nullable C owner, @Nullable M method, String message,
                        Map<String, String> arguments) {
        if (quiet > 0) {
            return;
        }
        problems.add(new GlueProblem<>(problem, problem.code(), owner, method, message, arguments, Map.of()));
    }

    private static boolean unresolved(Map<String, Object> values) {
        for (Object value : values.values()) {
            if (containsUnresolved(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsUnresolved(@Nullable Object value) {
        if (value instanceof Unresolved) {
            return true;
        }
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (containsUnresolved(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> strings(@Nullable Object value) {
        List<String> strings = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    strings.add(text);
                }
            }
        } else if (value instanceof String text) {
            strings.add(text);
        }
        return strings;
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

    private static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
