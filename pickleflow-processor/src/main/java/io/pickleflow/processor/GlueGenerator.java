package io.pickleflow.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.processor.ProcessorModel.AroundDecl;
import io.pickleflow.processor.ProcessorModel.DataTableConverterDecl;
import io.pickleflow.processor.ProcessorModel.DocStringConverterDecl;
import io.pickleflow.processor.ProcessorModel.GlueClassDecl;
import io.pickleflow.processor.ProcessorModel.GroupConfig;
import io.pickleflow.processor.ProcessorModel.MetaTagDecl;
import io.pickleflow.processor.ProcessorModel.OnEventDecl;
import io.pickleflow.processor.ProcessorModel.ParamDecl;
import io.pickleflow.processor.ProcessorModel.ParamKind;
import io.pickleflow.processor.ProcessorModel.ParameterConverterDecl;
import io.pickleflow.processor.ProcessorModel.StepDecl;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.ScopeTarget;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Generates one thin zero-reflection {@code $<Owner>_Glue$} {@link GlueProvider} per owning glue class,
 * {@code @Meta @Group} annotation, or standalone class-based {@code @ParameterType} converter using Palantir JavaPoet.
 */
final class GlueGenerator {

    record GeneratedGlue(String qualifiedName, JavaFile javaFile) {}

    private static final class OwnerUnit {
        final ClassName ownerClass;
        boolean isGlueClass;
        @Nullable GlueClassDecl glueDecl;
        final Set<Element> originatingElements = new LinkedHashSet<>();
        final List<ParameterConverterDecl> paramConverters = new ArrayList<>();
        final List<MetaTagDecl> groupTags = new ArrayList<>();
        final List<AroundDecl> arounds = new ArrayList<>();
        final List<StepDecl> steps = new ArrayList<>();
        final List<OnEventDecl> onEvents = new ArrayList<>();

        OwnerUnit(ClassName ownerClass) {
            this.ownerClass = ownerClass;
        }

        void addOrigin(@Nullable Element element) {
            if (element != null) {
                originatingElements.add(element);
            }
        }

        String simpleGeneratedName() {
            return generatedGlueClass(ownerClass).simpleName();
        }

        String qualifiedGeneratedName() {
            String pkg = ownerClass.packageName();
            String simple = simpleGeneratedName();
            return pkg.isEmpty() ? simple : pkg + "." + simple;
        }
    }

    private record Constants(
            Map<String, String> tagConstants,
            Map<String, String> paramConverterConstants,
            Map<String, String> tableConverterConstants,
            Map<String, String> docConverterConstants,
            Set<String> createdGlue,
            Set<Helper> usedHelpers,
            Map<String, String> whereConstants) {}

    /** The private {@code instance} helpers a generated class emits, only once its code calls them. */
    private enum Helper {
        /** {@code instance(objects, type)}: gets {@code type}, registering the class itself when absent. */
        REGISTER_CLASS,
        /** {@code instance(objects, type, factory)}: gets {@code type}, registering {@code factory} when absent. */
        REGISTER_FACTORY
    }

    private GlueGenerator() {}

    static List<GeneratedGlue> generateAll(
            ModelExtractor model,
            boolean emitGenerated) {
        Map<String, OwnerUnit> units = partitionByOwner(model);
        List<GeneratedGlue> generated = new ArrayList<>(units.size());
        for (OwnerUnit unit : units.values()) {
            boolean needsDi = needsDiRegistration(unit, model);
            if (!needsDi
                    && unit.paramConverters.isEmpty()
                    && unit.groupTags.isEmpty()
                    && unit.arounds.isEmpty()
                    && unit.steps.isEmpty()
                    && unit.onEvents.isEmpty()) {
                continue;
            }
            generated.add(new GeneratedGlue(
                    unit.qualifiedGeneratedName(),
                    generateUnit(unit, model, needsDi, emitGenerated)));
        }
        return List.copyOf(generated);
    }

    private static Map<String, OwnerUnit> partitionByOwner(ModelExtractor model) {
        Map<String, OwnerUnit> units = new LinkedHashMap<>();

        for (GlueClassDecl glue : model.glueClasses().values()) {
            OwnerUnit unit = units.computeIfAbsent(
                    glue.className().canonicalName(),
                    k -> new OwnerUnit(glue.className()));
            unit.isGlueClass = true;
            unit.glueDecl = glue;
            unit.addOrigin(glue.originatingElement());
        }

        for (MetaTagDecl meta : model.metaTags().values()) {
            if (meta.groupConfig() == null || !meta.fromCurrentCompilation()) {
                continue;
            }
            OwnerUnit unit = units.computeIfAbsent(
                    meta.qualifiedName(),
                    k -> new OwnerUnit(meta.annotationClass()));
            unit.groupTags.add(meta);
            unit.addOrigin(meta.originatingElement());
        }

        for (ParameterConverterDecl conv : model.paramConverters().values()) {
            OwnerUnit unit = units.computeIfAbsent(
                    conv.ownerClass().canonicalName(),
                    k -> new OwnerUnit(conv.ownerClass()));
            unit.paramConverters.add(conv);
            unit.addOrigin(conv.originatingElement());
        }

        for (AroundDecl mw : model.arounds()) {
            OwnerUnit unit = units.computeIfAbsent(
                    mw.ownerClass().canonicalName(),
                    k -> new OwnerUnit(mw.ownerClass()));
            unit.arounds.add(mw);
            unit.addOrigin(model.originatingElement(mw.ownerClass()));
        }

        for (StepDecl step : model.steps()) {
            OwnerUnit unit = units.computeIfAbsent(
                    step.ownerClass().canonicalName(),
                    k -> new OwnerUnit(step.ownerClass()));
            unit.steps.add(step);
            unit.addOrigin(model.originatingElement(step.ownerClass()));
        }

        for (OnEventDecl listener : model.onEvents()) {
            OwnerUnit unit = units.computeIfAbsent(
                    listener.ownerClass().canonicalName(),
                    k -> new OwnerUnit(listener.ownerClass()));
            unit.onEvents.add(listener);
            unit.addOrigin(model.originatingElement(listener.ownerClass()));
        }

        return units;
    }

    private static boolean needsDiRegistration(OwnerUnit unit, ModelExtractor model) {
        if (!unit.isGlueClass) {
            return false;
        }
        boolean hasMembers = !unit.arounds.isEmpty()
                || !unit.steps.isEmpty()
                || !unit.onEvents.isEmpty()
                || !unit.paramConverters.isEmpty()
                || hasTableOrDocConverter(unit.ownerClass, model, false);
        if (!hasMembers) {
            return true;
        }
        return !unit.arounds.isEmpty()
                || unit.steps.stream().anyMatch(s -> !s.isStatic())
                || unit.onEvents.stream().anyMatch(e -> !e.isStatic())
                || unit.paramConverters.stream().anyMatch(c -> !c.isStatic())
                || hasTableOrDocConverter(unit.ownerClass, model, true);
    }

    private static boolean hasTableOrDocConverter(
            ClassName ownerClass,
            ModelExtractor model,
            boolean nonStaticOnly) {
        for (DataTableConverterDecl conv : model.dataTableConverters()) {
            if (conv.ownerClass().equals(ownerClass) && (!nonStaticOnly || !conv.isStatic())) {
                return true;
            }
        }
        for (DocStringConverterDecl conv : model.docStringConverters()) {
            if (conv.ownerClass().equals(ownerClass) && (!nonStaticOnly || !conv.isStatic())) {
                return true;
            }
        }
        return false;
    }

    private static JavaFile generateUnit(
            OwnerUnit unit,
            ModelExtractor model,
            boolean needsDi,
            boolean emitGenerated) {
        Constants constants = analyzeConstants(unit, model);

        TypeSpec.Builder typeBuilder = TypeSpec.classBuilder(unit.simpleGeneratedName())
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(GlueProvider.class);
        AnnotationSpec generatedAnnotation = PickleFlowProcessor.generatedAnnotation(
                emitGenerated, unit.ownerClass.canonicalName());
        if (generatedAnnotation != null) {
            typeBuilder.addAnnotation(generatedAnnotation);
        }
        for (Element origin : unit.originatingElements) {
            typeBuilder.addOriginatingElement(origin);
        }

        emitConstants(typeBuilder, model, constants);
        CodeBlock definition = buildDefinitionInitializer(unit, model, constants);
        MethodSpec wire = buildWireMethod(unit, model, constants, needsDi);
        MethodSpec subscribe = buildSubscribeMethod(unit, constants);
        for (var entry : constants.whereConstants().entrySet()) {
            typeBuilder.addField(FieldSpec.builder(QueryExpression.class, entry.getValue(),
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("$T.parse($S)", Queries.class, entry.getKey())
                    .build());
        }
        typeBuilder.addField(FieldSpec.builder(GlueDefinition.class, "DEFINITION",
                        Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                .initializer(definition)
                .build());

        typeBuilder.addMethod(buildDefinitionMethod());
        typeBuilder.addMethod(wire);
        typeBuilder.addMethod(subscribe);
        @Nullable List<ClassName> factoryParams = unit.glueDecl != null ? unit.glueDecl.factoryParamTypes() : null;
        if (unit.isGlueClass && factoryParams != null) {
            typeBuilder.addMethod(buildCreateMethod(unit.ownerClass, factoryParams, constants));
        }
        for (Helper helper : constants.usedHelpers()) {
            typeBuilder.addMethod(buildInstanceHelper(helper));
        }

        return JavaFile.builder(unit.ownerClass.packageName(), typeBuilder.build())
                .indent("    ")
                .skipJavaLangImports(true)
                .build();
    }

    private static Constants analyzeConstants(OwnerUnit unit, ModelExtractor model) {
        Map<String, String> tagConstants = new LinkedHashMap<>();
        Map<String, String> paramConverterConstants = new LinkedHashMap<>();
        Map<String, String> tableConverterConstants = new LinkedHashMap<>();
        Map<String, String> docConverterConstants = new LinkedHashMap<>();
        Set<String> usedConstNames = new HashSet<>();

        for (StepDecl step : unit.steps) {
            for (ParamDecl param : step.params()) {
                switch (param.kind()) {
                    case META_TAG -> {
                        if (param.metaTagQualifiedName() != null) {
                            registerTagConstant(param.metaTagQualifiedName(), model, tagConstants, usedConstNames);
                        }
                    }
                    case DATA_TABLE -> {
                        if (!DataTable.class.getName().equals(param.typeQualifiedName())) {
                            DataTableConverterDecl conv = model.findDataTableConverter(param.typeKey());
                            if (conv != null && conv.isClass()) {
                                registerConverterClassConstant(
                                        conv.ownerClass(), "_TABLE_CONVERTER", tableConverterConstants, usedConstNames);
                            }
                        }
                    }
                    case DOC_STRING -> {
                        if (!DocString.class.getName().equals(param.typeQualifiedName())) {
                            for (DocStringConverterDecl conv : model.findDocStringConverters(param.typeKey())) {
                                if (conv.isClass()) {
                                    registerConverterClassConstant(
                                            conv.ownerClass(), "_DOC_CONVERTER", docConverterConstants, usedConstNames);
                                }
                            }
                        }
                    }
                    case CAPTURE -> {
                        String pType = param.captureParamType();
                        if (pType != null && !pType.isEmpty()) {
                            ParameterConverterDecl conv = model.findParameterConverter(pType);
                            if (conv != null
                                    && conv.isClass()
                                    && ModelExtractor.typesCompatible(conv.targetTypeKey(), param.typeKey())) {
                                registerParamConverterConstant(conv, paramConverterConstants, usedConstNames);
                            }
                        }
                    }
                    default -> {}
                }
            }
        }

        for (AroundDecl mw : unit.arounds) {
            if (mw.scope() == Around.Scope.SUITE) {
                continue;
            }
            for (ParamDecl param : mw.params()) {
                if (param.kind() == ParamKind.META_TAG && param.metaTagQualifiedName() != null) {
                    registerTagConstant(param.metaTagQualifiedName(), model, tagConstants, usedConstNames);
                }
            }
        }

        Set<String> createdGlue = new HashSet<>();
        for (GlueClassDecl glue : model.glueClasses().values()) {
            if (glue.factoryParamTypes() != null) {
                createdGlue.add(glue.className().canonicalName());
            }
        }
        return new Constants(
                Map.copyOf(tagConstants),
                Map.copyOf(paramConverterConstants),
                Map.copyOf(tableConverterConstants),
                Map.copyOf(docConverterConstants),
                createdGlue.isEmpty() ? Set.of() : Set.copyOf(createdGlue),
                EnumSet.noneOf(Helper.class),
                new LinkedHashMap<>());
    }

    private static void registerTagConstant(
            String metaQualifiedName,
            ModelExtractor model,
            Map<String, String> tagConstants,
            Set<String> usedConstNames) {
        if (tagConstants.containsKey(metaQualifiedName)) {
            return;
        }
        MetaTagDecl meta = model.metaTags().get(metaQualifiedName);
        String simpleBase = meta != null ? meta.simpleName() : metaQualifiedName;
        String preferred = sanitizeIdentifier(simpleBase).toUpperCase(Locale.ROOT) + "_TAG";
        String candidate = preferred;
        if (usedConstNames.contains(candidate)) {
            candidate = sanitizeIdentifier(metaQualifiedName).toUpperCase(Locale.ROOT) + "_TAG";
        }
        int suffix = 2;
        while (!usedConstNames.add(candidate)) {
            candidate = preferred + "_" + suffix++;
        }
        tagConstants.put(metaQualifiedName, candidate);
    }

    private static void registerParamConverterConstant(
            ParameterConverterDecl conv,
            Map<String, String> paramConverterConstants,
            Set<String> usedConstNames) {
        if (paramConverterConstants.containsKey(conv.name())) {
            return;
        }
        String preferred = sanitizeIdentifier(conv.name()).toUpperCase(Locale.ROOT) + "_CONVERTER";
        String candidate = preferred;
        int suffix = 2;
        while (!usedConstNames.add(candidate)) {
            candidate = preferred + "_" + suffix++;
        }
        paramConverterConstants.put(conv.name(), candidate);
    }

    private static void registerConverterClassConstant(
            ClassName ownerClass,
            String roleSuffix,
            Map<String, String> converterConstants,
            Set<String> usedConstNames) {
        String key = ownerClass.canonicalName();
        if (converterConstants.containsKey(key)) {
            return;
        }
        String preferred = sanitizeIdentifier(ownerClass.simpleName()).toUpperCase(Locale.ROOT) + roleSuffix;
        String candidate = preferred;
        int suffix = 2;
        while (!usedConstNames.add(candidate)) {
            candidate = preferred + "_" + suffix++;
        }
        converterConstants.put(key, candidate);
    }

    private static void emitConstants(
            TypeSpec.Builder typeBuilder,
            ModelExtractor model,
            Constants constants) {
        for (var entry : constants.tagConstants().entrySet()) {
            MetaTagDecl meta = Objects.requireNonNull(model.metaTags().get(entry.getKey()));
            typeBuilder.addField(FieldSpec.builder(meta.converterClass(), entry.getValue(),
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", meta.converterClass())
                    .build());
        }
        for (var entry : constants.paramConverterConstants().entrySet()) {
            ParameterConverterDecl conv = Objects.requireNonNull(model.findParameterConverter(entry.getKey()));
            typeBuilder.addField(FieldSpec.builder(conv.ownerClass(), entry.getValue(),
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", conv.ownerClass())
                    .build());
        }
        for (var entry : constants.tableConverterConstants().entrySet()) {
            ClassName type = ClassName.bestGuess(entry.getKey());
            typeBuilder.addField(FieldSpec.builder(type, entry.getValue(),
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", type)
                    .build());
        }
        for (var entry : constants.docConverterConstants().entrySet()) {
            ClassName type = ClassName.bestGuess(entry.getKey());
            typeBuilder.addField(FieldSpec.builder(type, entry.getValue(),
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", type)
                    .build());
        }
    }

    /** {@code public static Owner create(ObjectFactory objects)}: the owner's constructor with resolved arguments. */
    private static MethodSpec buildCreateMethod(ClassName owner, List<ClassName> params, Constants constants) {
        List<CodeBlock> args = new ArrayList<>(params.size());
        for (ClassName param : params) {
            args.add(glueInstance(param, "objects", constants));
        }
        return MethodSpec.methodBuilder("create")
                .addJavadoc("Creates {@link $T}, resolving its constructor arguments from {@code objects}.\n", owner)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(owner)
                .addParameter(ObjectFactory.class, "objects")
                .addStatement("return new $T($L)", owner, CodeBlock.join(args, ", "))
                .build();
    }

    /** Resolves {@code type} from {@code objects}, through its generated factory when it has one. */
    private static CodeBlock glueInstance(ClassName type, String objects, Constants constants) {
        if (constants.createdGlue().contains(type.canonicalName())) {
            constants.usedHelpers().add(Helper.REGISTER_FACTORY);
            return CodeBlock.of("instance($L, $T.class, $T::create)", objects, type, generatedGlueClass(type));
        }
        constants.usedHelpers().add(Helper.REGISTER_CLASS);
        return CodeBlock.of("instance($L, $T.class)", objects, type);
    }

    /**
     * {@code private static <T> T instance(ObjectFactory objects, Class<T> type[, factory])}: the instance of
     * {@code type} visible from {@code objects}, registering the class (or its factory) in that scope when absent.
     */
    private static MethodSpec buildInstanceHelper(Helper helper) {
        TypeVariableName t = TypeVariableName.get("T");
        MethodSpec.Builder method = MethodSpec.methodBuilder("instance")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .addTypeVariable(t)
                .returns(t)
                .addParameter(ObjectFactory.class, "objects")
                .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class), t), "type");
        if (helper == Helper.REGISTER_FACTORY) {
            method.addParameter(ParameterizedTypeName.get(ClassName.get(Function.class),
                    WildcardTypeName.supertypeOf(ObjectFactory.class), WildcardTypeName.subtypeOf(t)), "factory");
        }
        method.addStatement("$T<$T> existing = objects.get(type)", Optional.class, t)
                .beginControlFlow("if (existing.isPresent())")
                .addStatement("return existing.get()")
                .endControlFlow();
        if (helper == Helper.REGISTER_FACTORY) {
            method.addStatement("objects.registerFactory(type, factory)");
        } else {
            method.addStatement("objects.register(type)");
        }
        return method.addStatement("return objects.get(type).orElseThrow(() -> new $T($S + type.getName() + $S))",
                        IllegalStateException.class, "ObjectFactory has no ", " after registering it")
                .build();
    }

    private static ClassName generatedGlueClass(ClassName owner) {
        return ClassName.get(owner.packageName(), "$" + String.join("_", owner.simpleNames()) + "_Glue$");
    }

    /** The {@link GlueDefinition} data: parameter types, group tags, and steps. */
    private static CodeBlock buildDefinitionInitializer(OwnerUnit unit, ModelExtractor model, Constants constants) {
        CodeBlock.Builder body = CodeBlock.builder();
        body.add("$T.builder()\n$>$>", GlueDefinition.class);
        emitParameterTypes(body, unit.paramConverters);
        emitGroupTags(body, unit.groupTags);
        emitSteps(body, unit.steps, model, constants);

        body.add(".build()$<$<");
        return body.build();
    }

    private static MethodSpec buildDefinitionMethod() {
        return MethodSpec.methodBuilder("definition")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(GlueDefinition.class)
                .addStatement("return DEFINITION")
                .build();
    }

    /**
     * {@code wire(scope, suite, target)}: registers the glue class in each scenario scope, then applies every
     * {@code @Around} method of {@code scope} that the node's group and {@code @Where} select, through the {@code Suite}
     * method of that scope.
     */
    private static MethodSpec buildWireMethod(
            OwnerUnit unit,
            ModelExtractor model,
            Constants constants,
            boolean needsDi) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("wire")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(Suite.class)
                .addParameter(Around.Scope.class, "scope")
                .addParameter(Suite.class, "suite")
                .addParameter(ScopeTarget.class, "target");
        if (!needsDi && unit.arounds.isEmpty()) {
            return method.addStatement("return suite").build();
        }
        method.addStatement("$T wired = suite", Suite.class);
        if (needsDi) {
            method.beginControlFlow("if (scope == $T.SCENARIO)", Around.Scope.class)
                    .addCode("wired = wired.around($T.MIN_VALUE + 1, (ctx, next) -> {\n$>", Integer.class);
            @Nullable List<ClassName> factoryParams = unit.glueDecl != null ? unit.glueDecl.factoryParamTypes() : null;
            if (factoryParams != null) {
                method.addStatement("ctx.objects().registerFactory($T.class, $T::create)",
                        unit.ownerClass, generatedGlueClass(unit.ownerClass));
            } else {
                method.addStatement("ctx.objects().register($T.class)", unit.ownerClass);
            }
            method.addStatement("next.proceed(ctx)")
                    .addCode("$<});\n")
                    .endControlFlow();
        }
        for (AroundDecl around : unit.arounds) {
            @Nullable MetaTagDecl bucketTag = resolveBucketMetaTag(around, model);
            @Nullable CodeBlock where = resolveAroundWhereCode(around, bucketTag, constants);
            CodeBlock.Builder condition = CodeBlock.builder()
                    .add("scope == $T.$L", Around.Scope.class, around.scope().name());
            if (bucketTag != null) {
                condition.add(" && target.inGroup($T.class)", bucketTag.annotationClass());
            }
            if (where != null) {
                condition.add(" && target.matches($L)", where);
            }
            method.beginControlFlow("if ($L)", condition.build())
                    .addStatement("wired = wired.$L($L, (ctx, next) -> $L)",
                            suiteMethod(around.scope()),
                            around.order(),
                            aroundCallExpr(around, model, constants, bucketTag))
                    .endControlFlow();
        }
        return method.addStatement("return wired").build();
    }

    /** The {@code Suite} method wrapping a node of {@code scope}. */
    private static String suiteMethod(Around.Scope scope) {
        return switch (scope) {
            case WORKER -> "aroundWorker";
            case STEP -> "aroundEach";
            case SUITE, FEATURE, GROUP, SCENARIO -> "around";
        };
    }

    /** {@code subscribe(events, objects)}: subscribes every {@code @OnEvent} method, its owner resolved once. */
    private static MethodSpec buildSubscribeMethod(OwnerUnit unit, Constants constants) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("subscribe")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .addParameter(EventSource.class, "events")
                .addParameter(ObjectFactory.class, "objects");
        if (unit.onEvents.stream().anyMatch(listener -> !listener.isStatic())) {
            method.addStatement("$T owner = $L", unit.ownerClass, glueInstance(unit.ownerClass, "objects", constants));
        }
        for (OnEventDecl listener : unit.onEvents) {
            List<CodeBlock> args = new ArrayList<>(listener.params().size());
            for (ParamDecl param : listener.params()) {
                switch (param.kind()) {
                    case EVENT -> args.add(CodeBlock.of("event"));
                    case OBJECT_FACTORY -> args.add(CodeBlock.of("objects"));
                    default -> throw new IllegalStateException(
                            "Unsupported @OnEvent parameter: " + param.typeQualifiedName());
                }
            }
            CodeBlock receiver = listener.isStatic() ? CodeBlock.of("$T", listener.ownerClass()) : CodeBlock.of("owner");
            method.addStatement("events.subscribe($T.class, $L, event -> $L.$L($L))",
                    listener.eventTypeClass(),
                    listener.order(),
                    receiver,
                    listener.methodName(),
                    CodeBlock.join(args, ", "));
        }
        return method.build();
    }

    private static void emitParameterTypes(CodeBlock.Builder body, List<ParameterConverterDecl> converters) {
        for (ParameterConverterDecl conv : converters) {
            List<CodeBlock> regexps = new ArrayList<>(conv.regexps().size());
            for (String regexp : conv.regexps()) {
                regexps.add(CodeBlock.of("$S", regexp));
            }
            body.add(".parameterType($T.of($S, $T.of($L), $S))\n",
                    ParameterType.class,
                    conv.name(),
                    List.class,
                    CodeBlock.join(regexps, ", "),
                    conv.targetTypeQualifiedName());
        }
    }

    private static void emitGroupTags(CodeBlock.Builder body, List<MetaTagDecl> groupTags) {
        for (MetaTagDecl meta : groupTags) {
            GroupConfig cfg = meta.groupConfig();
            if (cfg == null) {
                continue;
            }
            if (meta.aliases().isEmpty()) {
                body.add(".groupTag($T.class, $S, $S, $T.$L, $L)\n",
                        meta.annotationClass(),
                        meta.tagName(),
                        cfg.name(),
                        Group.Strategy.class,
                        cfg.strategy().name(),
                        cfg.concurrency());
            } else {
                List<CodeBlock> aliasLiterals = new ArrayList<>(meta.aliases().size());
                for (String alias : meta.aliases()) {
                    aliasLiterals.add(CodeBlock.of("$S", alias));
                }
                body.add(".groupTag($T.class, $S, $T.of($L), $S, $T.$L, $L)\n",
                        meta.annotationClass(),
                        meta.tagName(),
                        List.class,
                        CodeBlock.join(aliasLiterals, ", "),
                        cfg.name(),
                        Group.Strategy.class,
                        cfg.strategy().name(),
                        cfg.concurrency());
            }
        }
    }

    private static @Nullable CodeBlock resolveAroundWhereCode(
            AroundDecl mw,
            @Nullable MetaTagDecl bucketTag,
            Constants constants) {
        String rawWhere = mw.whereQuery();
        if (rawWhere == null) {
            return null;
        }
        String trimmed = rawWhere.trim();
        if (bucketTag != null
                && (("@" + bucketTag.tagName()).equals(trimmed)
                        || ModelExtractor.metaTagQuery(bucketTag).equals(trimmed))) {
            return null;
        }
        return whereExpr(rawWhere, constants);
    }

    /**
     * The {@code @Where} query as a {@code WHERE_n} constant parsed once with {@code Queries.parse} (the processor
     * already checked the text with it while extracting the model); {@code null} when the query selects everything.
     */
    private static @Nullable CodeBlock whereExpr(@Nullable String query, Constants constants) {
        if (query == null || query.isBlank() || "*".equals(query.trim())) {
            return null;
        }
        Map<String, String> wheres = constants.whereConstants();
        String name = wheres.computeIfAbsent(query.trim(), text -> "WHERE_" + (wheres.size() + 1));
        return CodeBlock.of("$N", name);
    }

    private static @Nullable MetaTagDecl resolveBucketMetaTag(AroundDecl mw, ModelExtractor model) {
        if (mw.scope() != Around.Scope.GROUP && mw.scope() != Around.Scope.WORKER) {
            return null;
        }
        for (String reqMeta : mw.requiredMetaTagQualifiedNames()) {
            MetaTagDecl meta = model.metaTags().get(reqMeta);
            if (meta != null && meta.groupConfig() != null) {
                return meta;
            }
        }
        return null;
    }

    private static void emitSteps(
            CodeBlock.Builder body,
            List<StepDecl> steps,
            ModelExtractor model,
            Constants constants) {
        List<StepType> stepTypes = stepTypes(steps);
        for (int i = 0; i < steps.size(); i++) {
            StepDecl step = steps.get(i);
            CodeBlock stepTypeCode = stepTypeLiteral(stepTypes.get(i));
            @Nullable CodeBlock whereCode = whereExpr(step.whereQuery(), constants);
            CodeBlock lambda = CodeBlock.of("(ctx, call) -> $L", stepCallExpr(step, model, constants));

            body.add(".step(\n$>$L,\n", stepTypeCode);
            if (whereCode != null) {
                body.add("$L,\n", whereCode);
            }
            body.add("$L)\n$<", lambda);
        }
    }

    /** The step types of every glue owner in {@code model}, as the generated glue declares them. */
    static List<StepType> stepTypes(ModelExtractor model) {
        List<StepType> stepTypes = new ArrayList<>();
        for (OwnerUnit unit : partitionByOwner(model).values()) {
            stepTypes.addAll(stepTypes(unit.steps));
        }
        return stepTypes;
    }

    /** One owner's step types; a method declaring several patterns gets an indexed id per pattern. */
    private static List<StepType> stepTypes(List<StepDecl> steps) {
        Map<String, Integer> methodCounts = new HashMap<>();
        for (StepDecl step : steps) {
            methodCounts.merge(step.methodName(), 1, Integer::sum);
        }
        Map<String, Integer> methodCursors = new HashMap<>();
        List<StepType> stepTypes = new ArrayList<>(steps.size());
        for (StepDecl step : steps) {
            int idx = methodCursors.merge(step.methodName(), 1, Integer::sum) - 1;
            String id = methodCounts.getOrDefault(step.methodName(), 1) == 1
                    ? step.ownerClass().canonicalName() + "#" + step.methodName()
                    : step.ownerClass().canonicalName() + "#" + step.methodName() + "[" + idx + "]";
            stepTypes.add(stepType(step, id));
        }
        return stepTypes;
    }

    private static StepType stepType(StepDecl step, String id) {
        List<StepType.Parameter> parameters = new ArrayList<>();
        StepType.Argument argument = StepType.Argument.NONE;
        for (ParamDecl param : step.params()) {
            switch (param.kind()) {
                case CAPTURE -> {
                    String pType = param.captureParamType();
                    parameters.add(StepType.Parameter.of(param.name(), pType != null && !pType.isEmpty()
                            ? pType
                            : simpleTypeName(param.typeQualifiedName())));
                }
                case DATA_TABLE -> argument = StepType.Argument.DATA_TABLE;
                case DOC_STRING -> {
                    if (argument == StepType.Argument.NONE) {
                        argument = StepType.Argument.DOC_STRING;
                    }
                }
                default -> {}
            }
        }
        return new StepType(id, step.kind(), step.pattern(),
                step.regexMode() ? StepType.PatternKind.REGEX : StepType.PatternKind.EXPRESSION,
                parameters, argument, step.description(), "");
    }

    private static CodeBlock stepTypeLiteral(StepType type) {
        boolean regex = type.patternKind() == StepType.PatternKind.REGEX;
        if (type.parameters().isEmpty() && type.argument() == StepType.Argument.NONE && type.description().isEmpty()) {
            return CodeBlock.of("$T.$L($S, $T.$L, $S)", StepType.class, regex ? "regex" : "of", type.id(),
                    StepType.Kind.class, type.kind().name(), type.pattern());
        }
        List<CodeBlock> parameters = new ArrayList<>(type.parameters().size());
        for (StepType.Parameter parameter : type.parameters()) {
            parameters.add(CodeBlock.of("$T.of($S, $S)", StepType.Parameter.class, parameter.name(),
                    parameter.typeName()));
        }
        CodeBlock parameterList = CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(parameters, ", "));
        if (!regex) {
            return CodeBlock.of("$T.of($S, $T.$L, $S, $L, $T.$L, $S)", StepType.class, type.id(),
                    StepType.Kind.class, type.kind().name(), type.pattern(), parameterList,
                    StepType.Argument.class, type.argument().name(), type.description());
        }
        return CodeBlock.of("new $T($S, $T.$L, $S, $T.$L, $L, $T.$L, $S, $S)", StepType.class, type.id(),
                StepType.Kind.class, type.kind().name(), type.pattern(), StepType.PatternKind.class,
                StepType.PatternKind.REGEX.name(), parameterList, StepType.Argument.class, type.argument().name(),
                type.description(), "");
    }

    private static String simpleTypeName(String qualifiedName) {
        int lastDot = qualifiedName.lastIndexOf('.');
        return lastDot >= 0 ? qualifiedName.substring(lastDot + 1) : qualifiedName;
    }

    private static CodeBlock aroundCallExpr(
            AroundDecl mw,
            ModelExtractor model,
            Constants constants,
            @Nullable MetaTagDecl bucketTag) {
        List<CodeBlock> args = new ArrayList<>(mw.params().size());
        for (ParamDecl param : mw.params()) {
            switch (param.kind()) {
                case CONTEXT -> args.add(CodeBlock.of("ctx"));
                case INVOCATION -> args.add(CodeBlock.of("next"));
                case OBJECT_FACTORY -> args.add(CodeBlock.of("ctx.objects()"));
                case FEATURE -> args.add(CodeBlock.of("target.feature()"));
                case SCENARIO -> args.add(CodeBlock.of("target.scenario()"));
                case META_TAG -> {
                    String metaQName = Objects.requireNonNull(param.metaTagQualifiedName());
                    MetaTagDecl meta = Objects.requireNonNull(model.metaTags().get(metaQName));
                    String constName = Objects.requireNonNull(constants.tagConstants().get(metaQName));
                    if (bucketTag != null
                            && bucketTag.qualifiedName().equals(metaQName)
                            && (mw.scope() == Around.Scope.GROUP || mw.scope() == Around.Scope.WORKER)) {
                        args.add(CodeBlock.of("$N.convert(target.groupTag(), ctx)", constName));
                    } else {
                        args.add(CodeBlock.of("$N.convert(target.requireTag($L), ctx)",
                                constName, tagLookupArgs(meta)));
                    }
                }
                default -> throw new IllegalStateException("Unsupported @Around parameter: " + param.typeQualifiedName());
            }
        }
        return CodeBlock.of("$L.$L($L)",
                glueInstance(mw.ownerClass(), "ctx.objects()", constants),
                mw.methodName(),
                CodeBlock.join(args, ", "));
    }

    private static CodeBlock stepCallExpr(
            StepDecl step,
            ModelExtractor model,
            Constants constants) {
        List<ParamDecl> params = step.params();
        List<CodeBlock> args = new ArrayList<>(params.size());
        for (ParamDecl param : params) {
            switch (param.kind()) {
                case CONTEXT -> args.add(CodeBlock.of("ctx"));
                case OBJECT_FACTORY -> args.add(CodeBlock.of("ctx.objects()"));
                case STEP_NODE -> args.add(CodeBlock.of("call.step()"));
                case SCENARIO -> args.add(CodeBlock.of("call.scenario()"));
                case FEATURE -> args.add(CodeBlock.of("call.feature()"));
                case DATA_TABLE -> {
                    if (DataTable.class.getName().equals(param.typeQualifiedName())) {
                        args.add(CodeBlock.of("call.dataTable()"));
                    } else {
                        DataTableConverterDecl conv = model.findDataTableConverter(param.typeKey());
                        args.add(conv != null
                                ? invokeDataTableConverter(conv, constants)
                                : builtInDataTableExpr(param.typeKey()));
                    }
                }
                case DOC_STRING -> {
                    if (DocString.class.getName().equals(param.typeQualifiedName())) {
                        args.add(CodeBlock.of("call.docString()"));
                    } else {
                        List<DocStringConverterDecl> converters = model.findDocStringConverters(param.typeKey());
                        if (converters.isEmpty()) {
                            throw new IllegalStateException("No DocString converter for " + param.typeKey());
                        }
                        args.add(converters.size() == 1
                                ? invokeDocStringConverter(converters.get(0), constants)
                                : docStringDispatchExpr(param.typeKey(), converters, constants));
                    }
                }
                case META_TAG -> {
                    String metaQName = Objects.requireNonNull(param.metaTagQualifiedName());
                    MetaTagDecl meta = Objects.requireNonNull(model.metaTags().get(metaQName));
                    String constName = Objects.requireNonNull(constants.tagConstants().get(metaQName));
                    args.add(CodeBlock.of("$N.convert(call.requireTag($L), ctx)", constName, tagLookupArgs(meta)));
                }
                case CAPTURE -> {
                    int zeroBased = param.captureIndex() - 1;
                    args.add(captureConversionExpr(param, zeroBased, model, constants));
                }
                default -> throw new IllegalStateException("Unexpected @Step parameter kind: " + param.kind());
            }
        }
        CodeBlock target = step.isStatic()
                ? CodeBlock.of("$T", step.ownerClass())
                : glueInstance(step.ownerClass(), "ctx.objects()", constants);
        return CodeBlock.of("$L.$L($L)", target, step.methodName(), CodeBlock.join(args, ", "));
    }

    private static CodeBlock captureConversionExpr(
            ParamDecl param,
            int zeroBasedIndex,
            ModelExtractor model,
            Constants constants) {
        String pType = param.captureParamType();
        CodeBlock rawExpr = CodeBlock.of("call.capture($L)", zeroBasedIndex);
        if (pType != null && !pType.isEmpty()) {
            ParameterConverterDecl conv = model.findParameterConverter(pType);
            if (conv != null && ModelExtractor.typesCompatible(conv.targetTypeKey(), param.typeKey())) {
                return invokeParameterConverter(conv, rawExpr, constants);
            }
        }
        if (param.isEnum()) {
            CodeBlock valExpr = "string".equals(pType)
                    ? CodeBlock.of("call.unquotedCapture($L)", zeroBasedIndex)
                    : rawExpr;
            return CodeBlock.of("$T.valueOf($L)", param.typeName(), valExpr);
        }
        return switch (param.typeQualifiedName()) {
            case "int", "java.lang.Integer" -> CodeBlock.of("$T.parseInt($L)", Integer.class, rawExpr);
            case "long", "java.lang.Long" -> CodeBlock.of("$T.parseLong($L)", Long.class, rawExpr);
            case "double", "java.lang.Double" -> CodeBlock.of("$T.parseDouble($L)", Double.class, rawExpr);
            case "float", "java.lang.Float" -> CodeBlock.of("$T.parseFloat($L)", Float.class, rawExpr);
            case "short", "java.lang.Short" -> CodeBlock.of("$T.parseShort($L)", Short.class, rawExpr);
            case "byte", "java.lang.Byte" -> CodeBlock.of("$T.parseByte($L)", Byte.class, rawExpr);
            case "boolean", "java.lang.Boolean" -> CodeBlock.of("$T.parseBoolean($L)", Boolean.class, rawExpr);
            case "java.math.BigInteger" -> CodeBlock.of("new $T($L)", BigInteger.class, rawExpr);
            case "java.math.BigDecimal" -> CodeBlock.of("new $T($L)", BigDecimal.class, rawExpr);
            case "java.lang.String" -> "string".equals(pType)
                    ? CodeBlock.of("call.unquotedCapture($L)", zeroBasedIndex)
                    : rawExpr;
            default -> rawExpr;
        };
    }

    private static CodeBlock invokeParameterConverter(
            ParameterConverterDecl conv,
            CodeBlock rawExpr,
            Constants constants) {
        CodeBlock ctxArg = conv.takesContext() ? CodeBlock.of(", ctx") : CodeBlock.of("");
        if (conv.isClass()) {
            String constName = Objects.requireNonNull(constants.paramConverterConstants().get(conv.name()));
            return CodeBlock.of("$N.convert($L$L)", constName, rawExpr, ctxArg);
        }
        CodeBlock target = conv.isStatic()
                ? CodeBlock.of("$T", conv.ownerClass())
                : glueInstance(conv.ownerClass(), "ctx.objects()", constants);
        return CodeBlock.of("$L.$L($L$L)", target, conv.methodName(), rawExpr, ctxArg);
    }

    private static CodeBlock builtInDataTableExpr(String typeKey) {
        return switch (typeKey) {
            case "java.util.List<java.util.Map<java.lang.String,java.lang.String>>" ->
                    CodeBlock.of("call.dataTable().asMaps()");
            case "java.util.Map<java.lang.String,java.lang.String>" ->
                    CodeBlock.of("call.dataTable().asMap()");
            case "java.util.List<java.lang.String>" ->
                    CodeBlock.of("call.dataTable().asList()");
            case "java.util.List<java.util.List<java.lang.String>>" ->
                    CodeBlock.of("call.dataTable().asLists()");
            default -> throw new IllegalStateException("Unsupported DataTable target type: " + typeKey);
        };
    }

    private static CodeBlock docStringDispatchExpr(
            String typeKey,
            List<DocStringConverterDecl> converters,
            Constants constants) {
        CodeBlock.Builder sw = CodeBlock.builder();
        sw.add("switch ($T.requireNonNullElse(call.docString().contentType(), \"\").trim().toLowerCase($T.ROOT)) {\n$>",
                Objects.class, Locale.class);
        @Nullable DocStringConverterDecl wildcard = null;
        for (DocStringConverterDecl conv : converters) {
            if (conv.contentTypes().isEmpty()) {
                wildcard = conv;
                continue;
            }
            List<CodeBlock> labels = new ArrayList<>(conv.contentTypes().size());
            for (String ct : conv.contentTypes()) {
                labels.add(CodeBlock.of("$S", ct));
            }
            sw.add("case $L -> $L;\n",
                    CodeBlock.join(labels, ", "),
                    invokeDocStringConverter(conv, constants));
        }
        if (wildcard != null) {
            sw.add("default -> $L;\n", invokeDocStringConverter(wildcard, constants));
        } else {
            sw.add("default -> throw new $T($S + call.docString().contentType() + $S);\n",
                    IllegalArgumentException.class,
                    "Unsupported DocString contentType '",
                    "' for " + typeKey);
        }
        sw.add("$<}");
        return sw.build();
    }

    private static CodeBlock invokeDataTableConverter(DataTableConverterDecl conv, Constants constants) {
        CodeBlock ctxArg = conv.takesContext() ? CodeBlock.of(", ctx") : CodeBlock.of("");
        if (conv.isClass()) {
            String constName = Objects.requireNonNull(constants.tableConverterConstants().get(conv.ownerClass().canonicalName()));
            return CodeBlock.of("$N.convert(call.dataTable()$L)", constName, ctxArg);
        }
        CodeBlock target = conv.isStatic()
                ? CodeBlock.of("$T", conv.ownerClass())
                : glueInstance(conv.ownerClass(), "ctx.objects()", constants);
        return CodeBlock.of("$L.$L(call.dataTable()$L)", target, conv.methodName(), ctxArg);
    }

    private static CodeBlock invokeDocStringConverter(DocStringConverterDecl conv, Constants constants) {
        CodeBlock arg = conv.takesString()
                ? CodeBlock.of("call.docString().content()")
                : CodeBlock.of("call.docString()");
        CodeBlock ctxArg = conv.takesContext() ? CodeBlock.of(", ctx") : CodeBlock.of("");
        if (conv.isClass()) {
            String constName = Objects.requireNonNull(constants.docConverterConstants().get(conv.ownerClass().canonicalName()));
            return CodeBlock.of("$N.convert($L$L)", constName, arg, ctxArg);
        }
        CodeBlock target = conv.isStatic()
                ? CodeBlock.of("$T", conv.ownerClass())
                : glueInstance(conv.ownerClass(), "ctx.objects()", constants);
        return CodeBlock.of("$L.$L($L$L)", target, conv.methodName(), arg, ctxArg);
    }

    private static CodeBlock tagLookupArgs(MetaTagDecl meta) {
        List<CodeBlock> args = new ArrayList<>(1 + meta.aliases().size());
        args.add(CodeBlock.of("$S", meta.tagName()));
        for (String alias : meta.aliases()) {
            args.add(CodeBlock.of("$S", alias));
        }
        return CodeBlock.join(args, ", ");
    }

    private static String sanitizeIdentifier(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (sb.isEmpty()) {
                sb.append(Character.isJavaIdentifierStart(c) ? c : '_');
            } else {
                sb.append(Character.isJavaIdentifierPart(c) ? c : '_');
            }
        }
        return sb.isEmpty() ? "_" : sb.toString();
    }
}
