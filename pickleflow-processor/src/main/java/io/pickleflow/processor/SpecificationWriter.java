package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.gherkin.Outlines;
import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QueryTarget;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Constraint;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Writes the {@link ExecutableSpecification} of one feature file: one method per node of its tree, which mirrors the
 * file. A feature, rule and scenario open the lifetimes of the scopes {@code feature}, {@code rule} and
 * {@code scenario}; an outline holds one container per Examples table, which holds one scenario per row; a
 * background's steps run first in each scenario of its feature or rule. A step runs the bridge method of the step
 * definition it matches, its captured values, table cells and DocString resolved by the lifetime's {@link Resolver};
 * a step no definition matches throws {@link PendingException}.
 */
final class SpecificationWriter {

    /**
     * What a feature file generated.
     *
     * @param file    the specification
     * @param glue    the glue classes it registers: those of the instance methods its steps run, converters included
     * @param warnings what to warn of, located in the feature file
     */
    record Written(JavaFile file, Set<TypeElement> glue, List<String> warnings) {}

    /**
     * A step that cannot run as written, located in its feature file: more than one step definition matches it, or its
     * definition cannot take its table or DocString. The file is not generated.
     */
    static final class StepError extends Exception {
        private static final long serialVersionUID = 1L;

        StepError(String message) {
            super(message, null, false, false);
        }
    }

    private static final ClassName CONTAINER = ClassName.get(Container.class);
    private static final ClassName LEAF = ClassName.get(Leaf.class);
    private static final ClassName DESCRIPTOR = ClassName.get(Descriptor.class);
    private static final ClassName KIND = ClassName.get(Descriptor.Kind.class);
    private static final ClassName ON_CHILD_FAILURE = ClassName.get(OnChildFailure.class);
    private static final ClassName LOCATION = ClassName.get(Location.class);
    private static final ClassName TAG = ClassName.get(Tag.class);
    private static final ClassName LIST = ClassName.get(List.class);
    private static final ClassName MAP = ClassName.get(Map.class);

    private final String path;
    private final StepMatcher matcher;
    private final Map<String, GlueReader.GlueStep> steps;
    private final List<GlueReader.GlueAround> arounds;
    private final TagConstraints constraints;
    private final TagImplementations implementations;
    private final @Nullable String text;
    private final boolean unchecked;
    private boolean readsTagValues;
    private final List<String> warnings = new ArrayList<>();
    private final TypeSpec.Builder type;
    private final Set<TypeElement> glue = new LinkedHashSet<>();
    private final Map<String, Integer> idCounts = new HashMap<>();
    private int methods;
    private @Nullable Feature feature;
    private @Nullable Rule rule;

    private SpecificationWriter(String path, ClassName name, @Nullable String text, StepMatcher matcher,
                                Map<String, GlueReader.GlueStep> steps, List<GlueReader.GlueAround> arounds,
                                TagConstraints constraints, TagImplementations implementations) {
        this.path = path;
        this.matcher = matcher;
        this.steps = steps;
        this.arounds = arounds;
        this.constraints = constraints;
        this.implementations = implementations;
        this.text = text;
        this.unchecked = text == null;
        this.type = TypeSpec.classBuilder(name)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(ExecutableSpecification.class);
    }

    /**
     * @param path     the feature file's resource path, such as {@code features/checkout.feature}
     * @param uri      where it was read
     * @param name     the specification's class
     * @param features its features
     * @param text     its text, which its specification checks is still the text it can read when it runs;
     *                 {@code null} for features a {@code FeatureSource} read, which were not checked as editors check
     *                 them, so that the steps no definition matches are warned of here
     * @param matcher  matches its steps to the step definitions
     * @param steps       the step definitions, by {@link StepType#id()}
     * @param arounds     the around methods
     * @param constraints     the constraints tags give
     * @param implementations constructs tags as instances of their annotations, for policies
     * @return the specification, and the glue classes its steps run on
     * @throws StepError if a step, an outline's row included, cannot run as written, or a tag's constraint cannot
     *                   be read
     */
    static Written write(String path, URI uri, ClassName name, List<Feature> features, @Nullable String text,
                         StepMatcher matcher, Map<String, GlueReader.GlueStep> steps,
                         List<GlueReader.GlueAround> arounds, TagConstraints constraints,
                         TagImplementations implementations) throws StepError {
        SpecificationWriter writer = new SpecificationWriter(path, name, text, matcher, steps, arounds,
                constraints, implementations);
        List<CodeBlock> roots = new ArrayList<>();
        for (Feature feature : features) {
            roots.add(writer.feature(feature));
        }
        return writer.finish(uri, name, roots);
    }

    private Written finish(URI uri, ClassName name, List<CodeBlock> roots) {
        type.addJavadoc("The execution tree of {@code $L}, generated by PickleFlow.\n", path)
                .addField(FieldSpec.builder(URI.class, "SOURCE", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                        .initializer("$T.create($S)", URI.class, uri.toString())
                        .build())
                .addMethod(MethodSpec.methodBuilder("features")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(ParameterizedTypeName.get(LIST, CONTAINER))
                        .addCode(text != null ? CodeBlock.of("checkSource();\n") : CodeBlock.of(""))
                        .addStatement("return $T.of($L)", LIST, CodeBlock.join(roots, ", "))
                        .build());
        if (text != null) {
            addSourceCheck(name, text);
        }
        List<CodeBlock> glueClasses = new ArrayList<>();
        for (TypeElement owner : glue) {
            glueClasses.add(CodeBlock.of("$T.GLUE", BridgeWriter.bridgeName(owner)));
            type.addOriginatingElement(owner);
        }
        type.addMethod(MethodSpec.methodBuilder("glue")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(ParameterizedTypeName.get(LIST, ParameterizedTypeName.get(ClassName.get(Class.class),
                                WildcardTypeName.subtypeOf(Object.class))))
                        .addStatement("return $T.of($L)", LIST, CodeBlock.join(glueClasses, ", "))
                        .build())
                .addMethod(MethodSpec.methodBuilder("resolved")
                        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                        .returns(String.class)
                        .addParameter(Lifetime.class, "lifetime")
                        .addParameter(String.class, "raw")
                        .addStatement("return lifetime.getInstance($T.class).text(raw)", Resolver.class)
                        .build());
        if (readsTagValues) {
            TypeVariableName enumType = TypeVariableName.get("E",
                    ParameterizedTypeName.get(ClassName.get(Enum.class), TypeVariableName.get("E")));
            type.addMethod(MethodSpec.methodBuilder("tagValue")
                            .addJavadoc("A tag's value written as a placeholder or expression, read when its policy runs.\n")
                            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                            .returns(Object.class)
                            .addParameter(Execution.class, "execution")
                            .addParameter(String.class, "raw")
                            .addStatement("$T value = execution.lifetime().getInstance($T.class).value(raw)",
                                    Object.class, Resolver.class)
                            .addStatement("return $T.requireNonNull(value, raw)", Objects.class)
                            .build())
                    .addMethod(MethodSpec.methodBuilder("number")
                            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                            .returns(Number.class)
                            .addParameter(Object.class, "value")
                            .addStatement("return value instanceof $T number ? number : new $T($T.valueOf(value))",
                                    Number.class, BigDecimal.class, String.class)
                            .build())
                    .addMethod(MethodSpec.methodBuilder("tagChar")
                            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                            .returns(TypeName.CHAR)
                            .addParameter(Object.class, "value")
                            .beginControlFlow("if (value instanceof $T character)", Character.class)
                            .addStatement("return character")
                            .endControlFlow()
                            .addStatement("$T text = $T.valueOf(value)", String.class, String.class)
                            .beginControlFlow("if (text.length() == 1)")
                            .addStatement("return text.charAt(0)")
                            .endControlFlow()
                            .addStatement("throw new $T($S + text + $S)", IllegalArgumentException.class,
                                    "Expected single character, got '", "'")
                            .build())
                    .addMethod(MethodSpec.methodBuilder("tagEnum")
                            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                            .addTypeVariable(enumType)
                            .returns(enumType)
                            .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class), enumType), "enumType")
                            .addParameter(Object.class, "value")
                            .beginControlFlow("if (enumType.isInstance(value))")
                            .addStatement("return enumType.cast(value)")
                            .endControlFlow()
                            .addStatement("$T text = $T.valueOf(value).strip()", String.class, String.class)
                            .addStatement("int dot = text.lastIndexOf('.')")
                            .addStatement("$T constant = text.substring(dot + 1)", String.class)
                            .beginControlFlow("if (dot >= 0)")
                            .addStatement("$T qualifier = text.substring(0, dot)", String.class)
                            .addStatement("$T simple = enumType.getSimpleName()", String.class)
                            .beginControlFlow("if (!qualifier.equals(simple) && !qualifier.endsWith($S + simple))", ".")
                            .addStatement("throw new $T($S + simple + $S + constant + $S + qualifier)",
                                    IllegalArgumentException.class, "No enum constant ", ".", " in ")
                            .endControlFlow()
                            .endControlFlow()
                            .beginControlFlow("for ($T declared : enumType.getEnumConstants())", enumType)
                            .beginControlFlow("if (declared.name().equalsIgnoreCase(constant))")
                            .addStatement("return declared")
                            .endControlFlow()
                            .endControlFlow()
                            .addStatement("throw new $T($S + enumType.getSimpleName() + $S + constant)",
                                    IllegalArgumentException.class, "No enum constant ", ".")
                            .build());
        }
        JavaFile file = JavaFile.builder(name.packageName(), type.build())
                .addFileComment("Generated by PickleFlow from $L; do not edit.", path)
                .skipJavaLangImports(true)
                .build();
        return new Written(file, glue, List.copyOf(warnings));
    }

    /**
     * Adds {@code checkSource()}: whether the feature file the specification can read when it runs, as a class path
     * resource or a file, is still the text it was generated from. A build tool that recompiles only when Java sources
     * change, such as Maven, otherwise runs the old specification of a feature edited since, silently. Another class
     * path entry may hold a file of the same path, so any copy still being that text will do.
     */
    private void addSourceCheck(ClassName name, String source) {
        CodeBlock failure = CodeBlock.of("throw new $T(SOURCE + $S)", IllegalStateException.class,
                " has changed since PickleFlow generated its specification from it: compile again, such as with a "
                        + "clean build, so that it runs as it is now");
        type.addField(FieldSpec.builder(String.class, "SOURCE_SHA256", Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                        .initializer("$S", sha256(source))
                        .build())
                .addMethod(MethodSpec.methodBuilder("checkSource")
                        .addJavadoc("Fails when no copy of the feature file it can read is still the text it was "
                                + "generated from.\n")
                        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                        .addStatement("boolean found = false")
                        .beginControlFlow("try")
                        .beginControlFlow("if ($S.equals(SOURCE.getScheme()))", "classpath")
                        .addStatement("$T<$T> copies = $T.class.getClassLoader().getResources("
                                + "SOURCE.getSchemeSpecificPart())", Enumeration.class, URL.class, name)
                        .beginControlFlow("while (copies.hasMoreElements())")
                        .beginControlFlow("try ($T in = copies.nextElement().openStream())", InputStream.class)
                        .addStatement("found = true")
                        .beginControlFlow("if (isSource(in.readAllBytes()))")
                        .addStatement("return")
                        .endControlFlow()
                        .endControlFlow()
                        .endControlFlow()
                        .nextControlFlow("else if ($S.equals(SOURCE.getScheme()) && $T.isRegularFile($T.of(SOURCE)))",
                                "file", Files.class, Path.class)
                        .addStatement("found = true")
                        .beginControlFlow("if (isSource($T.readAllBytes($T.of(SOURCE))))", Files.class, Path.class)
                        .addStatement("return")
                        .endControlFlow()
                        .endControlFlow()
                        .nextControlFlow("catch ($T ignored)", NoSuchFileException.class)
                        .addComment("missing feature file cannot be checked")
                        .nextControlFlow("catch ($T e)", IOException.class)
                        .addStatement("throw new $T($S + SOURCE, e)", UncheckedIOException.class,
                                "Cannot verify feature source ")
                        .endControlFlow()
                        .beginControlFlow("if (found)")
                        .addStatement(failure)
                        .endControlFlow()
                        .build())
                .addMethod(MethodSpec.methodBuilder("isSource")
                        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                        .returns(TypeName.BOOLEAN)
                        .addParameter(byte[].class, "bytes")
                        .beginControlFlow("try")
                        .addStatement("byte[] text = new $T(bytes, $T.UTF_8).getBytes($T.UTF_8)", String.class,
                                StandardCharsets.class, StandardCharsets.class)
                        .addStatement("return $T.of().formatHex($T.getInstance($S).digest(text))"
                                + ".equals(SOURCE_SHA256)", HexFormat.class, MessageDigest.class, "SHA-256")
                        .nextControlFlow("catch ($T e)", NoSuchAlgorithmException.class)
                        .addStatement("throw new $T(e)", IllegalStateException.class)
                        .endControlFlow()
                        .build());
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is in every Java runtime", e);
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Containers
    // ------------------------------------------------------------------------------------------------

    private CodeBlock feature(Feature feature) throws StepError {
        this.feature = feature;
        List<Tag> tags = feature.tags();
        List<CodeBlock> children = new ArrayList<>();
        for (Scenario scenario : feature.scenarios()) {
            children.add(scenarioOrOutline(scenario, tags, feature.background(), null));
        }
        for (Rule rule : feature.rules()) {
            children.add(rule(rule, tags, feature.background()));
        }
        return container(Descriptor.Kind.FEATURE, feature.name(), "feature", feature.line(), feature.column(), tags,
                feature.tags(), ModelQueryTarget.of(feature), List.of(), OnChildFailure.CONTINUE, children);
    }

    private CodeBlock rule(Rule rule, List<Tag> featureTags, @Nullable Background featureBackground)
            throws StepError {
        List<Tag> tags = concat(featureTags, rule.tags());
        this.rule = rule;
        List<CodeBlock> children = new ArrayList<>();
        for (Scenario scenario : rule.scenarios()) {
            children.add(scenarioOrOutline(scenario, tags, featureBackground, rule.background()));
        }
        this.rule = null;
        return container(Descriptor.Kind.RULE, rule.name(), "rule", rule.line(), rule.column(), tags, rule.tags(),
                new RuleTarget(currentFeature(), rule, tags), List.of(), OnChildFailure.CONTINUE, children);
    }

    private CodeBlock scenarioOrOutline(Scenario scenario, List<Tag> enclosingTags,
                                        @Nullable Background featureBackground, @Nullable Background ruleBackground)
            throws StepError {
        if (!scenario.isOutline()) {
            return scenario(scenario, enclosingTags, featureBackground, ruleBackground);
        }
        List<Tag> outlineTags = concat(enclosingTags, scenario.tags());
        List<Scenario> rows = Outlines.expand(scenario);
        List<CodeBlock> tables = new ArrayList<>();
        int row = 0;
        for (Examples examples : scenario.examples()) {
            List<CodeBlock> scenarios = new ArrayList<>();
            for (int i = 0; i < examples.rows().size(); i++, row++) {
                scenarios.add(scenario(rows.get(row), enclosingTags, featureBackground, ruleBackground));
            }
            tables.add(container(Descriptor.Kind.EXAMPLES, examples.name(), null, examples.line(),
                    examples.column(), concat(outlineTags, examples.tags()), examples.tags(), null, List.of(),
                    OnChildFailure.CONTINUE, scenarios));
        }
        return container(Descriptor.Kind.OUTLINE, scenario.name(), null, scenario.line(), scenario.column(),
                outlineTags, scenario.tags(), null, List.of(), OnChildFailure.CONTINUE, tables);
    }

    /** A scenario, or a row of an outline, whose tags hold the outline's and the Examples'. */
    private CodeBlock scenario(Scenario scenario, List<Tag> enclosingTags, @Nullable Background featureBackground,
                               @Nullable Background ruleBackground) throws StepError {
        List<Tag> tags = concat(enclosingTags, scenario.tags());
        QueryTarget target = ModelQueryTarget.of(currentFeature(), rule, scenario);
        List<CodeBlock> children = new ArrayList<>();
        for (Background background : backgrounds(featureBackground, ruleBackground)) {
            steps(background.steps(), scenario, target, tags, children);
        }
        steps(scenario.steps(), scenario, target, tags, children);
        // an outline's row carries no tags of its own: the outline's and the Examples' constrain their nodes
        return container(Descriptor.Kind.SCENARIO, scenario.name(), "scenario", scenario.line(), scenario.column(),
                tags, scenario.origin() != null ? List.of() : scenario.tags(), target, policies(tags, scenario),
                OnChildFailure.STOP, children);
    }

    /**
     * The policies of a scenario: one per tag in effect whose {@code @Meta} annotation carries {@code @PolicyBy},
     * constructed with the tag, ordered by their {@code order}, then as the tags are. A tag that is not repeatable
     * counts once, as the node nearest the scenario writes it: a scenario's {@code @Retry} overrides its feature's.
     * A tag value written as a placeholder or expression is read when the policy runs, through the lifetime it runs in.
     */
    private List<CodeBlock> policies(List<Tag> tags, Scenario scenario) throws StepError {
        record Ordered(int order, CodeBlock code) {}

        // the tags run from the feature's to the scenario's: a later one of a non-repeatable type replaces an earlier
        Map<Object, Tag> inEffect = new LinkedHashMap<>();
        for (Tag tag : tags) {
            GlueReader.TagDeclaration declaration = constraints.declaration(tag);
            if (declaration == null || declaration.policy() == null) {
                continue;
            }
            Object key = declaration.type().repeatable() ? new Object() : declaration;
            inEffect.remove(key);
            inEffect.put(key, tag);
        }
        List<Ordered> policies = new ArrayList<>();
        for (Tag tag : inEffect.values()) {
            GlueReader.TagDeclaration declaration = Objects.requireNonNull(constraints.declaration(tag));
            GlueReader.Policy policy = Objects.requireNonNull(declaration.policy());
            boolean[] dynamic = {false};
            CodeBlock instance;
            try {
                instance = implementations.instance(declaration.element(), declaration.type(),
                        policyValues(declaration.type(), tag), (raw, memberType) -> {
                            dynamic[0] = true;
                            return tagValue(raw, memberType);
                        });
            } catch (MetaTagException | IllegalArgumentException e) {
                throw new StepError(path + ":" + (tag.line() > 0 ? tag.line() : scenario.line()) + ": "
                        + e.getMessage());
            }
            ClassName middleware = ClassName.get(policy.middleware());
            readsTagValues |= dynamic[0];
            policies.add(new Ordered(policy.order(), dynamic[0]
                    ? CodeBlock.of("execution -> new $T($L).execute(execution)", middleware, instance)
                    : CodeBlock.of("new $T($L)", middleware, instance)));
        }
        policies.sort(Comparator.comparingInt(Ordered::order));
        return policies.stream().map(Ordered::code).toList();
    }

    /**
     * The values {@code tag} gives, as plain data, by attribute name; one written as a placeholder or expression stays
     * as written, to be read when the policy runs.
     */
    private static Map<String, Object> policyValues(TagType type, Tag tag) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (TagAttribute attribute : type.attributes()) {
            Object raw = tag.attributes().get(attribute.name());
            if (raw == null && type.attributes().size() == 1) {
                raw = tag.attributes().get("value");
            }
            if (raw == null) {
                continue;
            }
            try {
                values.put(attribute.name(), policyValue(raw, attribute.type()));
            } catch (MetaTagException e) {
                throw e;
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("@" + type.name() + "'s '" + attribute.name() + "' cannot be "
                        + raw + ": " + e.getMessage(), e);
            }
        }
        return values;
    }

    private static Object policyValue(Object raw, AttributeType attributeType) {
        if (raw instanceof String text && !ValueSyntax.DEFAULT.find(text).isEmpty()) {
            return text;
        }
        if (attributeType.array()) {
            List<?> items = raw instanceof List<?> list ? list : List.of(raw);
            AttributeType elementType = new AttributeType(attributeType.kind(), false, attributeType.name(),
                    attributeType.constants(), attributeType.nested());
            List<Object> mapped = new ArrayList<>(items.size());
            for (Object item : items) {
                mapped.add(policyValue(Objects.requireNonNull(item, "an array holds no null"), elementType));
            }
            return List.copyOf(mapped);
        }
        if (attributeType.kind() == AttributeType.Kind.TAG && raw instanceof Map<?, ?> map) {
            TagType nested = Objects.requireNonNull(attributeType.nested(), "a TAG type has its tag type");
            Map<String, Object> attrs = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("expected String attribute name in @" + nested.name()
                            + " object");
                }
                Object item = entry.getValue();
                if (item == null) {
                    throw new IllegalArgumentException("attribute '" + key + "' of @" + nested.name()
                            + " cannot be null");
                }
                attrs.put(key, item);
            }
            Tag nestedTag = new Tag(nested.name(), attrs);
            List<String> unknown = TagValues.unknownAttributes(nested, nestedTag);
            if (!unknown.isEmpty()) {
                throw new MetaTagException("Meta tag @" + nested.name() + " has no attribute"
                        + (unknown.size() > 1 ? "s " : " ") + String.join(", ", unknown));
            }
            return policyValues(nested, nestedTag);
        }
        return TagValues.plain(raw, attributeType);
    }

    /** A tag value written as a placeholder or expression, read when the policy runs, as {@code type}. */
    private static CodeBlock tagValue(String raw, TypeMirror type) {
        CodeBlock value = CodeBlock.of("tagValue(execution, $S)", raw);
        return switch (type.getKind()) {
            case BOOLEAN -> CodeBlock.of("Boolean.parseBoolean(String.valueOf($L))", value);
            case CHAR -> CodeBlock.of("tagChar($L)", value);
            case BYTE -> CodeBlock.of("number($L).byteValue()", value);
            case SHORT -> CodeBlock.of("number($L).shortValue()", value);
            case INT -> CodeBlock.of("number($L).intValue()", value);
            case LONG -> CodeBlock.of("number($L).longValue()", value);
            case FLOAT -> CodeBlock.of("number($L).floatValue()", value);
            case DOUBLE -> CodeBlock.of("number($L).doubleValue()", value);
            default -> {
                TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
                yield element.getKind() == ElementKind.ENUM
                        ? CodeBlock.of("tagEnum($T.class, $L)", ClassName.get(element), value)
                        : CodeBlock.of("String.valueOf($L)", value);
            }
        };
    }

    private static List<Background> backgrounds(@Nullable Background feature, @Nullable Background rule) {
        List<Background> backgrounds = new ArrayList<>(2);
        if (feature != null) {
            backgrounds.add(feature);
        }
        if (rule != null) {
            backgrounds.add(rule);
        }
        return backgrounds;
    }

    /**
     * A container node.
     *
     * @param tags    its effective tags
     * @param ownTags the tags written on it, which give its constraints
     * @param target  what its arounds' filters are evaluated against, when it opens a scope
     */
    private CodeBlock container(Descriptor.Kind kind, String name, @Nullable String scope, int line, int column,
                                List<Tag> tags, List<Tag> ownTags, @Nullable QueryTarget target,
                                List<CodeBlock> policies, OnChildFailure onChildFailure, List<CodeBlock> children)
            throws StepError {
        List<CodeBlock> constraintCode = new ArrayList<>();
        try {
            for (Constraint constraint : constraints.of(ownTags)) {
                constraintCode.add(switch (constraint) {
                    case Lock lock -> CodeBlock.of("new $T($S, $T.Access.$L)", Lock.class, lock.resource(),
                            Lock.class, lock.access().name());
                    case Permit permit -> CodeBlock.of("new $T($S, $L)", Permit.class, permit.pool(), permit.size());
                });
            }
        } catch (IllegalArgumentException e) {
            throw new StepError(path + ":" + line + ": " + e.getMessage());
        }
        List<CodeBlock> aroundCode = new ArrayList<>();
        if (scope != null && target != null) {
            List<GlueReader.GlueAround> wrapping = new ArrayList<>();
            for (GlueReader.GlueAround around : arounds) {
                QueryExpression filter = around.filter();
                if (around.scope().equals(scope) && (filter == null || filter.matches(target))) {
                    wrapping.add(around);
                }
            }
            wrapping.sort(Comparator.comparingInt(GlueReader.GlueAround::order));
            for (GlueReader.GlueAround around : wrapping) {
                if (!around.isStatic()) {
                    glue.add(around.owner());
                }
                aroundCode.add(CodeBlock.of("execution -> $T.$N(execution)", BridgeWriter.bridgeName(around.owner()),
                        around.bridgeMethod()));
            }
        }
        String method = "node" + methods++;
        type.addMethod(MethodSpec.methodBuilder(method)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(CONTAINER)
                .addStatement("return new $T($L, 1, $T.$L, $T.<$T>of($L), $T.<$T>of($L), $T.<$T>of($L), $T.of($L))",
                        CONTAINER, descriptor(uniqueId(path + ":" + line), kind, name, scope, line, column, tags),
                        ON_CHILD_FAILURE, onChildFailure.name(), LIST, Middleware.class,
                        CodeBlock.join(policies, ", "), LIST, Middleware.class, CodeBlock.join(aroundCode, ", "), LIST,
                        Constraint.class, CodeBlock.join(constraintCode, ", "), LIST, CodeBlock.join(children, ", "))
                .build());
        return CodeBlock.of("$N()", method);
    }

    private Feature currentFeature() {
        return Objects.requireNonNull(feature, "a node outside a feature");
    }

    /** A rule, as filters see it: its feature, itself, and their tags. */
    private record RuleTarget(Feature feature, Rule evaluated, List<Tag> tags) implements QueryTarget {

        @Override
        public Optional<Rule> rule() {
            return Optional.of(evaluated);
        }

        @Override
        public Optional<Scenario> scenario() {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Steps
    // ------------------------------------------------------------------------------------------------

    /** Adds the leaves of {@code stepNodes}, run in {@code scenario}, their keywords continuing as Gherkin says. */
    private void steps(List<StepNode> stepNodes, Scenario scenario, QueryTarget target, List<Tag> tags,
                       List<CodeBlock> leaves) throws StepError {
        StepKeyword effective = null;
        for (StepNode step : stepNodes) {
            StepKeyword keyword = step.keyword();
            if (keyword == StepKeyword.GIVEN || keyword == StepKeyword.WHEN || keyword == StepKeyword.THEN) {
                effective = keyword;
            }
            StepKeyword passed = keyword == StepKeyword.AND || keyword == StepKeyword.BUT ? effective
                    : keyword == StepKeyword.STAR ? null : keyword;
            leaves.add(leaf(step, passed, scenario, target, tags));
        }
    }

    private CodeBlock leaf(StepNode step, @Nullable StepKeyword keyword, Scenario scenario, QueryTarget target,
                           List<Tag> tags) throws StepError {
        String keywordText = step.rawKeyword() != null ? step.rawKeyword().strip() : step.keyword().getValue();
        String name = keywordText + " " + step.text();
        StepMatcher.Match match = match(step, keyword, target);
        CodeBlock action;
        if (match == null) {
            action = CodeBlock.of("lifetime -> {\n$>throw new $T($S);\n$<}", PendingException.class,
                    "No step definition matches '" + step.text() + "'");
        } else {
            GlueReader.GlueStep glueStep = Objects.requireNonNull(steps.get(match.stepType().id()),
                    match.stepType().id());
            if (!glueStep.isStatic()) {
                glue.add(glueStep.owner());
            }
            for (GlueReader.Converter converter : glueStep.converters()) {
                if (!converter.isStatic()) {
                    glue.add(converter.owner());
                }
            }
            List<CodeBlock> arguments = new ArrayList<>();
            arguments.add(CodeBlock.of("lifetime"));
            for (StepMatcher.Argument argument : match.arguments()) {
                String value = argument.valueIn(step.text());
                arguments.add(value == null ? CodeBlock.of("null") : resolved(value));
            }
            if (glueStep.block() != GlueReader.Block.NONE) {
                arguments.add(block(step, glueStep));
            }
            action = CodeBlock.of("lifetime -> $T.$N($L)", BridgeWriter.bridgeName(glueStep.owner()),
                    glueStep.bridgeMethod(), CodeBlock.join(arguments, ", "));
        }
        String method = "node" + methods++;
        String id = uniqueId(path + ":" + step.line() + "@" + scenario.line());
        type.addMethod(MethodSpec.methodBuilder(method)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(LEAF)
                .addStatement("return new $T($L, $T.of(), $T.of(), $T.of(), $L)", LEAF,
                        descriptor(id, Descriptor.Kind.STEP, name, null, step.line(), step.column(), tags), LIST,
                        LIST, LIST, action)
                .build());
        return CodeBlock.of("$N()", method);
    }

    /**
     * The step definition {@code step} runs: the one its text matches, else, of several, the one taking what follows
     * the step (a table, a DocString or nothing); {@code null} when none matches.
     */
    private StepMatcher.@Nullable Match match(StepNode step, @Nullable StepKeyword keyword, QueryTarget target)
            throws StepError {
        List<StepMatcher.Match> all = matcher.match(keyword, step.text(), 0);
        List<StepMatcher.Match> matches = all.stream()
                .filter(candidate -> {
                    QueryExpression filter = Objects.requireNonNull(steps.get(candidate.stepType().id())).filter();
                    return filter == null || filter.matches(target);
                })
                .toList();
        if (all.isEmpty() && unchecked) {
            warnings.add(path + ":" + step.line() + ": no step definition matches '" + step.text() + "'; it runs as "
                    + "pending");
        }
        if (matches.isEmpty() && !all.isEmpty()) {
            warnings.add(path + ":" + step.line() + ": step '" + step.text() + "' matches only step definitions "
                    + "whose @Where or tags leave out its scenario; it runs as pending");
        }
        if (matches.size() > 1) {
            StepType.Argument found = step.dataTable() != null ? StepType.Argument.DATA_TABLE
                    : step.docString() != null ? StepType.Argument.DOC_STRING : StepType.Argument.NONE;
            List<StepMatcher.Match> taking = matches.stream()
                    .filter(candidate -> candidate.stepType().argument() == found
                            || (candidate.stepType().argument() == StepType.Argument.ANY
                            && found != StepType.Argument.NONE))
                    .toList();
            if (taking.size() != 1) {
                throw new StepError(path + ":" + step.line() + ": step '" + step.text()
                        + "' matches more than one step definition: " + String.join(", ", matches.stream()
                        .map(candidate -> candidate.stepType().pattern()).toList()));
            }
            return taking.get(0);
        }
        return matches.isEmpty() ? null : matches.get(0);
    }

    /** The table or DocString {@code step} passes {@code glueStep}, which takes one. */
    private CodeBlock block(StepNode step, GlueReader.GlueStep glueStep) throws StepError {
        DataTable table = step.dataTable();
        DocString docString = step.docString();
        GlueReader.DocConversion conversion = glueStep.docString();
        if (table != null && glueStep.table() != null) {
            return table(table);
        }
        if (docString != null && conversion != null) {
            if (!conversion.converts(docString.contentType())) {
                throw new StepError(path + ":" + step.line() + ": step '" + step.text() + "' gives a DocString of "
                        + "type '" + Objects.requireNonNullElse(docString.contentType(), "") + "', which no "
                        + "@DocStringType of its definition converts");
            }
            return docString(docString);
        }
        throw new StepError(path + ":" + step.line() + ": step '" + step.text() + "' needs "
                + (glueStep.block() == GlueReader.Block.DATA_TABLE ? "a table"
                : glueStep.block() == GlueReader.Block.DOC_STRING ? "a DocString" : "a table or a DocString"));
    }

    private static CodeBlock resolved(String raw) {
        return CodeBlock.of("resolved(lifetime, $S)", raw);
    }

    private static CodeBlock table(DataTable table) {
        List<CodeBlock> rows = new ArrayList<>();
        for (List<String> row : table.rows()) {
            rows.add(CodeBlock.of("$T.of($L)", List.class,
                    CodeBlock.join(row.stream().map(SpecificationWriter::resolved).toList(), ", ")));
        }
        return CodeBlock.of("$T.of($T.of($L))", DataTable.class, List.class, CodeBlock.join(rows, ", "));
    }

    private static CodeBlock docString(DocString docString) {
        return CodeBlock.of("new $T($S, $L, $S)", DocString.class, docString.contentType(),
                resolved(docString.content()), docString.delimiter());
    }

    // ------------------------------------------------------------------------------------------------
    // Descriptors and tags
    // ------------------------------------------------------------------------------------------------

    private static CodeBlock descriptor(String id, Descriptor.Kind kind, String name, @Nullable String scope,
                                        int line, int column, List<Tag> tags) {
        CodeBlock location = line > 0 ? CodeBlock.of("new $T($L, $L)", LOCATION, line, Math.max(column, 0))
                : CodeBlock.of("$T.UNKNOWN", LOCATION);
        return CodeBlock.of("new $T($S, $T.$L, $S, $S, SOURCE, $L, $T.of($L))", DESCRIPTOR, id, KIND, kind.name(), name,
                scope, location, LIST, CodeBlock.join(tags.stream().map(SpecificationWriter::tag).toList(), ", "));
    }

    private static CodeBlock tag(Tag tag) {
        return CodeBlock.of("new $T($S, $L, $L, $L)", TAG, tag.name(), map(tag.attributes()), tag.line(),
                tag.column());
    }

    private static CodeBlock map(Map<String, Object> map) {
        if (map.isEmpty()) {
            return CodeBlock.of("$T.of()", MAP);
        }
        List<CodeBlock> entries = new ArrayList<>();
        map.forEach((key, value) -> entries.add(CodeBlock.of("$T.entry($S, $L)", MAP, key, literal(value))));
        return CodeBlock.of("$T.<$T, $T>ofEntries($L)", MAP, String.class, Object.class,
                CodeBlock.join(entries, ", "));
    }

    /** A tag value as a Java expression: text, a word, a number, a boolean, a list or a map of them. */
    private static CodeBlock literal(Object value) {
        return switch (value) {
            case String text -> CodeBlock.of("$S", text);
            case Word word -> CodeBlock.of("new $T($S)", Word.class, word.text());
            case Boolean bool -> CodeBlock.of("$L", bool);
            case Integer number -> CodeBlock.of("$L", number);
            case Long number -> CodeBlock.of("$LL", number);
            case BigInteger number -> CodeBlock.of("new $T($S)", BigInteger.class, number.toString());
            case BigDecimal number -> CodeBlock.of("new $T($S)", BigDecimal.class, number.toString());
            case List<?> list -> CodeBlock.of("$T.<$T>of($L)", LIST, Object.class,
                    CodeBlock.join(list.stream().map(SpecificationWriter::literal).toList(), ", "));
            case Map<?, ?> map -> {
                List<CodeBlock> entries = new ArrayList<>();
                map.forEach((key, item) -> entries.add(CodeBlock.of("$T.entry($S, $L)", MAP, String.valueOf(key),
                        literal(item))));
                yield entries.isEmpty() ? CodeBlock.of("$T.of()", MAP)
                        : CodeBlock.of("$T.<$T, $T>ofEntries($L)", MAP, String.class, Object.class,
                        CodeBlock.join(entries, ", "));
            }
            default -> throw new IllegalArgumentException("a tag value PickleFlow cannot write: " + value
                    + " (" + value.getClass().getName() + ")");
        };
    }

    private String uniqueId(String base) {
        int seen = idCounts.getOrDefault(base, 0) + 1;
        idCounts.put(base, seen);
        return seen == 1 ? base : base + "#" + seen;
    }

    private static List<Tag> concat(List<Tag> first, List<Tag> second) {
        List<Tag> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
