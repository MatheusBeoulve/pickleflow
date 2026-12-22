package io.pickleflow.processor;

import io.pickleflow.gherkin.jvm.ElementTagTypes;
import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.processor.api.GlueSource;
import io.pickleflow.runtime.binding.JvmProblem;
import io.pickleflow.interchange.catalog.CodeCatalog;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.Comparator;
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
 * Reads the glue a compilation sees: that of its sources, and that of the classes earlier compilations listed in
 * their {@link Index indexes}, as their {@code @Glue} visibility lets it.
 *
 * <ul>
 *     <li>step definitions: methods annotated with {@code @Step}, {@code @Given}, {@code @When}, {@code @Then}, or
 *     another annotation composing {@code @Step} (whose {@code @AliasFor} attributes override the {@code @Step}
 *     attributes they name when given another value than their default);</li>
 *     <li>the converters their arguments go through: {@code @ParameterType}, {@code @DataTableType},
 *     {@code @DocStringType} and {@code @DefaultConverter} methods;</li>
 *     <li>{@code @Around} methods, composed as steps are, and {@code @Observer} methods;</li>
 *     <li>the {@code @Where} and {@code @Meta} annotations narrowing steps and arounds;</li>
 *     <li>{@code @Meta} annotation types, with the policy their {@code @PolicyBy} names.</li>
 * </ul>
 *
 * <p>Glue that cannot be called is reported on its method.</p>
 */
final class GlueReader {

    static final String STEP = "io.pickleflow.glue.annotation.api.Step";
    static final String AROUND = "io.pickleflow.glue.annotation.api.Around";
    static final String WHERE = "io.pickleflow.glue.annotation.api.Where";
    static final String EXECUTION = "io.pickleflow.platform.api.Execution";
    static final String MIDDLEWARE = "io.pickleflow.platform.api.Middleware";
    static final String CONFIGURER = "io.pickleflow.platform.api.Configurer";
    static final String POLICY_BY = "io.pickleflow.processor.api.PolicyBy";
    static final String CONFIGURED_BY = "io.pickleflow.processor.api.ConfiguredBy";
    static final String GLUE = "io.pickleflow.glue.annotation.api.Glue";
    static final String OBSERVER = "io.pickleflow.glue.annotation.api.Observer";
    static final String EVENT = "io.pickleflow.platform.api.Event";
    static final String PARAMETER_TYPE = "io.pickleflow.glue.annotation.api.ParameterType";
    static final String DATA_TABLE_TYPE = "io.pickleflow.glue.annotation.api.DataTableType";
    static final String DOC_STRING_TYPE = "io.pickleflow.glue.annotation.api.DocStringType";
    static final String DEFAULT_CONVERTER = "io.pickleflow.glue.annotation.api.DefaultConverter";
    static final String TRANSPOSE = "io.pickleflow.glue.annotation.api.Transpose";
    static final String ALIAS_FOR = "io.pickleflow.annotation.api.AliasFor";
    static final String DATA_TABLE = "io.pickleflow.gherkin.model.DataTable";
    static final String DOC_STRING = "io.pickleflow.gherkin.model.DocString";

    /** What a converter method converts. */
    enum ConverterKind { PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT }

    /**
     * A converter method.
     *
     * @param owner          its glue class
     * @param method         the method
     * @param kind           what it converts
     * @param bridgeMethod   the name of the bridge method calling it
     * @param type           the type it converts into: what it returns
     * @param contentTypes   for a {@code @DocStringType}, the DocString content types it converts, lower case; empty
     *                       for those written without one
     * @param reach          the features and glue it applies to
     * @param parameterType  for a {@code @ParameterType}, its schema; {@code null} otherwise
     * @param dataTableInput for a {@code @DataTableType}, how the method receives the table
     * @param defaultAdapter for a {@code @DefaultConverter}, an optional adapter around the method; {@code null}
     *                       otherwise
     * @param defaultKind    which conversions a default converter applies to
     */
    record Converter(TypeElement owner, ExecutableElement method, ConverterKind kind, String bridgeMethod,
                     TypeMirror type, List<String> contentTypes, Reach reach,
                     @Nullable ParameterTypeSchema parameterType, GlueSource.DataTableInput dataTableInput,
                     GlueSource.@Nullable TypeAdapter defaultAdapter, GlueSource.DefaultKind defaultKind) {

        boolean isStatic() {
            return method.getModifiers().contains(Modifier.STATIC);
        }

        /** Whether this {@code @DocStringType} converts a DocString of {@code contentType}. */
        boolean converts(@Nullable String contentType) {
            String type = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
            return contentTypes.isEmpty() ? type.isEmpty() : contentTypes.contains(type);
        }
    }

    /** How a captured value becomes a step method's argument. */
    sealed interface Conversion {
        /** The value as it is. */
        record Raw() implements Conversion {}

        /** A built-in parameter type's value, parsed: {@code call} applied to it, such as {@code Integer.parseInt}. */
        record Parsed(String call) implements Conversion {}

        /** Through a {@code @ParameterType} method. */
        record Converted(Converter converter) implements Conversion {}

        /** Through the {@code @DefaultConverter}, into the type of the step method's parameter {@code parameter}. */
        record Defaulted(Converter converter, int parameter) implements Conversion {}
    }

    /** What the step method takes after its captures. */
    enum Block { NONE, DATA_TABLE, DOC_STRING, ANY }

    /**
     * The visible default converters, by the conversions they serve. A role-specific converter takes precedence over
     * an {@link GlueSource.DefaultKind#ANY} one for that role.
     *
     * @param any        PickleFlow's generic {@code @DefaultConverter}, or {@code null}
     * @param parameter  the default for step captures only, or {@code null}
     * @param tableEntry the default for DataTable entries, or {@code null}
     * @param tableCell  the default for DataTable cells, or {@code null}
     */
    record Defaults(@Nullable Converter any, @Nullable Converter parameter,
                    @Nullable Converter tableEntry, @Nullable Converter tableCell) {

        /** No default converters. */
        static final Defaults NONE = new Defaults(null, null, null, null);

        /** @return the converter used for step captures */
        @Nullable Converter forCapture() {
            return parameter != null ? parameter : any;
        }

        /** @return the converter used for a DataTable block */
        @Nullable Converter forTable() {
            if (tableEntry != null) {
                return tableEntry;
            }
            return any != null ? any : tableCell;
        }

        /** @return the converter used for a DocString block */
        @Nullable Converter forDocString() {
            return any;
        }
    }

    /**
     * How a table becomes the trailing argument: transposed first when it says so, then through {@code converter}, else
     * through {@code defaultConverter}, else through {@code adapter}, else as it is.
     */
    record TableConversion(boolean transpose, @Nullable Converter converter, @Nullable Converter defaultConverter,
                           GlueSource.@Nullable TypeAdapter adapter) {}

    /**
     * How a DocString becomes the trailing argument: as it is (or through {@code adapter}), or its body through the
     * first of {@code converters} converting its content type, else through {@code defaultConverter}, the DocString
     * itself given to it.
     */
    record DocConversion(boolean asIs, List<Converter> converters, @Nullable Converter defaultConverter,
                         GlueSource.@Nullable TypeAdapter adapter) {

        /** Whether a DocString of {@code contentType} can become the argument. */
        boolean converts(@Nullable String contentType) {
            return asIs || adapter != null || defaultConverter != null
                    || converters.stream().anyMatch(converter -> converter.converts(contentType));
        }
    }

    /**
     * A step definition: one binding of a glue method, as the vocabulary and the generated code see it.
     *
     * @param owner        the glue class
     * @param method       the step method
     * @param stepType     the step definition, its id unique in the compilation
     * @param conversions  how each capture becomes its argument, in order
     * @param block        what the method takes after its captures
     * @param table        how a table becomes that argument, when it takes one
     * @param docString    how a DocString becomes that argument, when it takes one
     * @param bridgeMethod the name of the bridge method calling it
     * @param filter       the scenarios it binds in, from {@code @Where} and {@code @Meta} tag annotations on it, its
     *                     classes and its package
     * @param reach        the features it applies to
     */
    record GlueStep(TypeElement owner, ExecutableElement method, StepType stepType, List<Conversion> conversions,
                    Block block, @Nullable TableConversion table, @Nullable DocConversion docString,
                    String bridgeMethod, GlueFilter filter, Reach reach) {

        boolean isStatic() {
            return method.getModifiers().contains(Modifier.STATIC);
        }

        /** The converters it may call. */
        List<Converter> converters() {
            Set<Converter> converters = new LinkedHashSet<>();
            for (Conversion conversion : conversions) {
                if (conversion instanceof Conversion.Converted converted) {
                    converters.add(converted.converter());
                } else if (conversion instanceof Conversion.Defaulted defaulted) {
                    converters.add(defaulted.converter());
                }
            }
            if (table != null) {
                addIfPresent(converters, table.converter());
                addIfPresent(converters, table.defaultConverter());
            }
            if (docString != null) {
                converters.addAll(docString.converters());
                addIfPresent(converters, docString.defaultConverter());
            }
            return List.copyOf(converters);
        }

        /** Whether it needs its method's generic parameter types, for the default converter. */
        boolean needsParameterTypes() {
            return conversions.stream().anyMatch(Conversion.Defaulted.class::isInstance)
                    || (table != null && table.converter() == null && table.defaultConverter() != null)
                    || (docString != null && docString.defaultConverter() != null);
        }

        private static void addIfPresent(Set<Converter> converters, @Nullable Converter converter) {
            if (converter != null) {
                converters.add(converter);
            }
        }
    }

    /**
     * Which features a glue class applies to, as its {@code @Glue} says. Glue of another project that is not
     * {@code LIBRARY} glue is not read at all, so what is read applies to every feature of the compilation, but
     * {@code PACKAGE} glue, to the features of its package.
     *
     * @param visibility  {@code PACKAGE}, {@code PROJECT} or {@code LIBRARY}
     * @param packageName the glue class's package
     */
    record Reach(String visibility, String packageName) {

        /**
         * @param featurePackage the package of a feature file's specification
         * @return whether the glue applies to that feature
         */
        boolean reaches(String featurePackage) {
            return !visibility.equals("PACKAGE") || packageName.equals(featurePackage);
        }

        /**
         * @param other another glue reach
         * @return whether two declarations with these reaches can share any target feature
         */
        boolean overlaps(Reach other) {
            return !visibility.equals("PACKAGE") || !other.visibility.equals("PACKAGE")
                    || packageName.equals(other.packageName);
        }

        /**
         * @param target the reach of a step using this converter
         * @return whether a step of {@code target} may bind to this converter without leaking outside this reach
         */
        boolean covers(Reach target) {
            return !visibility.equals("PACKAGE")
                    || (target.visibility.equals("PACKAGE") && packageName.equals(target.packageName));
        }
    }

    /**
     * A method observing the run's events of a type.
     *
     * @param owner        its glue class
     * @param method       the method, taking the event
     * @param event        the type of the events it observes, erased: {@code Event}, a type of event, or
     *                     {@code Object}
     * @param order        lower observes first
     * @param bridgeMethod the name of the bridge method calling it
     * @param reach        the features it applies to
     */
    record GlueObserver(TypeElement owner, ExecutableElement method, TypeMirror event, int order, String bridgeMethod,
                        Reach reach) {

        boolean isStatic() {
            return method.getModifiers().contains(Modifier.STATIC);
        }
    }

    /**
     * A method wrapping or observing a scope's lifetimes.
     *
     * @param owner        its glue class
     * @param method       the method
     * @param scope        the scope whose lifetimes it wraps
     * @param order        lower wraps outermost
     * @param bridgeMethod the name of the bridge method calling it
     * @param filter       the nodes it wraps, as for {@link GlueStep#filter()}
     * @param reach        the features it applies to
     * @param phase        whether it runs around, before, or after {@code Execution.proceed()}
     * @param parameter    the parameter passed to the method
     */
    record GlueAround(TypeElement owner, ExecutableElement method, String scope, int order, String bridgeMethod,
                      GlueFilter filter, Reach reach, GlueSource.HookPhase phase,
                      GlueSource.HookParameter parameter) {

        /** What reports call the around: its glue class and method, such as {@code ShopHooks.openBrowser}. */
        String displayName() {
            return owner.getSimpleName() + "." + method.getSimpleName();
        }

        boolean isStatic() {
            return method.getModifiers().contains(Modifier.STATIC);
        }
    }

    /**
     * A {@code @Meta} annotation type of the compilation's sources.
     *
     * @param type    its tag type
     * @param element the annotation type
     * @param policy  the policy its {@code @PolicyBy} gives the scenarios carrying it, if any
     */
    record TagDeclaration(TagType type, TypeElement element, @Nullable Policy policy,
                          List<Configurer> configurers) {}

    /**
     * A tag's policy.
     *
     * @param middleware the {@code Middleware} class, constructed with the tag
     * @param order      lower wraps outermost
     * @param filter     the nodes the policy applies to
     */
    record Policy(TypeElement middleware, int order, GlueFilter filter) {}

    /**
     * A configurer bound to a tag.
     *
     * @param implementation the {@link io.pickleflow.platform.api.Configurer} class
     * @param order          lower runs first
     * @param filter         the nodes the configurer applies to
     * @param takesTag       whether its constructor takes the tag annotation (otherwise a no-argument constructor)
     */
    record Configurer(TypeElement implementation, int order, GlueFilter filter, boolean takesTag) {}

    /**
     * A configurer bound by a query rather than a tag.
     *
     * @param holder     the class carrying the {@code @ConfiguredBy}, on itself or on one of its methods
     * @param configurer the binding
     */
    record QueryConfigurer(TypeElement holder, Configurer configurer) {}

    /**
     * The glue of a compilation.
     *
     * @param steps      the step definitions, ordered by their glue class's name, then as declared
     * @param converters the converters, in the same order
     * @param arounds    the around methods, ordered by their glue class's name, then as declared
     * @param observers  the observer methods, ordered as the arounds
     * @param tags       the {@code @Meta} annotation types, ordered by name
     * @param localGlue  the glue classes of this compilation's sources, which get bridges and an index entry
     * @param localTags  the {@code @Meta} annotation types of this compilation's sources, for the index
     * @param configurers the configurers bound by a query, ordered as the arounds
     * @param localConfigured the classes of this compilation's sources holding a query-bound configurer that are not
     *                   glue classes, for the index
     */
    record Glue(List<GlueStep> steps, List<Converter> converters, List<GlueAround> arounds,
                List<GlueObserver> observers, List<TagDeclaration> tags, List<TypeElement> localGlue,
                List<TypeElement> localTags, List<Configurer> configurers, List<TypeElement> localConfigured) {

        /** The parameter types reaching {@code featurePackage}: the built-in ones, replaced by declared ones. */
        List<ParameterTypeSchema> parameterTypes(String featurePackage) {
            Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
            for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
                parameterTypes.put(builtIn.placeholder(), builtIn);
            }
            for (Converter converter : converters) {
                if (converter.kind() == ConverterKind.PARAMETER_TYPE && converter.parameterType() != null
                        && converter.reach().reaches(featurePackage)) {
                    parameterTypes.put(converter.parameterType().placeholder(), converter.parameterType());
                }
            }
            return List.copyOf(parameterTypes.values());
        }

        /** The DocString content types converted by {@code @DocStringType}s reaching {@code featurePackage}. */
        List<String> docStringTypes(String featurePackage) {
            Set<String> docStringTypes = new LinkedHashSet<>();
            for (Converter converter : converters) {
                if (converter.kind() == ConverterKind.DOC_STRING_TYPE && converter.reach().reaches(featurePackage)) {
                    docStringTypes.addAll(converter.contentTypes());
                }
            }
            return List.copyOf(docStringTypes);
        }
    }

    /** The scopes the generated nodes open, which arounds may wrap. */
    static final String RUN = "run";
    static final Set<String> SCOPES = Set.of(RUN, "feature", "rule", "scenario");

    private final Elements elements;
    private final Types types;
    private final ProblemReport problems;
    private final List<GlueSource> glueSources;
    /** The context each glue source is given, reporting under its own codes. */
    private final IdentityHashMap<GlueSource, GlueSource.Context> sourceContexts = new IdentityHashMap<>();
    private final ElementTagTypes tagTypes;
    private final ElementAnnotations annotations;
    private final GlueFilterReader filters;
    private final ConverterResolver converters;
    private final Map<TypeElement, @Nullable TagType> tagTypesByElement = new HashMap<>();
    private final Map<ExecutableElement, Integer> bindings = new HashMap<>();
    private final Map<ExecutableElement, GlueSource.Contribution> contributions = new HashMap<>();
    private final Map<TypeElement, String> projects = new HashMap<>();
    private String thisProject = "";
    /** The methods already read as glue of a kind: converters, then steps, then arounds, then observers. */
    private final Set<ExecutableElement> claimed = new HashSet<>();
    private boolean failed;

    GlueReader(Elements elements, Types types, ProblemReport problems, List<GlueSource> glueSources) {
        this.elements = elements;
        this.types = types;
        this.problems = problems;
        this.glueSources = List.copyOf(glueSources);
        for (GlueSource source : this.glueSources) {
            CodeCatalog catalog = source.problemCodes();
            if (catalog != null) {
                problems.register(catalog);
            }
            sourceContexts.put(source, context(catalog));
        }
        this.tagTypes = new ElementTagTypes(elements);
        this.annotations = new ElementAnnotations(elements, types);
        this.filters = new GlueFilterReader(elements, annotations, this::tagType, this::report);
        this.converters = new ConverterResolver(types, annotations, this::report, this::context, this.glueSources);
    }

    /**
     * @return whether glue had an error, reported on its method
     */
    boolean failed() {
        return failed;
    }

    /**
     * @param round    the round whose sources are read
     * @param external the glue classes and {@code @Meta} annotation types earlier compilations listed in their
     *                 indexes, each with the project it was compiled in
     * @param project  the project being compiled, which sees the glue of its earlier compilations
     * @return the glue of the sources and of those classes this project sees
     */
    Glue read(RoundEnvironment round, Map<TypeElement, String> external, String project) {
        this.thisProject = project;
        List<TypeElement> sourceTypes = new ArrayList<>();
        for (Element root : round.getRootElements()) {
            collectTypes(root, sourceTypes);
        }
        for (TypeElement type : sourceTypes) {
            validateWhereAliases(type);
        }
        Set<TypeElement> all = new LinkedHashSet<>(sourceTypes);
        for (TypeElement type : external.keySet()) {
            if (!all.contains(type)) {
                all.add(type);
                projects.put(type, external.get(type));
            }
        }
        List<TypeElement> glueTypes = new ArrayList<>(all);
        glueTypes.sort(Comparator.comparing(type -> type.getQualifiedName().toString()));

        List<TagDeclaration> tags = readTags(glueTypes);
        List<Converter> readConverters = readConverters(glueTypes);
        List<GlueStep> steps = readSteps(glueTypes, readConverters);
        List<GlueAround> arounds = readArounds(glueTypes);
        List<GlueObserver> observers = readObservers(glueTypes);
        List<QueryConfigurer> queryConfigurers = readConfigured(glueTypes);

        Set<TypeElement> localGlue = new LinkedHashSet<>();
        steps.forEach(step -> localGlue.add(step.owner()));
        readConverters.forEach(converter -> localGlue.add(converter.owner()));
        arounds.forEach(around -> localGlue.add(around.owner()));
        observers.forEach(observer -> localGlue.add(observer.owner()));
        localGlue.removeIf(projects::containsKey);
        List<TypeElement> localTags = tags.stream()
                .map(TagDeclaration::element)
                .filter(element -> !projects.containsKey(element))
                .toList();
        // a class holding only a query-bound configurer is listed apart, so that later compilations read it too
        List<TypeElement> localConfigured = queryConfigurers.stream()
                .map(QueryConfigurer::holder)
                .filter(holder -> !projects.containsKey(holder) && !localGlue.contains(holder))
                .distinct()
                .toList();
        return new Glue(List.copyOf(steps), List.copyOf(readConverters), List.copyOf(arounds), List.copyOf(observers),
                List.copyOf(tags), List.copyOf(localGlue), localTags,
                queryConfigurers.stream().map(QueryConfigurer::configurer).toList(), localConfigured);
    }

    /** A composed {@code @Where} annotation's override attribute must be optional. */
    private void validateWhereAliases(TypeElement type) {
        if (!metaAnnotatedWithWhere(type, new HashSet<>())) {
            return;
        }
        for (AnnotationModel.Member member : annotations.attributes(type)) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
            if (alias == null || !WHERE.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if (!"value".equals(target) || member.hasDefault()) {
                continue;
            }
            Element at = type;
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                if (method.getSimpleName().contentEquals(member.name())) {
                    at = method;
                    break;
                }
            }
            report(JvmProblem.WHERE_MEMBER_DEFAULT_MISSING, at, "@" + type.getSimpleName() + "." + member.name()
                    + "() overrides @Where.value() and must declare a default");
        }
    }

    private boolean metaAnnotatedWithWhere(TypeElement type, Set<String> seen) {
        if (!seen.add(type.getQualifiedName().toString())) {
            return false;
        }
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            String name = annotations.annotationName(annotation);
            if (WHERE.equals(name)) {
                return true;
            }
            if (name.startsWith("java.lang.annotation.")) {
                continue;
            }
            TypeElement annotationType = annotations.annotationType(annotation);
            if (annotationType != null && metaAnnotatedWithWhere(annotationType, seen)) {
                return true;
            }
        }
        return false;
    }

    private List<TagDeclaration> readTags(List<TypeElement> glueTypes) {
        List<TagDeclaration> tags = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            TagType tagType = tagType(type);
            if (tagType != null) {
                AnnotationMirror policyBy = annotations.annotation(type, POLICY_BY);
                List<AnnotationMirror> configuredBy = configuredByAnnotations(type);
                GlueFilterReader.Filter filter = policyBy != null || !configuredBy.isEmpty()
                        ? filters.tagFilter(type) : null;
                boolean filterRead = filter == null || !filter.failed();
                GlueFilter tagFilter = filter != null ? filter.data() : GlueFilter.NONE;
                Policy policy = policyBy != null && filterRead ? policy(type, policyBy, tagFilter) : null;
                List<Configurer> configurers = filterRead
                        ? configurers(type, type, configuredBy, tagFilter) : List.of();
                if ((policyBy == null || policy != null)
                        && (configuredBy.isEmpty() || !configurers.isEmpty())) {
                    tags.add(new TagDeclaration(tagType, type, policy, configurers));
                }
            }
        }
        return tags;
    }

    private List<QueryConfigurer> readConfigured(List<TypeElement> glueTypes) {
        List<QueryConfigurer> configured = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (type.getKind() == ElementKind.ANNOTATION_TYPE) {
                // a tag binds its configurers where it is written; any other annotation where it is used
                continue;
            }
            addConfigured(type, type, configured);
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                addConfigured(type, method, configured);
            }
        }
        return configured;
    }

    private void addConfigured(TypeElement owner, Element where, List<QueryConfigurer> configured) {
        List<AnnotationMirror> bindings = configuredByAnnotations(where);
        if (bindings.isEmpty()) {
            return;
        }
        GlueFilterReader.Filter filter = filters.filter(owner, where instanceof ExecutableElement method
                ? method : null);
        if (filter.failed()) {
            return;
        }
        for (Configurer configurer : configurers(where, null, bindings, filter.data())) {
            configured.add(new QueryConfigurer(owner, configurer));
        }
    }

    /**
     * The {@code @ConfiguredBy} bindings on {@code element}, written directly or through an annotation carrying them,
     * as a composed {@code @Where} is. A tag annotation is not followed: its configurers bind to the nodes it is
     * written on, not to the glue it annotates.
     */
    private List<AnnotationMirror> configuredByAnnotations(Element element) {
        List<AnnotationMirror> configured = new ArrayList<>();
        collectConfiguredBy(element, configured, new HashSet<>());
        return configured;
    }

    private void collectConfiguredBy(Element element, List<AnnotationMirror> configured, Set<String> seen) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            String name = annotations.annotationName(annotation);
            if (name.equals(CONFIGURED_BY)) {
                configured.add(annotation);
            } else if (name.equals(CONFIGURED_BY + ".List") || name.equals(CONFIGURED_BY + "$List")) {
                configured.addAll(annotations.repeatedAnnotations(annotation));
            } else if (!name.startsWith("java.lang.annotation.") && seen.add(name)) {
                TypeElement composed = annotations.annotationType(annotation);
                if (composed != null && tagType(composed) == null) {
                    collectConfiguredBy(composed, configured, seen);
                }
            }
        }
    }

    /** Whether {@code type} is a concrete class that code anywhere can name: public all the way out, nested static. */
    private static boolean instantiableFromAnywhere(TypeElement type) {
        boolean reachable = type.getKind() == ElementKind.CLASS && !type.getModifiers().contains(Modifier.ABSTRACT);
        for (Element enclosing = type; enclosing instanceof TypeElement nested;
             enclosing = enclosing.getEnclosingElement()) {
            reachable &= nested.getModifiers().contains(Modifier.PUBLIC)
                    && (nested.getNestingKind() == NestingKind.TOP_LEVEL
                    || nested.getModifiers().contains(Modifier.STATIC));
        }
        return reachable;
    }

    /**
     * The configurers named by {@code annotations} on {@code tag}: public, concrete {@code Configurer} classes with a
     * public constructor taking the tag, or a public no-argument constructor.
     */
    private List<Configurer> configurers(Element where, @Nullable TypeElement tag, List<AnnotationMirror> bindings,
                                         GlueFilter filter) {
        List<Configurer> configurers = new ArrayList<>();
        TypeElement configurerType = elements.getTypeElement(CONFIGURER);
        for (AnnotationMirror annotation : bindings) {
            Map<String, Object> values = annotations.values(annotation);
            if (!(values.get("value") instanceof DeclaredType declared)
                    || !(declared.asElement() instanceof TypeElement implementation)) {
                report(JvmProblem.CONFIGURED_BY_CLASS_MISSING, where, "@ConfiguredBy names no class");
                continue;
            }
            boolean reachable = instantiableFromAnywhere(implementation);
            boolean isConfigurer = configurerType != null
                    && types.isAssignable(types.erasure(implementation.asType()),
                    types.erasure(configurerType.asType()));
            boolean takesTag = false;
            boolean noArguments = false;
            for (ExecutableElement constructor : ElementFilter.constructorsIn(implementation.getEnclosedElements())) {
                if (!constructor.getModifiers().contains(Modifier.PUBLIC)) {
                    continue;
                }
                if (tag != null && constructor.getParameters().size() == 1
                        && types.isSameType(constructor.getParameters().get(0).asType(), tag.asType())) {
                    takesTag = true;
                } else if (constructor.getParameters().isEmpty()) {
                    noArguments = true;
                }
            }
            boolean constructible = tag != null ? takesTag || noArguments : noArguments;
            if (!isConfigurer || !reachable || !constructible) {
                String expected = tag != null
                        ? " with a public constructor taking a @" + tag.getSimpleName()
                                + " or a public no-argument constructor"
                        : " with a public no-argument constructor";
                report(JvmProblem.CONFIGURED_BY_CLASS_INVALID, where,
                        "@ConfiguredBy(" + implementation.getSimpleName() + ".class) needs a public, "
                        + "concrete Configurer class" + expected);
                continue;
            }
            int order = values.get("order") instanceof Integer value ? value : 0;
            configurers.add(new Configurer(implementation, order, filter, tag != null && takesTag));
        }
        return configurers;
    }

    private List<Converter> readConverters(List<TypeElement> glueTypes) {
        List<Converter> read = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                Converter converter = converters.readConverter(type, method, read, () -> bridgeName(type, method));
                List<GlueSource.ConverterDeclaration> contributed = contribution(type, method).converters();
                if (converter != null) {
                    if (!contributed.isEmpty()) {
                        report(JvmProblem.CONVERTER_ROLES, method,
                                "a method converts one way: it cannot declare multiple converter annotations");
                        continue;
                    }
                    read.add(converter);
                    claimed.add(method);
                } else if (!contributed.isEmpty()) {
                    if (contributed.size() > 1 && !distinctDefaultKinds(contributed)) {
                        report(JvmProblem.CONVERTER_ROLES, method,
                                "a method converts one way: it cannot declare multiple converter annotations");
                        continue;
                    }
                    boolean readAny = false;
                    for (GlueSource.ConverterDeclaration declaration : contributed) {
                        Converter fromSource = converters.readContributedConverter(type, method, declaration, read,
                                () -> bridgeName(type, method));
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

    private static boolean distinctDefaultKinds(List<GlueSource.ConverterDeclaration> declarations) {
        Set<GlueSource.DefaultKind> kinds = new HashSet<>();
        for (GlueSource.ConverterDeclaration declaration : declarations) {
            if (!(declaration instanceof GlueSource.ConverterDeclaration.DefaultConverter defaultConverter)
                    || !kinds.add(defaultConverter.kind())) {
                return false;
            }
        }
        return true;
    }

    private List<GlueStep> readSteps(List<TypeElement> glueTypes, List<Converter> readConverters) {
        List<GlueStep> steps = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    ComposedAnnotations.collectBindings(annotations, annotation, STEP, collected);
                }
                List<GlueSource.StepDeclaration> contributed = contribution(type, method).steps();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !ElementAnnotations.callable(type, method, "step", this::report)
                        || !onlyOneKind(method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    GlueStep step = step(type, method, binding, readConverters);
                    if (step != null) {
                        steps.add(step);
                    }
                }
                for (GlueSource.StepDeclaration declaration : contributed) {
                    GlueStep step = step(type, method, declaration.kind(), declaration.pattern(),
                            declaration.patternKind(), declaration.description(), declaration.deprecatedReason(),
                            readConverters);
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }
        }
        return steps;
    }

    private List<GlueAround> readArounds(List<TypeElement> glueTypes) {
        List<GlueAround> arounds = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    ComposedAnnotations.collectBindings(annotations, annotation, AROUND, collected);
                }
                List<GlueSource.HookDeclaration> contributed = contribution(type, method).hooks();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !ElementAnnotations.callable(type, method, "around", this::report)
                        || !onlyOneKind(method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : collected) {
                    GlueAround around = around(type, method, binding);
                    if (around != null) {
                        arounds.add(around);
                    }
                }
                for (GlueSource.HookDeclaration declaration : contributed) {
                    GlueAround around = hook(type, method, declaration);
                    if (around != null) {
                        arounds.add(around);
                    }
                }
            }
        }
        return arounds;
    }

    private List<GlueObserver> readObservers(List<TypeElement> glueTypes) {
        List<GlueObserver> observers = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                AnnotationMirror observer = annotations.annotation(method, OBSERVER);
                if (observer == null || !ElementAnnotations.callable(type, method, "observer", this::report)
                        || !onlyOneKind(method)) {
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

    /**
     * @param type an annotation type or enclosing type
     * @return whether it, or a type nested in it, is a {@code @Meta} tag annotation type
     */
    boolean declaresTag(TypeElement type) {
        List<TypeElement> candidates = new ArrayList<>();
        collectTypes(type, candidates);
        for (TypeElement candidate : candidates) {
            if (candidate.getKind() == ElementKind.ANNOTATION_TYPE && tagType(candidate) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param type a class
     * @return whether it, or a class nested in it, declares glue: a step, around, observer or converter method
     */
    boolean declaresGlue(TypeElement type) {
        List<TypeElement> candidates = new ArrayList<>();
        collectTypes(type, candidates);
        for (TypeElement candidate : candidates) {
            for (ExecutableElement method : ElementFilter.methodsIn(candidate.getEnclosedElements())) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    ComposedAnnotations.collectBindings(annotations, annotation, STEP, collected);
                    ComposedAnnotations.collectBindings(annotations, annotation, AROUND, collected);
                }
                if (!collected.isEmpty() || annotations.annotation(method, OBSERVER) != null
                        || annotations.annotation(method, PARAMETER_TYPE) != null
                        || annotations.annotation(method, DATA_TABLE_TYPE) != null
                        || annotations.annotation(method, DOC_STRING_TYPE) != null
                        || annotations.annotation(method, DEFAULT_CONVERTER) != null
                        || declaresContributedGlue(method)) {
                    return true;
                }
            }
        }
        return false;
    }

    private @Nullable GlueObserver observer(TypeElement owner, ExecutableElement method, AnnotationMirror observer) {
        List<? extends VariableElement> parameters = method.getParameters();
        TypeElement eventType = elements.getTypeElement(EVENT);
        if (eventType == null) {
            report(JvmProblem.OBSERVER_EVENT_UNAVAILABLE, method, "an observer needs " + EVENT + " on the class path");
            return null;
        }
        TypeMirror event = eventType.asType();
        TypeMirror parameter = parameters.size() == 1 ? types.erasure(parameters.get(0).asType()) : null;
        if (parameter == null || parameter.getKind() != TypeKind.DECLARED
                || !(types.isAssignable(parameter, event) || types.isAssignable(event, parameter))) {
            report(JvmProblem.OBSERVER_PARAMETER_INVALID, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        if (filters.hasWhere(method)) {
            report(JvmProblem.FILTER_NOT_APPLICABLE, method, "an observer sees the whole run: @Where does not apply to it");
            return null;
        }
        int order = annotations.values(observer).get("order") instanceof Integer number ? number : 0;
        return new GlueObserver(owner, method, parameter, order, bridgeName(owner, method), annotations.reach(owner));
    }

    private @Nullable GlueAround around(TypeElement owner, ExecutableElement method, Map<String, Object> binding) {
        String scope = binding.get("scope") instanceof String text ? text.strip() : "";
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule and scenario");
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), EXECUTION)) {
            report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "an around method takes the wrapped run, an " + EXECUTION);
            return null;
        }
        int order = binding.get("order") instanceof Integer number ? number : 0;
        return buildHook(owner, method, scope, GlueSource.HookPhase.AROUND, order, "",
                new GlueSource.HookParameter.ExecutionParameter());
    }

    private @Nullable GlueAround hook(TypeElement owner,
                                      ExecutableElement method,
                                      GlueSource.HookDeclaration declaration) {
        String scope = declaration.scope().strip();
        if (!SCOPES.contains(scope)) {
            report(JvmProblem.HOOK_SCOPE_UNKNOWN, method,
                    "no node opens the scope '" + scope + "'; the scopes are run, feature, rule and scenario");
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        switch (declaration.parameter()) {
            case GlueSource.HookParameter.None ignored -> {
                if (declaration.phase() == GlueSource.HookPhase.AROUND) {
                    report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "an around method takes the wrapped run, an " + EXECUTION);
                    return null;
                }
                if (!parameters.isEmpty()) {
                    report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "a parameterless hook method takes no parameters");
                    return null;
                }
            }
            case GlueSource.HookParameter.ExecutionParameter ignored -> {
                if (parameters.size() != 1 || !ElementAnnotations.isType(parameters.get(0).asType(), EXECUTION)) {
                    report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "an around method takes the wrapped run, an " + EXECUTION);
                    return null;
                }
            }
            case GlueSource.HookParameter.Adapted ignored -> {
                if (declaration.phase() == GlueSource.HookPhase.AROUND) {
                    report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "an around method takes the wrapped run, an " + EXECUTION);
                    return null;
                }
                if (parameters.size() != 1) {
                    report(JvmProblem.HOOK_PARAMETERS_INVALID, method, "an adapted hook method takes a single parameter");
                    return null;
                }
            }
        }
        return buildHook(owner, method, scope, declaration.phase(), declaration.order(), declaration.tagExpression(),
                declaration.parameter());
    }

    private @Nullable GlueAround buildHook(TypeElement owner,
                                           ExecutableElement method,
                                           String scope,
                                           GlueSource.HookPhase phase,
                                           int order,
                                           String tagExpression,
                                           GlueSource.HookParameter parameter) {
        if (scope.equals(RUN)) {
            // the run carries no tags: its glue class's or package's @Where is for the glue's other methods
            if (filters.hasWhere(method)) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, method, "a run around wraps the whole run: @Where does not apply to it");
                return null;
            }
            if (!tagExpression.isBlank()) {
                report(JvmProblem.FILTER_NOT_APPLICABLE, method,
                        "a run hook wraps the whole run: a tag expression does not apply to it");
                return null;
            }
            return new GlueAround(owner, method, scope, order, bridgeName(owner, method), GlueFilter.NONE,
                    annotations.reach(owner), phase, parameter);
        }
        GlueFilterReader.Filter filter = filters.filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        GlueFilter data = filter.data();
        if (!tagExpression.isBlank()) {
            try {
                Queries.parse(tagExpression);
            } catch (QuerySyntaxException e) {
                report(JvmProblem.TAG_EXPRESSION_INVALID, method,
                        "tag expression \"" + tagExpression + "\" cannot be read: " + e.getMessage());
                return null;
            }
            List<String> queries = new ArrayList<>(data.queries());
            queries.add(tagExpression);
            data = new GlueFilter(queries, data.conditions());
        }
        return new GlueAround(owner, method, scope, order, bridgeName(owner, method), data,
                annotations.reach(owner), phase, parameter);
    }

    private @Nullable GlueStep step(TypeElement owner,
                                    ExecutableElement method,
                                    Map<String, Object> binding,
                                    List<Converter> allConverters) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        StepType.Kind kind = ElementAnnotations.enumValue(StepType.Kind.class, binding.get("kind"), StepType.Kind.ANY);
        StepType.PatternKind patternKind = ElementAnnotations.enumValue(
                StepType.PatternKind.class, binding.get("patternKind"), StepType.PatternKind.EXPRESSION);
        String deprecated = binding.get("deprecated") instanceof String text ? text : "";
        String description = binding.get("description") instanceof String text ? text : "";
        return step(owner, method, kind, pattern, patternKind, description, deprecated, allConverters);
    }

    private @Nullable GlueStep step(TypeElement owner,
                                    ExecutableElement method,
                                    StepType.Kind kind,
                                    String rawPattern,
                                    StepType.PatternKind patternKind,
                                    String description,
                                    String rawDeprecated,
                                    List<Converter> allConverters) {
        Reach stepReach = annotations.reach(owner);
        List<Converter> visibleConverters = new ArrayList<>();
        Map<String, Converter> byPlaceholder = new HashMap<>();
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
            if (converter.kind() == ConverterKind.PARAMETER_TYPE && converter.parameterType() != null) {
                byPlaceholder.put(converter.parameterType().placeholder(), converter);
                visibleParameterTypes.put(converter.parameterType().placeholder(), converter.parameterType());
            } else if (converter.kind() == ConverterKind.DEFAULT) {
                switch (converter.defaultKind()) {
                    case ANY -> anyDefault = anyDefault == null ? converter : anyDefault;
                    case PARAMETER -> parameterDefault = parameterDefault == null ? converter : parameterDefault;
                    case TABLE_ENTRY -> tableEntryDefault = tableEntryDefault == null ? converter : tableEntryDefault;
                    case TABLE_CELL -> tableCellDefault = tableCellDefault == null ? converter : tableCellDefault;
                }
            }
        }
        Defaults defaults = new Defaults(anyDefault, parameterDefault, tableEntryDefault, tableCellDefault);
        List<ParameterTypeSchema> parameterTypes = List.copyOf(visibleParameterTypes.values());
        String pattern = rawPattern.strip();
        if (pattern.isEmpty()) {
            report(JvmProblem.STEP_PATTERN_MISSING, method, "a step definition needs a pattern");
            return null;
        }
        List<String> captures;
        try {
            captures = StepMatcher.captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""), parameterTypes);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_PATTERN_INVALID, method, "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage());
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != captures.size() && parameters.size() != captures.size() + 1) {
            report(JvmProblem.STEP_PARAMETER_COUNT, method,
                    "it takes " + parameters.size() + " parameters, but \"" + pattern + "\" captures "
                    + captures.size());
            return null;
        }
        List<Conversion> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(parameters.size());
        for (int i = 0; i < captures.size(); i++) {
            VariableElement parameter = parameters.get(i);
            Conversion conversion = converters.captureConversion(captures.get(i), parameter.asType(), i,
                    byPlaceholder, defaults.forCapture(), parameterTypes);
            if (conversion == null) {
                report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, method,
                        "parameter '" + parameter.getSimpleName() + "' is " + parameter.asType()
                        + ", which " + ConverterResolver.describe(captures.get(i))
                        + " cannot become without a @DefaultConverter");
                return null;
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(parameter.getSimpleName().toString(),
                    ElementAnnotations.simpleType(parameter.asType())));
        }
        Block block = Block.NONE;
        TableConversion table = null;
        DocConversion docString = null;
        if (parameters.size() == captures.size() + 1) {
            VariableElement last = parameters.get(parameters.size() - 1);
            ConverterResolver.BlockResolution resolved = converters.resolveBlock(
                    method, last, pattern, visibleConverters, defaults);
            if (resolved == null) {
                return null;
            }
            block = resolved.block();
            table = resolved.table();
            docString = resolved.docString();
            stepParameters.add(StepType.Parameter.of(last.getSimpleName().toString(),
                    ElementAnnotations.simpleType(last.asType())));
        }
        String deprecated = rawDeprecated;
        if (deprecated.isEmpty() && elements.isDeprecated(method)) {
            deprecated = "Deprecated";
        }
        StepType.Argument argument = switch (block) {
            case NONE -> StepType.Argument.NONE;
            case DATA_TABLE -> StepType.Argument.DATA_TABLE;
            case DOC_STRING -> StepType.Argument.DOC_STRING;
            case ANY -> StepType.Argument.ANY;
        };
        GlueFilterReader.Filter filter = filters.filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        String bridgeMethod = bridgeName(owner, method);
        String id = elements.getBinaryName(owner) + "#" + bridgeMethod;
        try {
            StepType stepType = new StepType(id, kind, pattern, patternKind, stepParameters, argument, description,
                    deprecated, filter.where());
            return new GlueStep(owner, method, stepType, List.copyOf(conversions), block, table, docString,
                    bridgeMethod, filter.data(), stepReach);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.STEP_DEFINITION_INVALID, method, String.valueOf(e.getMessage()));
            return null;
        }
    }

    /** Whether {@code method} is glue of one kind; one already read as another kind is reported. */
    private boolean onlyOneKind(ExecutableElement method) {
        if (claimed.contains(method)) {
            report(JvmProblem.GLUE_METHOD_ROLES, method,
                    "a glue method is a converter, a step, an around or an observer, not more than one");
            return false;
        }
        return true;
    }

    /** Whether {@code type}'s glue methods are read: source class, same project, or {@code LIBRARY} glue. */
    private boolean visible(TypeElement type) {
        String project = projects.get(type);
        return project == null || project.equals(thisProject) || annotations.reach(type).visibility().equals("LIBRARY")
                || declaresContributedGlue(type);
    }

    private boolean declaresContributedGlue(TypeElement type) {
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (declaresContributedGlue(method)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The policy {@code @PolicyBy} names on {@code tag}: a public, concrete {@code Middleware} class with a public
     * constructor taking the tag; reported on the tag's annotation type otherwise.
     */
    private @Nullable Policy policy(TypeElement tag, AnnotationMirror policyBy, GlueFilter filter) {
        Map<String, Object> values = annotations.values(policyBy);
        if (!(values.get("value") instanceof DeclaredType declared)
                || !(declared.asElement() instanceof TypeElement middleware)) {
            report(JvmProblem.POLICY_BY_CLASS_MISSING, tag, "@PolicyBy names no class");
            return null;
        }
        TypeElement middlewareType = elements.getTypeElement(MIDDLEWARE);
        boolean isMiddleware = middlewareType != null
                && types.isAssignable(types.erasure(middleware.asType()), types.erasure(middlewareType.asType()));
        boolean reachable = middleware.getKind() == ElementKind.CLASS
                && !middleware.getModifiers().contains(Modifier.ABSTRACT);
        for (Element enclosing = middleware; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            reachable &= type.getModifiers().contains(Modifier.PUBLIC)
                    && (type.getNestingKind() == NestingKind.TOP_LEVEL || type.getModifiers().contains(Modifier.STATIC));
        }
        boolean constructible = ElementFilter.constructorsIn(middleware.getEnclosedElements()).stream()
                .anyMatch(constructor -> constructor.getModifiers().contains(Modifier.PUBLIC)
                        && constructor.getParameters().size() == 1
                        && types.isSameType(constructor.getParameters().get(0).asType(), tag.asType()));
        if (!isMiddleware || !reachable || !constructible) {
            report(JvmProblem.POLICY_BY_CLASS_INVALID, tag,
                    "@PolicyBy(" + middleware.getSimpleName() + ".class) needs a public, concrete Middleware "
                    + "class with a public constructor taking a @" + tag.getSimpleName());
            return null;
        }
        return new Policy(middleware, values.get("order") instanceof Integer order ? order : 0, filter);
    }

    /** The tag type of {@code type}, an annotation type carrying {@code @Meta}; reports one that cannot be read. */
    private @Nullable TagType tagType(TypeElement type) {
        if (tagTypesByElement.containsKey(type)) {
            return tagTypesByElement.get(type);
        }
        TagType tagType = null;
        try {
            tagType = tagTypes.tagType(type).orElse(null);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.META_UNREADABLE, type, "its @Meta cannot be read: " + e.getMessage());
        }
        tagTypesByElement.put(type, tagType);
        return tagType;
    }

    private static void collectTypes(Element element, List<TypeElement> found) {
        if (element instanceof TypeElement type) {
            found.add(type);
            for (Element enclosed : type.getEnclosedElements()) {
                collectTypes(enclosed, found);
            }
        }
    }

    /**
     * The name of the bridge method of {@code method}'s next binding: its name, its rank among the methods of that
     * name ordered by their erased parameter types, and the binding's number. It is the same whether the glue is read
     * from its sources or, in a later compilation, from its class file, where methods may be in another order.
     */
    private String bridgeName(TypeElement owner, ExecutableElement method) {
        String name = method.getSimpleName().toString();
        List<String> signatures = new ArrayList<>();
        for (ExecutableElement candidate : ElementFilter.methodsIn(owner.getEnclosedElements())) {
            if (candidate.getSimpleName().contentEquals(name)) {
                signatures.add(signature(candidate));
            }
        }
        signatures.sort(Comparator.naturalOrder());
        int rank = signatures.indexOf(signature(method));
        int binding = bindings.merge(method, 1, Integer::sum) - 1;
        return name + "_" + rank + "_" + binding;
    }

    private String signature(ExecutableElement method) {
        List<String> parameters = new ArrayList<>();
        for (VariableElement parameter : method.getParameters()) {
            parameters.add(types.erasure(parameter.asType()).toString());
        }
        return String.join(",", parameters);
    }

    private GlueSource.Contribution contribution(TypeElement owner, ExecutableElement method) {
        GlueSource.Contribution cached = contributions.get(method);
        if (cached != null) {
            return cached;
        }
        if (glueSources.isEmpty()) {
            return GlueSource.Contribution.EMPTY;
        }
        List<GlueSource.StepDeclaration> steps = new ArrayList<>();
        List<GlueSource.HookDeclaration> hooks = new ArrayList<>();
        List<GlueSource.ConverterDeclaration> readConverters = new ArrayList<>();
        for (GlueSource source : glueSources) {
            GlueSource.Contribution part = source.read(context(source), owner, method);
            steps.addAll(part.steps());
            hooks.addAll(part.hooks());
            readConverters.addAll(part.converters());
        }
        GlueSource.Contribution combined = steps.isEmpty() && hooks.isEmpty() && readConverters.isEmpty()
                ? GlueSource.Contribution.EMPTY
                : new GlueSource.Contribution(steps, hooks, readConverters);
        contributions.put(method, combined);
        return combined;
    }

    private boolean declaresContributedGlue(ExecutableElement method) {
        for (GlueSource source : glueSources) {
            if (source.declaresGlue(context(source), method)) {
                return true;
            }
        }
        return false;
    }

    /** The context {@code source} is given. */
    private GlueSource.Context context(GlueSource source) {
        return Objects.requireNonNull(sourceContexts.get(source), "not a glue source of this reader");
    }

    /** A context reporting under the codes of {@code catalog}, if any, and the generic ones. */
    private GlueSource.Context context(@Nullable CodeCatalog catalog) {
        return new GlueSource.Context() {
            @Override
            public Elements elements() {
                return elements;
            }

            @Override
            public Types types() {
                return types;
            }

            @Override
            public void report(Element element, String code, String message, Map<String, String> arguments,
                               Map<String, List<String>> lists) {
                if (catalog == null) {
                    throw new IllegalArgumentException("a glue source that declares no codes reported " + code);
                }
                if (problems.source(catalog, element, code, message, arguments, lists)) {
                    failed = true;
                }
            }

            @Override
            public void report(Element element, String code, String message) {
                report(element, code, message, Map.of(), Map.of());
            }

            @Override
            public void reportError(Element element, String message) {
                GlueReader.this.report(JvmProblem.GLUE_SOURCE_ERROR, element, message);
            }

            @Override
            public void reportWarning(Element element, String message) {
                problems.glue(JvmProblem.GLUE_SOURCE_WARNING, element, message);
            }
        };
    }

    private void report(JvmProblem problem, Element element, String message) {
        failed = true;
        problems.glue(problem, element, message);
    }
}
