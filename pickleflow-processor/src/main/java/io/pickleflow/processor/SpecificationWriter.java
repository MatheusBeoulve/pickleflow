package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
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
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
     * @param bridged the glue classes whose bridges its steps call, the converters' included
     */
    record Written(JavaFile file, Set<TypeElement> glue, Set<TypeElement> bridged) {}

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
    private final TypeSpec.Builder type;
    private final Set<TypeElement> glue = new LinkedHashSet<>();
    private final Set<TypeElement> bridged = new LinkedHashSet<>();
    private int methods;

    private SpecificationWriter(String path, ClassName name, StepMatcher matcher,
                                Map<String, GlueReader.GlueStep> steps) {
        this.path = path;
        this.matcher = matcher;
        this.steps = steps;
        this.type = TypeSpec.classBuilder(name)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(ExecutableSpecification.class);
    }

    /**
     * @param path     the feature file's resource path, such as {@code features/checkout.feature}
     * @param uri      where it was read
     * @param name     the specification's class
     * @param features its features
     * @param matcher  matches its steps to the step definitions
     * @param steps    the step definitions, by {@link StepType#id()}
     * @return the specification, and the glue classes its steps run on
     * @throws StepError if a step, an outline's row included, cannot run as written
     */
    static Written write(String path, URI uri, ClassName name, List<Feature> features, StepMatcher matcher,
                         Map<String, GlueReader.GlueStep> steps) throws StepError {
        SpecificationWriter writer = new SpecificationWriter(path, name, matcher, steps);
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
                        .addStatement("return $T.of($L)", LIST, CodeBlock.join(roots, ", "))
                        .build());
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
        JavaFile file = JavaFile.builder(name.packageName(), type.build())
                .addFileComment("Generated by PickleFlow from $L; do not edit.", path)
                .skipJavaLangImports(true)
                .build();
        return new Written(file, glue, bridged);
    }

    // ------------------------------------------------------------------------------------------------
    // Containers
    // ------------------------------------------------------------------------------------------------

    private CodeBlock feature(Feature feature) throws StepError {
        List<Tag> tags = feature.tags();
        List<CodeBlock> children = new ArrayList<>();
        for (Scenario scenario : feature.scenarios()) {
            children.add(scenarioOrOutline(scenario, tags, feature.background(), null));
        }
        for (Rule rule : feature.rules()) {
            children.add(rule(rule, tags, feature.background()));
        }
        return container(Descriptor.Kind.FEATURE, feature.name(), "feature", feature.line(), feature.column(), tags,
                OnChildFailure.CONTINUE, children);
    }

    private CodeBlock rule(Rule rule, List<Tag> featureTags, @Nullable Background featureBackground)
            throws StepError {
        List<Tag> tags = concat(featureTags, rule.tags());
        List<CodeBlock> children = new ArrayList<>();
        for (Scenario scenario : rule.scenarios()) {
            children.add(scenarioOrOutline(scenario, tags, featureBackground, rule.background()));
        }
        return container(Descriptor.Kind.RULE, rule.name(), "rule", rule.line(), rule.column(), tags,
                OnChildFailure.CONTINUE, children);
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
                    examples.column(), concat(outlineTags, examples.tags()), OnChildFailure.CONTINUE, scenarios));
        }
        return container(Descriptor.Kind.OUTLINE, scenario.name(), null, scenario.line(), scenario.column(),
                outlineTags, OnChildFailure.CONTINUE, tables);
    }

    /** A scenario, or a row of an outline, whose tags hold the outline's and the Examples'. */
    private CodeBlock scenario(Scenario scenario, List<Tag> enclosingTags, @Nullable Background featureBackground,
                               @Nullable Background ruleBackground) throws StepError {
        List<Tag> tags = concat(enclosingTags, scenario.tags());
        List<CodeBlock> children = new ArrayList<>();
        for (Background background : backgrounds(featureBackground, ruleBackground)) {
            steps(background.steps(), scenario, tags, children);
        }
        steps(scenario.steps(), scenario, tags, children);
        return container(Descriptor.Kind.SCENARIO, scenario.name(), "scenario", scenario.line(), scenario.column(),
                tags, OnChildFailure.STOP, children);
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

    private CodeBlock container(Descriptor.Kind kind, String name, @Nullable String scope, int line, int column,
                                List<Tag> tags, OnChildFailure onChildFailure, List<CodeBlock> children) {
        String method = "node" + methods++;
        type.addMethod(MethodSpec.methodBuilder(method)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(CONTAINER)
                .addStatement("return new $T($L, 1, $T.$L, $T.of(), $T.of(), $T.of(), $T.of($L))", CONTAINER,
                        descriptor(path + ":" + line, kind, name, scope, line, column, tags), ON_CHILD_FAILURE,
                        onChildFailure.name(), LIST, LIST, LIST, LIST, CodeBlock.join(children, ", "))
                .build());
        return CodeBlock.of("$N()", method);
    }

    // ------------------------------------------------------------------------------------------------
    // Steps
    // ------------------------------------------------------------------------------------------------

    /** Adds the leaves of {@code stepNodes}, run in {@code scenario}, their keywords continuing as Gherkin says. */
    private void steps(List<StepNode> stepNodes, Scenario scenario, List<Tag> tags, List<CodeBlock> leaves)
            throws StepError {
        StepKeyword effective = null;
        for (StepNode step : stepNodes) {
            StepKeyword keyword = step.keyword();
            if (keyword == StepKeyword.GIVEN || keyword == StepKeyword.WHEN || keyword == StepKeyword.THEN) {
                effective = keyword;
            }
            StepKeyword passed = keyword == StepKeyword.AND || keyword == StepKeyword.BUT ? effective
                    : keyword == StepKeyword.STAR ? null : keyword;
            leaves.add(leaf(step, passed, scenario, tags));
        }
    }

    private CodeBlock leaf(StepNode step, @Nullable StepKeyword keyword, Scenario scenario, List<Tag> tags)
            throws StepError {
        String keywordText = step.rawKeyword() != null ? step.rawKeyword().strip() : step.keyword().getValue();
        String name = keywordText + " " + step.text();
        StepMatcher.Match match = match(step, keyword);
        CodeBlock action;
        if (match == null) {
            action = CodeBlock.of("lifetime -> {\n$>throw new $T($S);\n$<}", PendingException.class,
                    "No step definition matches '" + step.text() + "'");
        } else {
            GlueReader.GlueStep glueStep = Objects.requireNonNull(steps.get(match.stepType().id()),
                    match.stepType().id());
            bridged.add(glueStep.owner());
            if (!glueStep.isStatic()) {
                glue.add(glueStep.owner());
            }
            for (GlueReader.Converter converter : glueStep.converters()) {
                bridged.add(converter.owner());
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
        String id = path + ":" + step.line() + "@" + scenario.line();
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
    private StepMatcher.@Nullable Match match(StepNode step, @Nullable StepKeyword keyword) throws StepError {
        List<StepMatcher.Match> matches = matcher.match(keyword, step.text(), 0);
        if (matches.size() > 1) {
            StepType.Argument found = step.dataTable() != null ? StepType.Argument.DATA_TABLE
                    : step.docString() != null ? StepType.Argument.DOC_STRING : StepType.Argument.NONE;
            List<StepMatcher.Match> taking = matches.stream()
                    .filter(candidate -> candidate.stepType().argument() == found)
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

    /** A tag value as a Java expression: text, a number, a boolean, a list or a map of them. */
    private static CodeBlock literal(Object value) {
        return switch (value) {
            case String text -> CodeBlock.of("$S", text);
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

    private static List<Tag> concat(List<Tag> first, List<Tag> second) {
        List<Tag> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
