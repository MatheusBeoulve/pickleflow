package io.pickleflow.processor;

import io.pickleflow.gherkin.jvm.ElementTagTypes;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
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
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
    static final String POLICY_BY = "io.pickleflow.processor.api.PolicyBy";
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
     * @param owner        its glue class
     * @param method       the method
     * @param kind         what it converts
     * @param bridgeMethod the name of the bridge method calling it
     * @param type         the type it converts into: what it returns
     * @param contentTypes for a {@code @DocStringType}, the DocString content types it converts, lower case; empty
     *                     for those written without one
     */
    record Converter(TypeElement owner, ExecutableElement method, ConverterKind kind, String bridgeMethod,
                     TypeMirror type, List<String> contentTypes) {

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
     * How a table becomes the trailing argument: transposed first when it says so, then through {@code converter}, else
     * through {@code defaultConverter}, else as it is.
     */
    record TableConversion(boolean transpose, @Nullable Converter converter, @Nullable Converter defaultConverter) {}

    /**
     * How a DocString becomes the trailing argument: as it is, or its body through the first of {@code converters}
     * converting its content type, else through {@code defaultConverter}, the DocString itself given to it.
     */
    record DocConversion(boolean asIs, List<Converter> converters, @Nullable Converter defaultConverter) {

        /** Whether a DocString of {@code contentType} can become the argument. */
        boolean converts(@Nullable String contentType) {
            return asIs || defaultConverter != null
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
     *                     classes and its package; {@code null} for all of them
     * @param reach        the features it applies to
     */
    record GlueStep(TypeElement owner, ExecutableElement method, StepType stepType, List<Conversion> conversions,
                    Block block, @Nullable TableConversion table, @Nullable DocConversion docString,
                    String bridgeMethod, @Nullable QueryExpression filter, Reach reach) {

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
     * A method wrapping each lifetime of a scope.
     *
     * @param owner        its glue class
     * @param method       the method, taking the {@code Execution}
     * @param scope        the scope whose lifetimes it wraps
     * @param order        lower wraps outermost
     * @param bridgeMethod the name of the bridge method calling it
     * @param filter       the nodes it wraps, as for {@link GlueStep#filter()}; {@code null} for all of them
     * @param reach        the features it applies to
     */
    record GlueAround(TypeElement owner, ExecutableElement method, String scope, int order, String bridgeMethod,
                      @Nullable QueryExpression filter, Reach reach) {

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
    record TagDeclaration(TagType type, TypeElement element, @Nullable Policy policy) {}

    /**
     * A tag's policy.
     *
     * @param middleware the {@code Middleware} class, constructed with the tag
     * @param order      lower wraps outermost
     */
    record Policy(TypeElement middleware, int order) {}

    /**
     * The glue of a compilation.
     *
     * @param steps          the step definitions, ordered by their glue class's name, then as declared
     * @param converters     the converters, in the same order
     * @param parameterTypes every parameter type steps may use: the built-in ones, replaced by those declared
     * @param docStringTypes the DocString content types the {@code @DocStringType}s convert
     * @param arounds        the around methods, ordered by their glue class's name, then as declared
     * @param observers      the observer methods, ordered as the arounds
     * @param tags           the {@code @Meta} annotation types, ordered by name
     * @param localGlue      the glue classes of this compilation's sources, which get bridges and an index entry
     * @param localTags      the {@code @Meta} annotation types of this compilation's sources, for the index
     */
    record Glue(List<GlueStep> steps, List<Converter> converters, List<ParameterTypeSchema> parameterTypes,
                List<String> docStringTypes, List<GlueAround> arounds, List<GlueObserver> observers,
                List<TagDeclaration> tags, List<TypeElement> localGlue, List<TypeElement> localTags) {}

    /** The scopes the generated nodes open, which arounds may wrap. */
    static final String RUN = "run";
    static final Set<String> SCOPES = Set.of(RUN, "feature", "rule", "scenario");

    private static final Map<String, Map<String, String>> PARSERS = Map.of(
            "int", Map.of("int", "Integer.parseInt", "java.lang.Integer", "Integer.valueOf"),
            "byte", Map.of("byte", "Byte.parseByte", "java.lang.Byte", "Byte.valueOf"),
            "short", Map.of("short", "Short.parseShort", "java.lang.Short", "Short.valueOf"),
            "long", Map.of("long", "Long.parseLong", "java.lang.Long", "Long.valueOf"),
            "float", Map.of("float", "Float.parseFloat", "java.lang.Float", "Float.valueOf"),
            "double", Map.of("double", "Double.parseDouble", "java.lang.Double", "Double.valueOf"),
            "BigInteger", Map.of("java.math.BigInteger", "new java.math.BigInteger"),
            "BigDecimal", Map.of("java.math.BigDecimal", "new java.math.BigDecimal"));

    private final Elements elements;
    private final Types types;
    private final Messager messager;
    private final ElementTagTypes tagTypes;
    private final Map<TypeElement, TagType> tagTypesByElement = new HashMap<>();
    private final Map<String, Boolean> carriers = new HashMap<>();
    private final Map<ExecutableElement, Integer> bindings = new HashMap<>();
    private final Map<TypeElement, String> projects = new HashMap<>();
    private String thisProject = "";
    /** The methods already read as glue of a kind: converters, then steps, then arounds, then observers. */
    private final Set<ExecutableElement> claimed = new HashSet<>();
    private boolean failed;

    GlueReader(Elements elements, Types types, Messager messager) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
        this.tagTypes = new ElementTagTypes(elements);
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
        Set<TypeElement> all = new LinkedHashSet<>(sourceTypes);
        for (TypeElement type : external.keySet()) {
            if (!all.contains(type)) {
                all.add(type);
                projects.put(type, external.get(type));
            }
        }
        List<TypeElement> glueTypes = new ArrayList<>(all);
        glueTypes.sort(Comparator.comparing(type -> type.getQualifiedName().toString()));

        List<TagDeclaration> tags = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            TagType tagType = tagType(type);
            if (tagType != null) {
                AnnotationMirror policyBy = annotation(type, POLICY_BY);
                Policy policy = policyBy != null ? policy(type, policyBy) : null;
                if (policyBy == null || policy != null) {
                    tags.add(new TagDeclaration(tagType, type, policy));
                }
            }
        }

        List<Converter> converters = new ArrayList<>();
        Map<String, Converter> byPlaceholder = new HashMap<>();
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            parameterTypes.put(builtIn.placeholder(), builtIn);
        }
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                Converter converter = converter(type, method, converters, byPlaceholder, parameterTypes);
                if (converter != null) {
                    converters.add(converter);
                    claimed.add(method);
                }
            }
        }
        List<ParameterTypeSchema> allParameterTypes = List.copyOf(parameterTypes.values());
        Converter defaultConverter = converters.stream()
                .filter(converter -> converter.kind() == ConverterKind.DEFAULT)
                .findFirst()
                .orElse(null);

        List<GlueStep> steps = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                List<Map<String, Object>> bindings = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    collect(STEP, annotation, bindings);
                }
                if (bindings.isEmpty() || !callable(type, method, "step") || !onlyOneKind(method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : bindings) {
                    GlueStep step = step(type, method, binding, converters, byPlaceholder, defaultConverter,
                            allParameterTypes);
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }
        }
        List<GlueAround> arounds = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                List<Map<String, Object>> bindings = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    collect(AROUND, annotation, bindings);
                }
                if (bindings.isEmpty() || !callable(type, method, "around") || !onlyOneKind(method)) {
                    continue;
                }
                claimed.add(method);
                for (Map<String, Object> binding : bindings) {
                    GlueAround around = around(type, method, binding);
                    if (around != null) {
                        arounds.add(around);
                    }
                }
            }
        }
        List<GlueObserver> observers = new ArrayList<>();
        for (TypeElement type : glueTypes) {
            if (!visible(type)) {
                continue;
            }
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                AnnotationMirror observer = annotation(method, OBSERVER);
                if (observer == null || !callable(type, method, "observer") || !onlyOneKind(method)) {
                    continue;
                }
                claimed.add(method);
                GlueObserver read = observer(type, method, observer);
                if (read != null) {
                    observers.add(read);
                }
            }
        }
        Set<String> docStringTypes = new LinkedHashSet<>();
        for (Converter converter : converters) {
            docStringTypes.addAll(converter.contentTypes());
        }
        Set<TypeElement> localGlue = new LinkedHashSet<>();
        steps.forEach(step -> localGlue.add(step.owner()));
        converters.forEach(converter -> localGlue.add(converter.owner()));
        arounds.forEach(around -> localGlue.add(around.owner()));
        observers.forEach(observer -> localGlue.add(observer.owner()));
        localGlue.removeIf(projects::containsKey);
        List<TypeElement> localTags = tags.stream()
                .map(TagDeclaration::element)
                .filter(element -> !projects.containsKey(element))
                .toList();
        return new Glue(List.copyOf(steps), List.copyOf(converters), allParameterTypes, List.copyOf(docStringTypes),
                List.copyOf(arounds), List.copyOf(observers), List.copyOf(tags), List.copyOf(localGlue), localTags);
    }

    /**
     * @param type a class
     * @return whether it, or a class nested in it, declares glue: a step, around, observer or converter method
     */
    boolean declaresGlue(TypeElement type) {
        List<TypeElement> types = new ArrayList<>();
        collectTypes(type, types);
        for (TypeElement candidate : types) {
            for (ExecutableElement method : ElementFilter.methodsIn(candidate.getEnclosedElements())) {
                List<Map<String, Object>> bindings = new ArrayList<>();
                for (AnnotationMirror annotation : method.getAnnotationMirrors()) {
                    collect(STEP, annotation, bindings);
                    collect(AROUND, annotation, bindings);
                }
                if (!bindings.isEmpty() || annotation(method, OBSERVER) != null
                        || annotation(method, PARAMETER_TYPE) != null || annotation(method, DATA_TABLE_TYPE) != null
                        || annotation(method, DOC_STRING_TYPE) != null || annotation(method, DEFAULT_CONVERTER) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /** An {@code @Observer} method, or {@code null} when it cannot observe, which is reported. */
    private @Nullable GlueObserver observer(TypeElement owner, ExecutableElement method, AnnotationMirror observer) {
        List<? extends VariableElement> parameters = method.getParameters();
        TypeElement eventType = elements.getTypeElement(EVENT);
        if (eventType == null) {
            report(method, "an observer needs " + EVENT + " on the class path");
            return null;
        }
        TypeMirror event = eventType.asType();
        TypeMirror parameter = parameters.size() == 1 ? types.erasure(parameters.get(0).asType()) : null;
        if (parameter == null || parameter.getKind() != TypeKind.DECLARED
                || !(types.isAssignable(parameter, event) || types.isAssignable(event, parameter))) {
            report(method, "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        if (annotation(method, WHERE) != null) {
            report(method, "an observer sees the whole run: @Where does not apply to it");
            return null;
        }
        int order = values(observer).get("order") instanceof Integer number ? number : 0;
        return new GlueObserver(owner, method, parameter, order, bridgeName(owner, method), reach(owner));
    }

    /** Whether {@code method} is glue of one kind; one already read as another kind is reported. */
    private boolean onlyOneKind(ExecutableElement method) {
        if (claimed.contains(method)) {
            report(method, "a glue method is a converter, a step, an around or an observer, not more than one");
            return false;
        }
        return true;
    }

    /** Which features {@code owner} applies to: its {@code @Glue}, its enclosing classes', its package's. */
    private Reach reach(TypeElement owner) {
        String visibility = "PROJECT";
        boolean found = false;
        for (Element enclosing = owner; enclosing instanceof TypeElement type && !found;
             enclosing = enclosing.getEnclosingElement()) {
            AnnotationMirror glue = annotation(type, GLUE);
            if (glue != null) {
                visibility = String.valueOf(values(glue).get("visibility"));
                found = true;
            }
        }
        PackageElement pkg = elements.getPackageOf(owner);
        AnnotationMirror packageGlue = pkg != null ? annotation(pkg, GLUE) : null;
        if (!found && packageGlue != null) {
            visibility = String.valueOf(values(packageGlue).get("visibility"));
        }
        return new Reach(visibility, pkg != null ? pkg.getQualifiedName().toString() : "");
    }

    /**
     * Whether {@code type}'s glue methods are read: a class of the sources, or of an earlier compilation of this
     * project, or {@code LIBRARY} glue.
     */
    private boolean visible(TypeElement type) {
        String project = projects.get(type);
        return project == null || project.equals(thisProject) || reach(type).visibility().equals("LIBRARY");
    }

    /**
     * The policy {@code @PolicyBy} names on {@code tag}: a public, concrete {@code Middleware} class with a public
     * constructor taking the tag; reported on the tag's annotation type otherwise.
     */
    private @Nullable Policy policy(TypeElement tag, AnnotationMirror policyBy) {
        Map<String, Object> values = values(policyBy);
        if (!(values.get("value") instanceof DeclaredType declared)
                || !(declared.asElement() instanceof TypeElement middleware)) {
            report(tag, "@PolicyBy names no class");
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
            report(tag, "@PolicyBy(" + middleware.getSimpleName() + ".class) needs a public, concrete Middleware "
                    + "class with a public constructor taking a @" + tag.getSimpleName());
            return null;
        }
        return new Policy(middleware, values.get("order") instanceof Integer order ? order : 0);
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
            report(type, "its @Meta cannot be read: " + e.getMessage());
        }
        tagTypesByElement.put(type, tagType);
        return tagType;
    }

    // ------------------------------------------------------------------------------------------------
    // Arounds and filters
    // ------------------------------------------------------------------------------------------------

    private @Nullable GlueAround around(TypeElement owner, ExecutableElement method, Map<String, Object> binding) {
        String scope = binding.get("scope") instanceof String text ? text.strip() : "";
        if (!SCOPES.contains(scope)) {
            report(method, "no node opens the scope '" + scope + "'; the scopes are run, feature, rule and scenario");
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != 1 || !isType(parameters.get(0).asType(), EXECUTION)) {
            report(method, "an around method takes the wrapped run, an " + EXECUTION);
            return null;
        }
        int order = binding.get("order") instanceof Integer number ? number : 0;
        if (scope.equals(RUN)) {
            // the run carries no tags: its glue class's or package's @Where is for the glue's other methods
            if (annotation(method, WHERE) != null) {
                report(method, "a run around wraps the whole run: @Where does not apply to it");
                return null;
            }
            return new GlueAround(owner, method, scope, order, bridgeName(owner, method), null, reach(owner));
        }
        Filter filter = filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        return new GlueAround(owner, method, scope, order, bridgeName(owner, method), filter.expression(),
                reach(owner));
    }

    /** A filter, or whether one of its expressions could not be read. */
    private record Filter(@Nullable QueryExpression expression, boolean failed) {}

    /**
     * The nodes {@code method}'s glue applies to: those matching every {@code @Where} expression (written directly or
     * through an annotation carrying one) on the method, its classes and its package, and carrying every tag whose
     * {@code @Meta} annotation is on the method or its classes.
     */
    private Filter filter(TypeElement owner, ExecutableElement method) {
        List<QueryExpression> expressions = new ArrayList<>();
        boolean failed = !conditions(method, expressions, true);
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            failed |= !conditions(type, expressions, true);
        }
        PackageElement pkg = elements.getPackageOf(owner);
        if (pkg != null) {
            failed |= !conditions(pkg, expressions, false);
        }
        if (expressions.isEmpty()) {
            return new Filter(null, failed);
        }
        List<QueryExpression> all = List.copyOf(expressions);
        return new Filter(target -> all.stream().allMatch(expression -> expression.matches(target)), failed);
    }

    /** Adds the conditions of {@code element}'s annotations; whether all could be read. */
    private boolean conditions(Element element, List<QueryExpression> expressions, boolean tags) {
        boolean read = true;
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
            for (String query : whereQueries(annotation, new HashSet<>())) {
                try {
                    expressions.add(Queries.parse(query));
                } catch (QuerySyntaxException e) {
                    report(element, "@Where(\"" + query + "\") cannot be read: " + e.getMessage());
                    read = false;
                }
            }
            TagType tagType = tags && !type.getQualifiedName().contentEquals(WHERE) ? tagType(type) : null;
            if (tagType != null) {
                Set<String> names = new HashSet<>();
                for (String name : tagType.names()) {
                    names.add(name.toLowerCase(Locale.ROOT));
                }
                expressions.add(target -> target.tags().stream()
                        .anyMatch(tag -> names.contains(tag.nameWithoutPrefix().toLowerCase(Locale.ROOT))));
            }
        }
        return read;
    }

    /** The {@code @Where} expressions {@code annotation} is, or carries through its annotation type. */
    private List<String> whereQueries(AnnotationMirror annotation, Set<String> visiting) {
        TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
        if (type.getQualifiedName().contentEquals(WHERE)) {
            return values(annotation).get("value") instanceof String query ? List.of(query) : List.of();
        }
        if (isBuiltIn(type) || !visiting.add(type.getQualifiedName().toString())) {
            return List.of();
        }
        List<String> queries = new ArrayList<>();
        for (AnnotationMirror carried : type.getAnnotationMirrors()) {
            queries.addAll(whereQueries(carried, visiting));
        }
        return queries;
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

    // ------------------------------------------------------------------------------------------------
    // Converters
    // ------------------------------------------------------------------------------------------------

    private @Nullable Converter converter(TypeElement owner, ExecutableElement method, List<Converter> known,
                                          Map<String, Converter> byPlaceholder,
                                          Map<String, ParameterTypeSchema> parameterTypes) {
        AnnotationMirror parameterType = annotation(method, PARAMETER_TYPE);
        AnnotationMirror dataTableType = annotation(method, DATA_TABLE_TYPE);
        AnnotationMirror docStringType = annotation(method, DOC_STRING_TYPE);
        AnnotationMirror defaultConverter = annotation(method, DEFAULT_CONVERTER);
        int kinds = (parameterType != null ? 1 : 0) + (dataTableType != null ? 1 : 0)
                + (docStringType != null ? 1 : 0) + (defaultConverter != null ? 1 : 0);
        if (kinds == 0) {
            return null;
        }
        if (kinds > 1) {
            report(method, "a method converts one way: it cannot be more than one of @ParameterType, "
                    + "@DataTableType, @DocStringType and @DefaultConverter");
            return null;
        }
        if (!callable(owner, method, "converter")) {
            return null;
        }
        TypeMirror returned = method.getReturnType();
        if (returned.getKind() == TypeKind.VOID) {
            report(method, "a converter returns what it converts into");
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameterType != null) {
            if (parameters.size() != 1 || !isType(parameters.get(0).asType(), "java.lang.String")) {
                report(method, "a @ParameterType method takes the captured value, a String");
                return null;
            }
            Map<String, Object> values = values(parameterType);
            String placeholder = values.get("value") instanceof String text ? text : "";
            Converter declared = byPlaceholder.get(placeholder);
            if (declared != null) {
                report(method, "parameter type " + placeholder + " is declared twice, also by "
                        + declared.owner().getSimpleName() + "." + declared.method().getSimpleName());
                return null;
            }
            ParameterTypeSchema schema;
            try {
                schema = new ParameterTypeSchema(placeholder, strings(values.get("regexps")),
                        values.get("valueGroup") instanceof Integer group ? group : 0,
                        values.get("escape") instanceof String escape ? escape : "", simpleType(returned),
                        values.get("description") instanceof String description ? description : "");
            } catch (IllegalArgumentException e) {
                report(method, String.valueOf(e.getMessage()));
                return null;
            }
            Converter converter = new Converter(owner, method, ConverterKind.PARAMETER_TYPE,
                    bridgeName(owner, method), returned, List.of());
            byPlaceholder.put(placeholder, converter);
            parameterTypes.put(placeholder, schema);
            return converter;
        }
        if (dataTableType != null) {
            if (parameters.size() != 1 || !isType(parameters.get(0).asType(), DATA_TABLE)) {
                report(method, "a @DataTableType method takes the DataTable");
                return null;
            }
            for (Converter other : known) {
                if (other.kind() == ConverterKind.DATA_TABLE_TYPE && types.isSameType(other.type(), returned)) {
                    report(method, "two @DataTableType methods convert into " + returned + ", also "
                            + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                    return null;
                }
            }
            return new Converter(owner, method, ConverterKind.DATA_TABLE_TYPE, bridgeName(owner, method), returned,
                    List.of());
        }
        if (docStringType != null) {
            if (parameters.size() != 1 || !isType(parameters.get(0).asType(), "java.lang.String")) {
                report(method, "a @DocStringType method takes the DocString's body, a String");
                return null;
            }
            List<String> contentTypes = new ArrayList<>();
            for (String contentType : strings(values(docStringType).get("value"))) {
                String normalized = contentType.strip().toLowerCase(Locale.ROOT);
                if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                    contentTypes.add(normalized);
                }
            }
            for (Converter other : known) {
                if (other.kind() == ConverterKind.DOC_STRING_TYPE && types.isSameType(other.type(), returned)
                        && (contentTypes.isEmpty() ? other.contentTypes().isEmpty()
                        : other.contentTypes().stream().anyMatch(contentTypes::contains))) {
                    report(method, "two @DocStringType methods convert the same content type into " + returned
                            + ", also " + other.owner().getSimpleName() + "." + other.method().getSimpleName());
                    return null;
                }
            }
            return new Converter(owner, method, ConverterKind.DOC_STRING_TYPE, bridgeName(owner, method), returned,
                    List.copyOf(contentTypes));
        }
        if (parameters.size() != 2 || !isType(parameters.get(0).asType(), "java.lang.Object")
                || !isType(parameters.get(1).asType(), "java.lang.reflect.Type")) {
            report(method, "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        for (Converter other : known) {
            if (other.kind() == ConverterKind.DEFAULT) {
                report(method, "there is one @DefaultConverter, " + other.owner().getSimpleName() + "."
                        + other.method().getSimpleName());
                return null;
            }
        }
        return new Converter(owner, method, ConverterKind.DEFAULT, bridgeName(owner, method), returned, List.of());
    }

    // ------------------------------------------------------------------------------------------------
    // @Step, composed or listed
    // ------------------------------------------------------------------------------------------------

    /**
     * Adds the attributes of {@code target} (an annotation such as {@code @Step}) that {@code annotation} gives,
     * directly, composed, or as a list of them.
     */
    private void collect(String target, AnnotationMirror annotation, List<Map<String, Object>> bindings) {
        TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
        if (type.getQualifiedName().contentEquals(target)) {
            bindings.add(values(annotation));
        } else if (isCarrier(target, type)) {
            Map<String, Object> composed = composedOf(target, type, new HashSet<>());
            if (composed != null) {
                Map<String, Object> merged = new LinkedHashMap<>(composed);
                applyAliases(target, type, annotation, merged);
                bindings.add(merged);
            }
        } else if (rawValue(annotation, "value") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof AnnotationValue nested && nested.getValue() instanceof AnnotationMirror mirror) {
                    TypeElement nestedType = (TypeElement) mirror.getAnnotationType().asElement();
                    if (nestedType.getQualifiedName().contentEquals(target) || isCarrier(target, nestedType)) {
                        collect(target, mirror, bindings);
                    }
                }
            }
        }
    }

    /** Whether {@code type} composes {@code target}: carries it, or an annotation that does. */
    private boolean isCarrier(String target, TypeElement type) {
        String name = target + "@" + type.getQualifiedName();
        Boolean known = carriers.get(name);
        if (known != null) {
            return known;
        }
        carriers.put(name, false); // a cycle composes nothing
        boolean carrier = false;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement annotationType = (TypeElement) annotation.getAnnotationType().asElement();
            if (annotationType.getQualifiedName().contentEquals(target)
                    || (!isBuiltIn(annotationType) && isCarrier(target, annotationType))) {
                carrier = true;
                break;
            }
        }
        carriers.put(name, carrier);
        return carrier;
    }

    /** The {@code target} attributes {@code type} stands for: its own {@code target}'s, or its nearest carrier's. */
    private @Nullable Map<String, Object> composedOf(String target, TypeElement type, Set<String> visiting) {
        if (!visiting.add(type.getQualifiedName().toString())) {
            return null;
        }
        AnnotationMirror direct = annotation(type, target);
        if (direct != null) {
            return values(direct);
        }
        Map<String, Object> nearest = null;
        int nearestDepth = Integer.MAX_VALUE;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement carrier = (TypeElement) annotation.getAnnotationType().asElement();
            if (isBuiltIn(carrier) || !isCarrier(target, carrier)) {
                continue;
            }
            int depth = depth(target, carrier, new HashSet<>());
            if (depth < nearestDepth) {
                Map<String, Object> inherited = composedOf(target, carrier, new HashSet<>(visiting));
                if (inherited != null) {
                    Map<String, Object> merged = new LinkedHashMap<>(inherited);
                    applyAliases(target, carrier, annotation, merged);
                    nearest = merged;
                    nearestDepth = depth;
                }
            }
        }
        return nearest;
    }

    /** Annotation hops from {@code type} to a {@code target}. */
    private int depth(String target, TypeElement type, Set<String> visiting) {
        if (!visiting.add(type.getQualifiedName().toString())) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
            TypeElement carrier = (TypeElement) annotation.getAnnotationType().asElement();
            if (carrier.getQualifiedName().contentEquals(target)) {
                return 0;
            }
            if (!isBuiltIn(carrier) && isCarrier(target, carrier)) {
                int below = depth(target, carrier, visiting);
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    /**
     * Puts into {@code composed} each attribute of {@code type} that is an {@code @AliasFor} of a {@code target}
     * attribute and that {@code usage} gives a value other than its default.
     */
    private void applyAliases(String target, TypeElement type, AnnotationMirror usage, Map<String, Object> composed) {
        Map<String, Object> given = new HashMap<>();
        usage.getElementValues().forEach((method, value) ->
                given.put(method.getSimpleName().toString(), plain(value)));
        for (ExecutableElement attribute : ElementFilter.methodsIn(type.getEnclosedElements())) {
            AnnotationMirror alias = annotation(attribute, ALIAS_FOR);
            String name = attribute.getSimpleName().toString();
            if (alias == null || !given.containsKey(name)) {
                continue;
            }
            Object aliased = values(alias).get("annotation");
            if (!(aliased instanceof TypeMirror targetType) || !erased(targetType).equals(target)) {
                continue;
            }
            Object targetAttribute = values(alias).get("attribute");
            String targetName = targetAttribute instanceof String text && !text.isEmpty() ? text : name;
            AnnotationValue defaultValue = attribute.getDefaultValue();
            Object value = given.get(name);
            if (defaultValue == null || !Objects.equals(value, plain(defaultValue))) {
                composed.put(targetName, value);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // One step definition
    // ------------------------------------------------------------------------------------------------

    private @Nullable GlueStep step(TypeElement owner, ExecutableElement method, Map<String, Object> binding,
                                    List<Converter> converters, Map<String, Converter> byPlaceholder,
                                    @Nullable Converter defaultConverter, List<ParameterTypeSchema> parameterTypes) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        if (pattern.isEmpty()) {
            report(method, "a step definition needs a pattern");
            return null;
        }
        StepType.Kind kind = enumValue(StepType.Kind.class, binding.get("kind"), StepType.Kind.ANY);
        StepType.PatternKind patternKind =
                enumValue(StepType.PatternKind.class, binding.get("patternKind"), StepType.PatternKind.EXPRESSION);
        List<String> captures;
        try {
            captures = StepMatcher.captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""), parameterTypes);
        } catch (IllegalArgumentException e) {
            report(method, "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage());
            return null;
        }
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != captures.size() && parameters.size() != captures.size() + 1) {
            report(method, "it takes " + parameters.size() + " parameters, but \"" + pattern + "\" captures "
                    + captures.size());
            return null;
        }
        List<Conversion> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(parameters.size());
        for (int i = 0; i < captures.size(); i++) {
            VariableElement parameter = parameters.get(i);
            Conversion conversion = conversion(captures.get(i), parameter.asType(), i, byPlaceholder,
                    defaultConverter, parameterTypes);
            if (conversion == null) {
                report(method, "parameter '" + parameter.getSimpleName() + "' is " + parameter.asType()
                        + ", which " + describe(captures.get(i)) + " cannot become without a @DefaultConverter");
                return null;
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(parameter.getSimpleName().toString(),
                    simpleType(parameter.asType())));
        }
        Block block = Block.NONE;
        TableConversion table = null;
        DocConversion docString = null;
        if (parameters.size() == captures.size() + 1) {
            VariableElement last = parameters.get(parameters.size() - 1);
            TypeMirror type = last.asType();
            boolean transpose = annotation(last, TRANSPOSE) != null;
            Converter tableConverter = converters.stream()
                    .filter(converter -> converter.kind() == ConverterKind.DATA_TABLE_TYPE
                            && types.isSameType(converter.type(), type))
                    .findFirst()
                    .orElse(null);
            List<Converter> docConverters = converters.stream()
                    .filter(converter -> converter.kind() == ConverterKind.DOC_STRING_TYPE
                            && types.isSameType(converter.type(), type))
                    .toList();
            if (isType(type, DATA_TABLE)) {
                block = Block.DATA_TABLE;
                table = new TableConversion(transpose, null, null);
            } else if (isType(type, DOC_STRING)) {
                if (transpose) {
                    report(method, "@Transpose transposes a DataTable, not a DocString");
                    return null;
                }
                block = Block.DOC_STRING;
                docString = new DocConversion(true, List.of(), null);
            } else if (transpose) {
                if (tableConverter == null && defaultConverter == null) {
                    report(method, "its last parameter, of type " + type + ", takes a transposed DataTable, "
                            + "which needs a @DataTableType or a @DefaultConverter");
                    return null;
                }
                block = Block.DATA_TABLE;
                table = new TableConversion(true, tableConverter, defaultConverter);
            } else if (tableConverter != null || !docConverters.isEmpty()) {
                if (tableConverter != null) {
                    table = new TableConversion(false, tableConverter, defaultConverter);
                }
                if (!docConverters.isEmpty()) {
                    docString = new DocConversion(false, docConverters, defaultConverter);
                }
                block = table != null && docString != null ? Block.ANY
                        : table != null ? Block.DATA_TABLE : Block.DOC_STRING;
            } else if (defaultConverter != null) {
                block = Block.ANY;
                table = new TableConversion(false, null, defaultConverter);
                docString = new DocConversion(false, List.of(), defaultConverter);
            } else {
                report(method, "its last parameter, of type " + type + ", is no capture of \"" + pattern
                        + "\"; as a table or DocString it needs a @DataTableType, a @DocStringType or a "
                        + "@DefaultConverter, unless it is a DataTable or a DocString");
                return null;
            }
            stepParameters.add(StepType.Parameter.of(last.getSimpleName().toString(), simpleType(type)));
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
            case ANY -> StepType.Argument.ANY;
        };
        Filter filter = filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        String bridgeMethod = bridgeName(owner, method);
        String id = elements.getBinaryName(owner) + "#" + bridgeMethod;
        try {
            StepType stepType = new StepType(id, kind, pattern, patternKind, stepParameters, argument, description,
                    deprecated);
            return new GlueStep(owner, method, stepType, List.copyOf(conversions), block, table, docString,
                    bridgeMethod, filter.expression(), reach(owner));
        } catch (IllegalArgumentException e) {
            report(method, String.valueOf(e.getMessage()));
            return null;
        }
    }

    /**
     * How a capture of {@code placeholder} becomes the parameter {@code index}, of {@code type}: as it is into a
     * String; through its {@code @ParameterType} method into what that returns; parsed into a built-in type's type;
     * through the default converter into anything else. {@code null} when it cannot.
     */
    private @Nullable Conversion conversion(String placeholder, TypeMirror type, int index,
                                            Map<String, Converter> byPlaceholder,
                                            @Nullable Converter defaultConverter,
                                            List<ParameterTypeSchema> parameterTypes) {
        if (isType(type, "java.lang.String")) {
            return new Conversion.Raw();
        }
        Converter declared = byPlaceholder.get(placeholder);
        if (declared != null && sameOrBoxed(declared.type(), type)) {
            return new Conversion.Converted(declared);
        }
        if (declared == null) {
            String declaredType = parameterTypes.stream()
                    .filter(parameterType -> parameterType.placeholder().equals(placeholder))
                    .map(ParameterTypeSchema::type)
                    .findFirst()
                    .orElse("");
            Map<String, String> parsers = PARSERS.get(declaredType);
            String call = parsers != null ? parsers.get(erased(type)) : null;
            if (call != null) {
                return new Conversion.Parsed(call);
            }
        }
        return defaultConverter != null ? new Conversion.Defaulted(defaultConverter, index) : null;
    }

    private boolean sameOrBoxed(TypeMirror converted, TypeMirror wanted) {
        return types.isSameType(boxed(converted), boxed(wanted));
    }

    private TypeMirror boxed(TypeMirror type) {
        return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
    }

    private static String describe(String placeholder) {
        return placeholder.isEmpty() ? "a regular expression group (a String)" : placeholder;
    }

    /** Glue the generated code can call: not private, and for an instance method a class a framework constructs. */
    private boolean callable(TypeElement owner, ExecutableElement method, String what) {
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            report(method, "a " + what + " method cannot be private");
            return false;
        }
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            if (type.getModifiers().contains(Modifier.PRIVATE)) {
                report(method, "its class " + type.getSimpleName() + " cannot be private");
                return false;
            }
        }
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            boolean inner = owner.getNestingKind() != NestingKind.TOP_LEVEL
                    && !owner.getModifiers().contains(Modifier.STATIC);
            if (owner.getKind() != ElementKind.CLASS || owner.getModifiers().contains(Modifier.ABSTRACT) || inner) {
                report(method, "an instance " + what + " method must be in a concrete top-level or static nested "
                        + "class");
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------
    // Annotation values and types
    // ------------------------------------------------------------------------------------------------

    private Map<String, Object> values(AnnotationMirror annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        elements.getElementValuesWithDefaults(annotation).forEach((method, value) ->
                values.put(method.getSimpleName().toString(), plain(value)));
        return values;
    }

    /** The value of an attribute as the compiler gives it: a list of {@link AnnotationValue}s for an array. */
    private @Nullable Object rawValue(AnnotationMirror annotation, String name) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(annotation).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) {
                return entry.getValue().getValue();
            }
        }
        return null;
    }

    /** A value as plain data: an enum constant as its name, a class as its type, an array as a list. */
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

    private static boolean isType(TypeMirror type, String name) {
        return erased(type).equals(name);
    }

    /**
     * A type's name without its type arguments or type annotations, such as {@code java.util.List}, {@code int} or
     * {@code java.lang.String[]} for {@code @Nullable String[]}.
     */
    static String erased(TypeMirror type) {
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

    /** Whether {@code type} names a type variable anywhere, so generated code cannot write it. */
    static boolean hasTypeVariable(TypeMirror type) {
        return switch (type.getKind()) {
            case TYPEVAR, INTERSECTION, UNION -> true;
            case ARRAY -> hasTypeVariable(((ArrayType) type).getComponentType());
            case WILDCARD -> {
                WildcardType wildcard = (WildcardType) type;
                yield (wildcard.getExtendsBound() != null && hasTypeVariable(wildcard.getExtendsBound()))
                        || (wildcard.getSuperBound() != null && hasTypeVariable(wildcard.getSuperBound()));
            }
            case DECLARED -> ((DeclaredType) type).getTypeArguments().stream().anyMatch(GlueReader::hasTypeVariable);
            default -> false;
        };
    }

    private void report(Element element, String message) {
        failed = true;
        messager.printMessage(Diagnostic.Kind.ERROR, "PickleFlow: " + message, element);
    }
}
