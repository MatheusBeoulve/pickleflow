package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;
import io.pickleflow.gherkin.api.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.query.Queries;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.processor.ProcessorModel.AttrKind;
import io.pickleflow.processor.ProcessorModel.DataTableConverterDecl;
import io.pickleflow.processor.ProcessorModel.DocStringConverterDecl;
import io.pickleflow.processor.ProcessorModel.GlueClassDecl;
import io.pickleflow.processor.ProcessorModel.GroupConfig;
import io.pickleflow.processor.ProcessorModel.MetaAttrDecl;
import io.pickleflow.processor.ProcessorModel.MetaTagDecl;
import io.pickleflow.processor.ProcessorModel.MiddlewareDecl;
import io.pickleflow.processor.ProcessorModel.OnEventDecl;
import io.pickleflow.processor.ProcessorModel.ParamDecl;
import io.pickleflow.processor.ProcessorModel.ParamKind;
import io.pickleflow.processor.ProcessorModel.ParameterConverterDecl;
import io.pickleflow.processor.ProcessorModel.StepDecl;
import io.pickleflow.processor.api.DataTableConverter;
import io.pickleflow.processor.api.DataTableType;
import io.pickleflow.processor.api.DocStringConverter;
import io.pickleflow.processor.api.DocStringType;
import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.GlueScanPackage;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.Middleware;
import io.pickleflow.processor.api.OnEvent;
import io.pickleflow.processor.api.ParameterConverter;
import io.pickleflow.processor.api.ParameterType;
import io.pickleflow.processor.api.Step;
import io.pickleflow.processor.api.Where;
import io.pickleflow.processor.prism.DataTableTypePrism;
import io.pickleflow.processor.prism.DocStringTypePrism;
import io.pickleflow.processor.prism.GlueScanPackagePrism;
import io.pickleflow.processor.prism.GroupPrism;
import io.pickleflow.processor.prism.MetaPrism;
import io.pickleflow.processor.prism.MiddlewarePrism;
import io.pickleflow.processor.prism.OnEventPrism;
import io.pickleflow.processor.prism.ParameterTypePrism;
import io.pickleflow.processor.prism.StepPrism;
import io.pickleflow.processor.prism.WherePrism;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.Messager;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Extracts PickleFlow annotations from {@code javax.lang.model} elements across rounds and resolves step expressions,
 * converter bindings, parameter compatibility, and compile-time diagnostics.
 */
final class ModelExtractor {

    private record PendingStep(
            ExecutableElement element,
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            StepType.Kind kind,
            String pattern,
            String description,
            List<ParamDecl> params,
            @Nullable String whereQuery,
            List<String> requiredMetaTags
    ) {}

    private record QueryAndTags(@Nullable String whereQuery, List<String> metaTags) {}

    private record ScanPkg(String packageName, boolean recursive) {}

    private static final Set<String> BUILT_IN_CAPTURE_TYPES = Set.of(
            "java.lang.String",
            "int", "java.lang.Integer",
            "long", "java.lang.Long",
            "double", "java.lang.Double",
            "float", "java.lang.Float",
            "short", "java.lang.Short",
            "byte", "java.lang.Byte",
            "boolean", "java.lang.Boolean",
            "java.math.BigInteger",
            "java.math.BigDecimal");

    private final Elements elements;
    private final Types types;
    private final Messager messager;

    private final Map<String, MetaTagDecl> metaTags = new LinkedHashMap<>();
    private final Map<String, GlueClassDecl> glueClasses = new LinkedHashMap<>();
    private final Map<String, Element> originatingElements = new LinkedHashMap<>();
    private final Map<String, ParameterConverterDecl> paramConverters = new LinkedHashMap<>();
    private final List<DataTableConverterDecl> dataTableConverters = new ArrayList<>();
    private final List<DocStringConverterDecl> docStringConverters = new ArrayList<>();
    private final List<MiddlewareDecl> middlewares = new ArrayList<>();
    private final List<OnEventDecl> onEvents = new ArrayList<>();
    private final List<PendingStep> pendingSteps = new ArrayList<>();
    private final List<StepDecl> steps = new ArrayList<>();
    private final List<ScanPkg> scanPackages = new ArrayList<>();

    private final Set<String> localSourceTypes = new HashSet<>();
    private final Set<String> generatedTypeNames = new HashSet<>();
    private final Set<String> seenGlue = new HashSet<>();
    private final Set<String> seenSteps = new HashSet<>();
    private final Set<String> seenMiddlewares = new HashSet<>();
    private final Set<String> seenOnEvents = new HashSet<>();
    private final Set<String> seenParamConverters = new HashSet<>();
    private final Set<String> seenDataTableConverters = new HashSet<>();
    private final Set<String> seenDocStringConverters = new HashSet<>();
    private final Set<String> seenScanPackages = new HashSet<>();
    private final Set<String> validatedGlueClasses = new HashSet<>();

    private boolean hasErrors;

    ModelExtractor(Elements elements, Types types, Messager messager) {
        this.elements = elements;
        this.types = types;
        this.messager = messager;
    }

    void recordGeneratedType(String qualifiedName) {
        generatedTypeNames.add(qualifiedName);
    }

    boolean hasErrors() {
        return hasErrors;
    }

    void extractRound(RoundEnvironment roundEnv) {
        for (Element root : roundEnv.getRootElements()) {
            if (root instanceof TypeElement type) {
                collectLocalTypes(type);
            }
        }

        for (Element el : roundEnv.getElementsAnnotatedWith(GlueScanPackage.class)) {
            if (el instanceof PackageElement pkg) {
                String pkgName = pkg.getQualifiedName().toString();
                if (seenScanPackages.add(pkgName)) {
                    boolean recursive = GlueScanPackagePrism.getOptionalOn(pkg)
                            .map(GlueScanPackagePrism::recursive)
                            .orElse(true);
                    scanPackages.add(new ScanPkg(pkgName, recursive));
                }
            }
        }

        for (Element el : roundEnv.getElementsAnnotatedWith(Meta.class)) {
            if (el instanceof TypeElement type
                    && el.getKind() == ElementKind.ANNOTATION_TYPE
                    && !isSelfGenerated(type)) {
                extractMetaTag(type);
            }
        }

        for (Element el : roundEnv.getElementsAnnotatedWith(Glue.class)) {
            if (el instanceof TypeElement type && !isSelfGenerated(type)) {
                extractGlueClass(type);
            }
        }

        for (Element el : roundEnv.getElementsAnnotatedWith(ParameterType.class)) {
            if (el instanceof TypeElement type && !isSelfGenerated(type)) {
                extractParameterConverterClass(type);
            } else if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractParameterConverterMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(DataTableType.class)) {
            if (el instanceof TypeElement type && !isSelfGenerated(type)) {
                extractDataTableConverterClass(type);
            } else if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractDataTableConverterMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(DocStringType.class)) {
            if (el instanceof TypeElement type && !isSelfGenerated(type)) {
                extractDocStringConverterClass(type);
            } else if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractDocStringConverterMethod(method);
            }
        }

        for (Element root : roundEnv.getRootElements()) {
            if (root instanceof TypeElement type && !isSelfGenerated(type)) {
                scanTypesRecursively(type, true, false);
            }
        }

        for (Element el : roundEnv.getElementsAnnotatedWith(Step.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractStepMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(Step.List.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractStepMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(Middleware.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractMiddlewareMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(Middleware.List.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractMiddlewareMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(OnEvent.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractOnEventMethod(method);
            }
        }
        for (Element el : roundEnv.getElementsAnnotatedWith(OnEvent.List.class)) {
            if (el instanceof ExecutableElement method && !isEnclosingSelfGenerated(method)) {
                extractOnEventMethod(method);
            }
        }

        // Scan root and nested types for custom meta-annotated @Step methods (such as @Given/@When/@Then)
        for (Element root : roundEnv.getRootElements()) {
            if (root instanceof TypeElement type && !isSelfGenerated(type)) {
                scanTypesRecursively(type, false, true);
            }
        }
    }

    private void collectLocalTypes(TypeElement type) {
        String qName = type.getQualifiedName().toString();
        if (generatedTypeNames.contains(qName)) {
            return;
        }
        localSourceTypes.add(qName);
        for (TypeElement nested : ElementFilter.typesIn(type.getEnclosedElements())) {
            collectLocalTypes(nested);
        }
    }

    private boolean isSelfGenerated(TypeElement type) {
        return generatedTypeNames.contains(type.getQualifiedName().toString());
    }

    private boolean isEnclosingSelfGenerated(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        return owner != null && isSelfGenerated(owner);
    }

    private void scanTypesRecursively(TypeElement type, boolean checkScanPkg, boolean checkMetaSteps) {
        if (isSelfGenerated(type)) {
            return;
        }
        if (type.getKind() != ElementKind.ANNOTATION_TYPE) {
            if (checkScanPkg && !type.getKind().isInterface() && isInScanPackage(packageName(type))) {
                scanPotentialGlueType(type);
            }
            if (checkMetaSteps) {
                for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                    if (hasMetaStepAnnotation(method)) {
                        extractStepMethod(method);
                    }
                }
            }
        }
        for (TypeElement nested : ElementFilter.typesIn(type.getEnclosedElements())) {
            scanTypesRecursively(nested, checkScanPkg, checkMetaSteps);
        }
    }

    void resolvePendingSteps() {
        if (!pendingSteps.isEmpty()) {
            List<PendingStep> toResolve = new ArrayList<>(pendingSteps);
            pendingSteps.clear();

            Map<String, List<String>> customParamRegexps = new HashMap<>();
            for (ParameterConverterDecl conv : paramConverters.values()) {
                customParamRegexps.put(conv.name(), conv.regexps());
            }

            for (PendingStep pending : toResolve) {
                ExpressionCompiler.Result compiled = ExpressionCompiler.compile(pending.pattern(), customParamRegexps);
                if (!compiled.isSuccess() || compiled.compiled() == null) {
                    error(Objects.requireNonNullElse(compiled.error(), "Invalid step pattern"), pending.element());
                    continue;
                }
                ExpressionCompiler.Compiled expr = compiled.compiled();
                List<ParamDecl> boundParams = resolvePendingStepParams(pending, expr);
                if (boundParams == null) {
                    continue;
                }
                steps.add(new StepDecl(
                        pending.ownerClass(),
                        pending.methodName(),
                        pending.isStatic(),
                        pending.kind(),
                        pending.pattern(),
                        expr.regexMode(),
                        pending.description(),
                        boundParams,
                        pending.whereQuery(),
                        pending.requiredMetaTags()));
            }
        }
        validateGlueVisibility();
    }

    private @Nullable List<ParamDecl> resolvePendingStepParams(PendingStep pending, ExpressionCompiler.Compiled expr) {
        int captureCount = expr.paramNames().size();
        int captureCursor = 0;
        int bodyArgCount = 0;
        String stepPkg = pending.ownerClass().packageName();
        List<ParamDecl> resolved = new ArrayList<>(pending.params().size());

        for (ParamDecl raw : pending.params()) {
            if (raw.kind() == ParamKind.INVOCATION || raw.kind() == ParamKind.EVENT) {
                error("@Step method cannot inject " + raw.typeQualifiedName(), pending.element());
                return null;
            }
            if (raw.kind() == ParamKind.DATA_TABLE || raw.kind() == ParamKind.DOC_STRING) {
                bodyArgCount++;
                if (bodyArgCount > 1) {
                    error("@Step method may declare at most one DataTable or DocString argument", pending.element());
                    return null;
                }
                resolved.add(raw);
                continue;
            }
            if (raw.kind() != ParamKind.CAPTURE) {
                resolved.add(raw);
                continue;
            }
            if (captureCursor < captureCount) {
                String paramName = expr.paramNames().get(captureCursor);
                ParameterConverterDecl conv = findParameterConverter(paramName);
                if (conv != null) {
                    if (!typesCompatible(conv.targetTypeKey(), raw.typeKey())) {
                        error("Step parameter '" + raw.name() + "' has type " + raw.typeKey()
                                + " but '{" + paramName + "}' produces " + conv.targetTypeKey(),
                                pending.element());
                        return null;
                    }
                    if (!conv.ownerClass().packageName().equals(stepPkg) && !conv.publicAccessible()) {
                        error("Converter " + conv.ownerClass().canonicalName()
                                + " used from package '" + stepPkg + "' must be public",
                                pending.element());
                        return null;
                    }
                } else if (!BUILT_IN_CAPTURE_TYPES.contains(raw.typeQualifiedName()) && !raw.isEnum()) {
                    error("Unsupported @Step capture parameter type '" + raw.typeKey()
                            + "' for '{" + paramName + "}' (declare a @ParameterType converter)",
                            pending.element());
                    return null;
                } else if (!isBuiltInCaptureCompatible(paramName, raw)) {
                    error("Step parameter '" + raw.name() + "' has type " + raw.typeKey()
                            + " which is incompatible with '{" + paramName + "}'",
                            pending.element());
                    return null;
                }
                resolved.add(new ParamDecl(
                        raw.name(),
                        raw.typeQualifiedName(),
                        raw.typeKey(),
                        raw.typeName(),
                        raw.isEnum(),
                        ParamKind.CAPTURE,
                        captureCursor + 1,
                        paramName,
                        null));
                captureCursor++;
            } else {
                DataTableConverterDecl dtConv = findDataTableConverter(raw.typeKey());
                List<DocStringConverterDecl> dsConvs = findDocStringConverters(raw.typeKey());
                if (dtConv != null || isBuiltInDataTableType(raw.typeKey())) {
                    if (dtConv != null && !dtConv.ownerClass().packageName().equals(stepPkg)
                            && !dtConv.publicAccessible()) {
                        error("Converter " + dtConv.ownerClass().canonicalName()
                                + " used from package '" + stepPkg + "' must be public",
                                pending.element());
                        return null;
                    }
                    bodyArgCount++;
                    if (bodyArgCount > 1) {
                        error("@Step method may declare at most one DataTable or DocString argument",
                                pending.element());
                        return null;
                    }
                    resolved.add(new ParamDecl(
                            raw.name(),
                            raw.typeQualifiedName(),
                            raw.typeKey(),
                            raw.typeName(),
                            raw.isEnum(),
                            ParamKind.DATA_TABLE,
                            0,
                            null,
                            null));
                } else if (!dsConvs.isEmpty()) {
                    for (DocStringConverterDecl dsConv : dsConvs) {
                        if (!dsConv.ownerClass().packageName().equals(stepPkg) && !dsConv.publicAccessible()) {
                            error("Converter " + dsConv.ownerClass().canonicalName()
                                    + " used from package '" + stepPkg + "' must be public",
                                    pending.element());
                            return null;
                        }
                    }
                    bodyArgCount++;
                    if (bodyArgCount > 1) {
                        error("@Step method may declare at most one DataTable or DocString argument",
                                pending.element());
                        return null;
                    }
                    resolved.add(new ParamDecl(
                            raw.name(),
                            raw.typeQualifiedName(),
                            raw.typeKey(),
                            raw.typeName(),
                            raw.isEnum(),
                            ParamKind.DOC_STRING,
                            0,
                            null,
                            null));
                } else {
                    error("Step method has more parameters than captures in '" + pending.pattern()
                            + "' and no DataTable/DocString converter for " + raw.typeKey(),
                            pending.element());
                    return null;
                }
            }
        }

        if (captureCursor != captureCount) {
            error("Step expression '" + pending.pattern() + "' captures " + captureCount
                    + " argument(s), but method binds " + captureCursor,
                    pending.element());
            return null;
        }
        return List.copyOf(resolved);
    }

    private static boolean isBuiltInCaptureCompatible(String paramName, ParamDecl raw) {
        String target = raw.typeQualifiedName();
        return switch (paramName) {
            case "int" -> isOneOf(target, "int", "java.lang.Integer", "long", "java.lang.Long",
                    "java.math.BigInteger", "java.lang.String");
            case "byte" -> isOneOf(target, "byte", "java.lang.Byte", "short", "java.lang.Short",
                    "int", "java.lang.Integer", "long", "java.lang.Long",
                    "java.math.BigInteger", "java.lang.String");
            case "short" -> isOneOf(target, "short", "java.lang.Short", "int", "java.lang.Integer",
                    "long", "java.lang.Long", "java.math.BigInteger", "java.lang.String");
            case "long" -> isOneOf(target, "long", "java.lang.Long", "java.math.BigInteger", "java.lang.String");
            case "biginteger" -> isOneOf(target, "java.math.BigInteger", "java.lang.String");
            case "float" -> isOneOf(target, "float", "java.lang.Float", "double", "java.lang.Double",
                    "java.math.BigDecimal", "java.lang.String");
            case "double" -> isOneOf(target, "double", "java.lang.Double",
                    "java.math.BigDecimal", "java.lang.String");
            case "bigdecimal" -> isOneOf(target, "java.math.BigDecimal", "java.lang.String");
            case "string" -> "java.lang.String".equals(target) || raw.isEnum();
            case "word", "" -> BUILT_IN_CAPTURE_TYPES.contains(target) || raw.isEnum();
            default -> BUILT_IN_CAPTURE_TYPES.contains(target) || raw.isEnum();
        };
    }

    private static boolean isOneOf(String actual, String... allowed) {
        for (String candidate : allowed) {
            if (candidate.equals(actual)) {
                return true;
            }
        }
        return false;
    }

    Map<String, MetaTagDecl> metaTags() {
        return metaTags;
    }

    boolean hasDeclarations() {
        return !metaTags.isEmpty()
                || !glueClasses.isEmpty()
                || !middlewares.isEmpty()
                || !onEvents.isEmpty()
                || !pendingSteps.isEmpty()
                || !steps.isEmpty()
                || !paramConverters.isEmpty()
                || !dataTableConverters.isEmpty()
                || !docStringConverters.isEmpty();
    }

    boolean hasGlueDeclarations() {
        return !glueClasses.isEmpty()
                || !steps.isEmpty()
                || !middlewares.isEmpty()
                || !onEvents.isEmpty()
                || !paramConverters.isEmpty()
                || metaTags.values().stream().anyMatch(m -> m.fromCurrentCompilation() && m.groupConfig() != null);
    }

    Map<String, GlueClassDecl> glueClasses() {
        return glueClasses;
    }

    @Nullable Element originatingElement(ClassName ownerClass) {
        return originatingElements.get(ownerClass.canonicalName());
    }

    Map<String, ParameterConverterDecl> paramConverters() {
        return paramConverters;
    }

    List<DataTableConverterDecl> dataTableConverters() {
        return dataTableConverters;
    }

    List<DocStringConverterDecl> docStringConverters() {
        return docStringConverters;
    }

    List<MiddlewareDecl> middlewares() {
        return middlewares;
    }

    List<OnEventDecl> onEvents() {
        return onEvents;
    }

    List<StepDecl> steps() {
        return steps;
    }

    @Nullable ParameterConverterDecl findParameterConverter(String name) {
        return paramConverters.get(name);
    }

    @Nullable DataTableConverterDecl findDataTableConverter(String targetTypeKey) {
        for (DataTableConverterDecl conv : dataTableConverters) {
            if (conv.targetTypeKey().equals(targetTypeKey)) {
                return conv;
            }
        }
        return null;
    }

    List<DocStringConverterDecl> findDocStringConverters(String targetTypeKey) {
        List<DocStringConverterDecl> matches = new ArrayList<>();
        for (DocStringConverterDecl conv : docStringConverters) {
            if (conv.targetTypeKey().equals(targetTypeKey)) {
                matches.add(conv);
            }
        }
        return matches.isEmpty() ? List.of() : List.copyOf(matches);
    }

    static boolean isBuiltInDataTableType(String typeKey) {
        return "java.util.List<java.util.Map<java.lang.String,java.lang.String>>".equals(typeKey)
                || "java.util.Map<java.lang.String,java.lang.String>".equals(typeKey)
                || "java.util.List<java.lang.String>".equals(typeKey)
                || "java.util.List<java.util.List<java.lang.String>>".equals(typeKey);
    }

    static boolean typesCompatible(String a, String b) {
        return normalizePrimitive(a).equals(normalizePrimitive(b));
    }

    private static String normalizePrimitive(String typeKey) {
        return switch (typeKey) {
            case "boolean" -> "java.lang.Boolean";
            case "byte" -> "java.lang.Byte";
            case "short" -> "java.lang.Short";
            case "int" -> "java.lang.Integer";
            case "long" -> "java.lang.Long";
            case "float" -> "java.lang.Float";
            case "double" -> "java.lang.Double";
            default -> typeKey;
        };
    }

    private void scanPotentialGlueType(TypeElement type) {
        boolean hasGlueMember = false;
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (!StepPrism.getAllInstancesOn(method).isEmpty()
                    || hasMetaStepAnnotation(method)
                    || !MiddlewarePrism.getAllInstancesOn(method).isEmpty()
                    || !OnEventPrism.getAllInstancesOn(method).isEmpty()
                    || ParameterTypePrism.isPresent(method)
                    || DataTableTypePrism.isPresent(method)
                    || DocStringTypePrism.isPresent(method)) {
                hasGlueMember = true;
                break;
            }
        }
        if (hasGlueMember) {
            extractGlueClass(type);
        }
    }

    private void extractMetaTag(TypeElement type) {
        extractAnnotationSchema(type, true);
    }

    private void extractAnnotationSchema(TypeElement type, boolean requireMeta) {
        String qName = type.getQualifiedName().toString();
        boolean isLocal = localSourceTypes.contains(qName);
        MetaTagDecl existing = metaTags.get(qName);
        if (existing != null) {
            if (!existing.fromCurrentCompilation() && isLocal) {
                metaTags.put(qName, new MetaTagDecl(
                        existing.annotationClass(),
                        existing.converterClass(),
                        existing.tagName(),
                        existing.aliases(),
                        existing.attributes(),
                        existing.groupConfig(),
                        true,
                        type));
            }
            return;
        }
        MetaPrism meta = MetaPrism.getOptionalOn(type).orElse(null);
        if (requireMeta && meta == null) {
            return;
        }
        ClassName annotationClass = ClassName.get(type);
        String tagName = (meta == null || meta.value().isEmpty()) ? annotationClass.simpleName() : meta.value();
        List<String> aliases = meta == null ? List.of() : List.copyOf(meta.aliases());
        List<MetaAttrDecl> attrs = new ArrayList<>();
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            MetaAttrDecl attr = extractMetaAttribute(method);
            if (attr != null) {
                attrs.add(attr);
            }
        }
        GroupPrism group = meta != null ? GroupPrism.getOptionalOn(type).orElse(null) : null;
        GroupConfig groupConfig = group == null ? null : new GroupConfig(
                group.value(),
                Group.Strategy.valueOf(group.strategy()),
                group.concurrency());
        ClassName converterClass = ClassName.get(
                annotationClass.packageName(),
                "$" + String.join("_", annotationClass.simpleNames()) + "_TagConverter$");
        metaTags.put(qName, new MetaTagDecl(
                annotationClass,
                converterClass,
                tagName,
                aliases,
                List.copyOf(attrs),
                groupConfig,
                isLocal,
                isLocal ? type : null));
    }

    private @Nullable MetaAttrDecl extractMetaAttribute(ExecutableElement method) {
        TypeMirror returnType = method.getReturnType();
        String name = method.getSimpleName().toString();
        AnnotationValue defaultVal = method.getDefaultValue();
        AttrKind kind = classifyAttrKind(returnType);
        if (kind == null) {
            error("Unsupported @Meta attribute type '" + returnType + "' on " + name, method);
            return null;
        }
        TypeName attrType = TypeName.get(returnType);
        TypeMirror compMirror = returnType.getKind() == TypeKind.ARRAY
                ? ((ArrayType) returnType).getComponentType()
                : returnType;
        TypeName componentType = TypeName.get(compMirror);
        @Nullable String nestedMetaQName = null;
        if ((kind == AttrKind.NESTED_ANNOTATION || kind == AttrKind.NESTED_ANNOTATION_ARRAY)
                && compMirror instanceof DeclaredType dt
                && dt.asElement() instanceof TypeElement te) {
            nestedMetaQName = te.getQualifiedName().toString();
        }
        CodeBlock defaultExpr = defaultVal == null
                ? null
                : toDefaultCodeBlock(defaultVal, kind, componentType, nestedMetaQName);
        return new MetaAttrDecl(name, attrType, componentType, kind, defaultExpr, nestedMetaQName);
    }

    private @Nullable AttrKind classifyAttrKind(TypeMirror type) {
        return switch (type.getKind()) {
            case BOOLEAN -> AttrKind.BOOLEAN;
            case CHAR -> AttrKind.CHAR;
            case INT -> AttrKind.INT;
            case LONG -> AttrKind.LONG;
            case DOUBLE -> AttrKind.DOUBLE;
            case FLOAT -> AttrKind.FLOAT;
            case SHORT -> AttrKind.SHORT;
            case BYTE -> AttrKind.BYTE;
            case DECLARED -> {
                Element el = ((DeclaredType) type).asElement();
                if (el instanceof TypeElement te) {
                    if ("java.lang.String".equals(te.getQualifiedName().toString())) {
                        yield AttrKind.STRING;
                    }
                    if (te.getKind() == ElementKind.ENUM) {
                        yield AttrKind.ENUM;
                    }
                    if (te.getKind() == ElementKind.ANNOTATION_TYPE) {
                        extractAnnotationSchema(te, false);
                        yield AttrKind.NESTED_ANNOTATION;
                    }
                }
                yield null;
            }
            case ARRAY -> {
                TypeMirror comp = ((ArrayType) type).getComponentType();
                yield switch (comp.getKind()) {
                    case BOOLEAN -> AttrKind.BOOLEAN_ARRAY;
                    case CHAR -> AttrKind.CHAR_ARRAY;
                    case INT -> AttrKind.INT_ARRAY;
                    case LONG -> AttrKind.LONG_ARRAY;
                    case DOUBLE -> AttrKind.DOUBLE_ARRAY;
                    case FLOAT -> AttrKind.FLOAT_ARRAY;
                    case SHORT -> AttrKind.SHORT_ARRAY;
                    case BYTE -> AttrKind.BYTE_ARRAY;
                    case DECLARED -> {
                        if (comp instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
                            if ("java.lang.String".equals(te.getQualifiedName().toString())) {
                                yield AttrKind.STRING_ARRAY;
                            }
                            if (te.getKind() == ElementKind.ENUM) {
                                yield AttrKind.ENUM_ARRAY;
                            }
                            if (te.getKind() == ElementKind.ANNOTATION_TYPE) {
                                extractAnnotationSchema(te, false);
                                yield AttrKind.NESTED_ANNOTATION_ARRAY;
                            }
                        }
                        yield null;
                    }
                    default -> null;
                };
            }
            default -> null;
        };
    }

    private @Nullable CodeBlock toDefaultCodeBlock(
            AnnotationValue value,
            AttrKind kind,
            TypeName componentType,
            @Nullable String nestedMetaQName) {
        Object raw = value.getValue();
        return switch (kind) {
            case STRING -> CodeBlock.of("$S", String.valueOf(raw));
            case BOOLEAN, INT -> CodeBlock.of("$L", raw);
            case CHAR -> raw instanceof Character ch ? charLiteralCodeBlock(ch) : CodeBlock.of("(char) $L", raw);
            case LONG -> CodeBlock.of("$LL", raw);
            case DOUBLE -> doubleLiteralCodeBlock(((Number) raw).doubleValue());
            case FLOAT -> floatLiteralCodeBlock(((Number) raw).floatValue());
            case SHORT -> CodeBlock.of("(short) $L", raw);
            case BYTE -> CodeBlock.of("(byte) $L", raw);
            case ENUM -> raw instanceof VariableElement ve
                    ? CodeBlock.of("$T.$L", componentType, ve.getSimpleName().toString())
                    : null;
            case NESTED_ANNOTATION -> raw instanceof javax.lang.model.element.AnnotationMirror am
                    ? annotationMirrorToTagExpr(am, nestedMetaQName)
                    : null;
            case STRING_ARRAY, BOOLEAN_ARRAY, CHAR_ARRAY, INT_ARRAY, LONG_ARRAY,
                    DOUBLE_ARRAY, FLOAT_ARRAY, SHORT_ARRAY, BYTE_ARRAY, ENUM_ARRAY -> {
                if (!(raw instanceof List<?> list)) {
                    yield null;
                }
                List<CodeBlock> items = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object itemVal = item instanceof AnnotationValue av ? av.getValue() : item;
                    switch (kind) {
                        case STRING_ARRAY -> items.add(CodeBlock.of("$S", String.valueOf(itemVal)));
                        case BOOLEAN_ARRAY, INT_ARRAY -> items.add(CodeBlock.of("$L", itemVal));
                        case CHAR_ARRAY -> items.add(itemVal instanceof Character ch
                                ? charLiteralCodeBlock(ch)
                                : CodeBlock.of("(char) $L", itemVal));
                        case LONG_ARRAY -> items.add(CodeBlock.of("$LL", itemVal));
                        case DOUBLE_ARRAY -> items.add(doubleLiteralCodeBlock(((Number) itemVal).doubleValue()));
                        case FLOAT_ARRAY -> items.add(floatLiteralCodeBlock(((Number) itemVal).floatValue()));
                        case SHORT_ARRAY -> items.add(CodeBlock.of("(short) $L", itemVal));
                        case BYTE_ARRAY -> items.add(CodeBlock.of("(byte) $L", itemVal));
                        case ENUM_ARRAY -> {
                            if (itemVal instanceof VariableElement ve) {
                                items.add(CodeBlock.of("$T.$L", componentType, ve.getSimpleName().toString()));
                            }
                        }
                        default -> {}
                    }
                }
                CodeBlock joined = CodeBlock.join(items, ", ");
                yield switch (kind) {
                    case STRING_ARRAY -> CodeBlock.of("new String[] {$L}", joined);
                    case BOOLEAN_ARRAY -> CodeBlock.of("new boolean[] {$L}", joined);
                    case CHAR_ARRAY -> CodeBlock.of("new char[] {$L}", joined);
                    case INT_ARRAY -> CodeBlock.of("new int[] {$L}", joined);
                    case LONG_ARRAY -> CodeBlock.of("new long[] {$L}", joined);
                    case DOUBLE_ARRAY -> CodeBlock.of("new double[] {$L}", joined);
                    case FLOAT_ARRAY -> CodeBlock.of("new float[] {$L}", joined);
                    case SHORT_ARRAY -> CodeBlock.of("new short[] {$L}", joined);
                    case BYTE_ARRAY -> CodeBlock.of("new byte[] {$L}", joined);
                    case ENUM_ARRAY -> CodeBlock.of("new $T[] {$L}", componentType, joined);
                    default -> throw new IllegalStateException();
                };
            }
            case NESTED_ANNOTATION_ARRAY -> {
                if (!(raw instanceof List<?> list)) {
                    yield null;
                }
                List<CodeBlock> items = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object itemVal = item instanceof AnnotationValue av ? av.getValue() : item;
                    if (itemVal instanceof javax.lang.model.element.AnnotationMirror am) {
                        items.add(annotationMirrorToTagExpr(am, nestedMetaQName));
                    }
                }
                yield CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(items, ", "));
            }
        };
    }

    private CodeBlock annotationMirrorToTagExpr(
            javax.lang.model.element.AnnotationMirror mirror,
            @Nullable String nestedMetaQName) {
        MetaTagDecl decl = nestedMetaQName != null ? metaTags.get(nestedMetaQName) : null;
        String tagName = decl != null
                ? decl.tagName()
                : mirror.getAnnotationType().asElement().getSimpleName().toString();
        var entries = mirror.getElementValues();
        if (entries.isEmpty()) {
            return CodeBlock.of("$T.of($S)", Tag.class, tagName);
        }
        List<CodeBlock> mapEntries = new ArrayList<>(entries.size());
        for (var entry : entries.entrySet()) {
            String key = entry.getKey().getSimpleName().toString();
            CodeBlock valExpr = annotationValueToPlainExpr(entry.getValue());
            mapEntries.add(CodeBlock.of("$T.entry($S, $L)", Map.class, key, valExpr));
        }
        return CodeBlock.of("$T.of($S, $T.ofEntries($L))",
                Tag.class, tagName, Map.class, CodeBlock.join(mapEntries, ", "));
    }

    private CodeBlock annotationValueToPlainExpr(AnnotationValue value) {
        Object raw = value.getValue();
        return switch (raw) {
            case String s -> CodeBlock.of("$S", s);
            case Boolean b -> CodeBlock.of("$L", b);
            case Character ch -> charLiteralCodeBlock(ch);
            case Integer n -> CodeBlock.of("$L", n);
            case Long n -> CodeBlock.of("$LL", n);
            case Short n -> CodeBlock.of("(short) $L", n);
            case Byte n -> CodeBlock.of("(byte) $L", n);
            case Double n -> doubleLiteralCodeBlock(n);
            case Float n -> floatLiteralCodeBlock(n);
            case VariableElement ve -> CodeBlock.of("$S", ve.getSimpleName().toString());
            case javax.lang.model.element.AnnotationMirror am -> {
                var entries = am.getElementValues();
                if (entries.isEmpty()) {
                    yield CodeBlock.of("$T.of()", Map.class);
                }
                List<CodeBlock> mapEntries = new ArrayList<>(entries.size());
                for (var e : entries.entrySet()) {
                    mapEntries.add(CodeBlock.of("$T.entry($S, $L)",
                            Map.class,
                            e.getKey().getSimpleName().toString(),
                            annotationValueToPlainExpr(e.getValue())));
                }
                yield CodeBlock.of("$T.ofEntries($L)", Map.class, CodeBlock.join(mapEntries, ", "));
            }
            case List<?> list -> {
                List<CodeBlock> items = new ArrayList<>(list.size());
                for (Object item : list) {
                    if (item instanceof AnnotationValue av) {
                        items.add(annotationValueToPlainExpr(av));
                    }
                }
                yield CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(items, ", "));
            }
            default -> CodeBlock.of("$S", String.valueOf(raw));
        };
    }

    private static CodeBlock charLiteralCodeBlock(char ch) {
        String escaped = switch (ch) {
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            case '\b' -> "\\b";
            case '\f' -> "\\f";
            case '\\' -> "\\\\";
            case '\'' -> "\\'";
            default -> (ch >= 32 && ch <= 126)
                    ? String.valueOf(ch)
                    : String.format(Locale.ROOT, "\\u%04x", (int) ch);
        };
        return CodeBlock.of("'$L'", escaped);
    }

    private static CodeBlock doubleLiteralCodeBlock(double d) {
        if (Double.isNaN(d)) {
            return CodeBlock.of("$T.NaN", Double.class);
        }
        if (d == Double.POSITIVE_INFINITY) {
            return CodeBlock.of("$T.POSITIVE_INFINITY", Double.class);
        }
        if (d == Double.NEGATIVE_INFINITY) {
            return CodeBlock.of("$T.NEGATIVE_INFINITY", Double.class);
        }
        return CodeBlock.of("$L", d);
    }

    private static CodeBlock floatLiteralCodeBlock(float f) {
        if (Float.isNaN(f)) {
            return CodeBlock.of("$T.NaN", Float.class);
        }
        if (f == Float.POSITIVE_INFINITY) {
            return CodeBlock.of("$T.POSITIVE_INFINITY", Float.class);
        }
        if (f == Float.NEGATIVE_INFINITY) {
            return CodeBlock.of("$T.NEGATIVE_INFINITY", Float.class);
        }
        return CodeBlock.of("$LF", f);
    }

    private @Nullable GlueClassDecl extractGlueClass(TypeElement type) {
        String qName = type.getQualifiedName().toString();
        if (!seenGlue.add(qName)) {
            return glueClasses.get(qName);
        }
        if (type.getModifiers().contains(Modifier.PRIVATE)) {
            error("Glue class must not be private", type);
            return null;
        }
        GlueClassDecl decl = new GlueClassDecl(ClassName.get(type), resolveFactoryParamTypes(type), type);
        glueClasses.put(qName, decl);
        originatingElements.putIfAbsent(decl.className().canonicalName(), type);
        return decl;
    }

    private static @Nullable List<ClassName> resolveFactoryParamTypes(TypeElement type) {
        if (!isPublicDiInstantiable(type)) {
            return null;
        }
        List<ExecutableElement> allCtors = ElementFilter.constructorsIn(type.getEnclosedElements());
        if (allCtors.isEmpty()) {
            return List.of();
        }
        List<ExecutableElement> publicCtors = new ArrayList<>();
        List<ExecutableElement> injectedCtors = new ArrayList<>();
        ExecutableElement noArgPublicCtor = null;
        for (ExecutableElement ctor : allCtors) {
            if (!ctor.getModifiers().contains(Modifier.PUBLIC)) {
                continue;
            }
            publicCtors.add(ctor);
            if (ctor.getParameters().isEmpty()) {
                noArgPublicCtor = ctor;
            }
            if (hasInjectAnnotation(ctor)) {
                injectedCtors.add(ctor);
            }
        }
        if (publicCtors.isEmpty() || injectedCtors.size() > 1) {
            return null;
        }
        ExecutableElement chosen;
        if (injectedCtors.size() == 1) {
            chosen = injectedCtors.get(0);
        } else if (publicCtors.size() == 1) {
            chosen = publicCtors.get(0);
        } else if (noArgPublicCtor != null) {
            chosen = noArgPublicCtor;
        } else {
            return null;
        }
        List<? extends VariableElement> params = chosen.getParameters();
        if (params.isEmpty()) {
            return List.of();
        }
        List<ClassName> paramTypes = new ArrayList<>(params.size());
        for (VariableElement param : params) {
            TypeMirror mirror = param.asType();
            if (!(mirror instanceof DeclaredType dt)
                    || !dt.getTypeArguments().isEmpty()
                    || !(dt.asElement() instanceof TypeElement paramTe)
                    || !isPublicHierarchy(paramTe)) {
                return null;
            }
            paramTypes.add(ClassName.get(paramTe));
        }
        return List.copyOf(paramTypes);
    }

    private static boolean hasInjectAnnotation(ExecutableElement ctor) {
        for (AnnotationMirror mirror : ctor.getAnnotationMirrors()) {
            if (mirror.getAnnotationType().asElement() instanceof TypeElement te) {
                String qName = te.getQualifiedName().toString();
                if ("jakarta.inject.Inject".equals(qName) || "javax.inject.Inject".equals(qName)) {
                    return true;
                }
            }
        }
        return false;
    }

    private void extractParameterConverterClass(TypeElement type) {
        String qName = type.getQualifiedName().toString();
        if (!seenParamConverters.add("class:" + qName)) {
            return;
        }
        ParameterTypePrism ann = ParameterTypePrism.getOptionalOn(type).orElse(null);
        if (ann == null) {
            return;
        }
        if (type.getModifiers().contains(Modifier.PRIVATE)) {
            error("@ParameterType class must not be private", type);
            return;
        }
        if (!hasAccessibleNoArgConstructor(type)) {
            error("@ParameterType class must declare a non-private no-arg constructor", type);
            return;
        }
        TypeMirror converterInterface = findSuperInterface(type, ParameterConverter.class.getName());
        if (!(converterInterface instanceof DeclaredType dt) || dt.getTypeArguments().isEmpty()) {
            error("@ParameterType class must implement ParameterConverter<T>", type);
            return;
        }
        String name = ann.value().isEmpty() ? type.getSimpleName().toString() : ann.value();
        List<String> regexps = List.copyOf(ann.regexps());
        if (!validateRegexps(name, regexps, type)) {
            return;
        }
        if (paramConverters.containsKey(name)) {
            error("Duplicate @ParameterType '" + name + "'", type);
            return;
        }
        TypeMirror targetMirror = dt.getTypeArguments().get(0);
        boolean publicAccessible = isPublicDiInstantiable(type);
        paramConverters.put(name, new ParameterConverterDecl(
                name,
                regexps,
                rawQualifiedTypeName(targetMirror),
                canonicalTypeKey(targetMirror),
                true,
                ClassName.get(type),
                "convert",
                false,
                true,
                publicAccessible,
                type));
    }

    private void extractParameterConverterMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenParamConverters.add("method:" + methodSignatureKey(owner, method))) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@ParameterType method must not be private", method);
            return;
        }
        ParameterTypePrism ann = ParameterTypePrism.getOptionalOn(method).orElse(null);
        if (ann == null) {
            return;
        }
        if (method.getParameters().isEmpty()
                || method.getParameters().size() > 2
                || !isStringType(method.getParameters().get(0).asType())
                || (method.getParameters().size() == 2 && !takesContextSecondParam(method))) {
            error("@ParameterType method must accept (String) or (String, Context)", method);
            return;
        }
        String name = ann.value().isEmpty() ? method.getSimpleName().toString() : ann.value();
        List<String> regexps = List.copyOf(ann.regexps());
        if (!validateRegexps(name, regexps, method)) {
            return;
        }
        if (paramConverters.containsKey(name)) {
            error("Duplicate @ParameterType '" + name + "'", method);
            return;
        }
        extractGlueClass(owner);
        boolean takesContext = takesContextSecondParam(method);
        TypeMirror returnMirror = method.getReturnType();
        boolean publicAccessible = isPublicMethod(owner, method);
        paramConverters.put(name, new ParameterConverterDecl(
                name,
                regexps,
                rawQualifiedTypeName(returnMirror),
                canonicalTypeKey(returnMirror),
                false,
                ClassName.get(owner),
                method.getSimpleName().toString(),
                method.getModifiers().contains(Modifier.STATIC),
                takesContext,
                publicAccessible,
                method));
    }

    private boolean validateRegexps(String name, List<String> regexps, Element element) {
        if (regexps.isEmpty() || regexps.stream().anyMatch(String::isBlank)) {
            error("@ParameterType '" + name + "' must declare at least one non-empty regexp", element);
            return false;
        }
        return true;
    }

    private void extractDataTableConverterClass(TypeElement type) {
        String qName = type.getQualifiedName().toString();
        if (!seenDataTableConverters.add("class:" + qName)) {
            return;
        }
        if (type.getModifiers().contains(Modifier.PRIVATE)) {
            error("@DataTableType class must not be private", type);
            return;
        }
        if (!hasAccessibleNoArgConstructor(type)) {
            error("@DataTableType class must declare a non-private no-arg constructor", type);
            return;
        }
        TypeMirror converterInterface = findSuperInterface(type, DataTableConverter.class.getName());
        if (!(converterInterface instanceof DeclaredType dt) || dt.getTypeArguments().isEmpty()) {
            error("@DataTableType class must implement DataTableConverter<T>", type);
            return;
        }
        TypeMirror targetMirror = dt.getTypeArguments().get(0);
        String targetKey = canonicalTypeKey(targetMirror);
        if (findDataTableConverter(targetKey) != null) {
            error("Duplicate @DataTableType converter for " + targetKey, type);
            return;
        }
        dataTableConverters.add(new DataTableConverterDecl(
                rawQualifiedTypeName(targetMirror),
                targetKey,
                true,
                ClassName.get(type),
                "convert",
                false,
                true,
                isPublicDiInstantiable(type),
                type));
    }

    private void extractDataTableConverterMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenDataTableConverters.add("method:" + methodSignatureKey(owner, method))) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@DataTableType method must not be private", method);
            return;
        }
        if (method.getParameters().isEmpty()
                || method.getParameters().size() > 2
                || !DataTable.class.getName().equals(rawQualifiedTypeName(method.getParameters().get(0).asType()))
                || (method.getParameters().size() == 2 && !takesContextSecondParam(method))) {
            error("@DataTableType method must accept (DataTable) or (DataTable, Context)", method);
            return;
        }
        TypeMirror returnMirror = method.getReturnType();
        String targetKey = canonicalTypeKey(returnMirror);
        if (findDataTableConverter(targetKey) != null) {
            error("Duplicate @DataTableType converter for " + targetKey, method);
            return;
        }
        extractGlueClass(owner);
        boolean takesContext = takesContextSecondParam(method);
        dataTableConverters.add(new DataTableConverterDecl(
                rawQualifiedTypeName(returnMirror),
                targetKey,
                false,
                ClassName.get(owner),
                method.getSimpleName().toString(),
                method.getModifiers().contains(Modifier.STATIC),
                takesContext,
                isPublicMethod(owner, method),
                method));
    }

    private void extractDocStringConverterClass(TypeElement type) {
        String qName = type.getQualifiedName().toString();
        if (!seenDocStringConverters.add("class:" + qName)) {
            return;
        }
        DocStringTypePrism ann = DocStringTypePrism.getOptionalOn(type).orElse(null);
        if (ann == null) {
            return;
        }
        if (type.getModifiers().contains(Modifier.PRIVATE)) {
            error("@DocStringType class must not be private", type);
            return;
        }
        if (!hasAccessibleNoArgConstructor(type)) {
            error("@DocStringType class must declare a non-private no-arg constructor", type);
            return;
        }
        TypeMirror converterInterface = findSuperInterface(type, DocStringConverter.class.getName());
        if (!(converterInterface instanceof DeclaredType dt) || dt.getTypeArguments().isEmpty()) {
            error("@DocStringType class must implement DocStringConverter<T>", type);
            return;
        }
        TypeMirror targetMirror = dt.getTypeArguments().get(0);
        String targetKey = canonicalTypeKey(targetMirror);
        List<String> contentTypes = normalizeContentTypes(ann.value());
        if (hasOverlappingDocStringContentType(contentTypes, targetKey)) {
            error("Duplicate @DocStringType converter for " + targetKey, type);
            return;
        }
        docStringConverters.add(new DocStringConverterDecl(
                contentTypes,
                rawQualifiedTypeName(targetMirror),
                targetKey,
                true,
                false,
                ClassName.get(type),
                "convert",
                false,
                true,
                isPublicDiInstantiable(type),
                type));
    }

    private void extractDocStringConverterMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenDocStringConverters.add("method:" + methodSignatureKey(owner, method))) {
            return;
        }
        DocStringTypePrism ann = DocStringTypePrism.getOptionalOn(method).orElse(null);
        if (ann == null) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@DocStringType method must not be private", method);
            return;
        }
        boolean takesDocString = !method.getParameters().isEmpty()
                && DocString.class.getName().equals(rawQualifiedTypeName(method.getParameters().get(0).asType()));
        boolean takesString = !method.getParameters().isEmpty()
                && isStringType(method.getParameters().get(0).asType());
        if (method.getParameters().isEmpty()
                || method.getParameters().size() > 2
                || (!takesDocString && !takesString)
                || (method.getParameters().size() == 2 && !takesContextSecondParam(method))) {
            error("@DocStringType method must accept (DocString/String) or (DocString/String, Context)", method);
            return;
        }
        TypeMirror returnMirror = method.getReturnType();
        String targetKey = canonicalTypeKey(returnMirror);
        List<String> contentTypes = normalizeContentTypes(ann.value());
        if (hasOverlappingDocStringContentType(contentTypes, targetKey)) {
            error("Duplicate @DocStringType converter for " + targetKey, method);
            return;
        }
        extractGlueClass(owner);
        boolean takesContext = takesContextSecondParam(method);
        docStringConverters.add(new DocStringConverterDecl(
                contentTypes,
                rawQualifiedTypeName(returnMirror),
                targetKey,
                false,
                takesString,
                ClassName.get(owner),
                method.getSimpleName().toString(),
                method.getModifiers().contains(Modifier.STATIC),
                takesContext,
                isPublicMethod(owner, method),
                method));
    }

    private static List<String> normalizeContentTypes(List<String> rawTypes) {
        List<String> normalized = new ArrayList<>();
        for (String raw : rawTypes) {
            if (raw != null && !raw.isBlank()) {
                String clean = raw.trim().toLowerCase(Locale.ROOT);
                if (!normalized.contains(clean)) {
                    normalized.add(clean);
                }
            }
        }
        return normalized.isEmpty() ? List.of() : List.copyOf(normalized);
    }

    private boolean hasOverlappingDocStringContentType(List<String> candidateTypes, String targetTypeKey) {
        for (DocStringConverterDecl existing : docStringConverters) {
            if (!existing.targetTypeKey().equals(targetTypeKey)) {
                continue;
            }
            if (existing.contentTypes().isEmpty() && candidateTypes.isEmpty()) {
                return true;
            }
            if (!existing.contentTypes().isEmpty() && !candidateTypes.isEmpty()) {
                for (String ct : candidateTypes) {
                    if (existing.contentTypes().contains(ct)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void extractStepMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenSteps.add(methodSignatureKey(owner, method))) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@Step method must not be private", method);
            return;
        }
        extractGlueClass(owner);
        List<StepPatternSpec> patterns = extractStepPatterns(method);
        if (patterns.isEmpty()) {
            return;
        }
        List<ParamDecl> params = parseCommonParameters(method);
        QueryAndTags queryAndTags = appendParamMetaTags(
                combine(extractInheritedWhereAndMetaTags(owner), extractWhereAndMetaTags(method)),
                params);
        ClassName ownerClass = ClassName.get(owner);
        boolean isStatic = method.getModifiers().contains(Modifier.STATIC);
        for (StepPatternSpec spec : patterns) {
            pendingSteps.add(new PendingStep(
                    method,
                    ownerClass,
                    method.getSimpleName().toString(),
                    isStatic,
                    spec.kind(),
                    spec.pattern(),
                    spec.description(),
                    params,
                    queryAndTags.whereQuery(),
                    queryAndTags.metaTags()));
        }
    }

    private void extractMiddlewareMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenMiddlewares.add(methodSignatureKey(owner, method))) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@Middleware method must not be private", method);
            return;
        }
        if (method.getModifiers().contains(Modifier.STATIC)) {
            error("@Middleware method must not be static", method);
            return;
        }
        List<MiddlewarePrism> bindings = MiddlewarePrism.getAllInstancesOn(method);
        if (bindings.isEmpty()) {
            return;
        }
        List<ParamDecl> params = parseCommonParameters(method);
        boolean hasInvocation = false;
        for (ParamDecl param : params) {
            switch (param.kind()) {
                case INVOCATION -> hasInvocation = true;
                case CONTEXT, OBJECT_FACTORY, FEATURE, SCENARIO, META_TAG -> {}
                default -> {
                    error("Unsupported @Middleware parameter '" + param.name()
                            + "' of type " + param.typeKey(), method);
                    return;
                }
            }
        }
        if (!hasInvocation) {
            error("@Middleware method must accept a parameter of type io.pickleflow.platform.api.Invocation", method);
            return;
        }
        for (MiddlewarePrism binding : bindings) {
            Middleware.Scope scope = Middleware.Scope.valueOf(binding.scope());
            for (ParamDecl param : params) {
                if (scope == Middleware.Scope.SUITE
                        && (param.kind() == ParamKind.FEATURE
                                || param.kind() == ParamKind.SCENARIO
                                || param.kind() == ParamKind.META_TAG)) {
                    error("@Middleware(scope = SUITE) cannot inject " + param.typeQualifiedName(), method);
                    return;
                }
                if ((scope == Middleware.Scope.FEATURE
                                || scope == Middleware.Scope.GROUP
                                || scope == Middleware.Scope.WORKER)
                        && param.kind() == ParamKind.SCENARIO) {
                    error("@Middleware(scope = " + scope + ") cannot inject Scenario", method);
                    return;
                }
            }
        }
        extractGlueClass(owner);
        QueryAndTags queryAndTags = appendParamMetaTags(
                combine(extractInheritedWhereAndMetaTags(owner), extractWhereAndMetaTags(method)),
                params);
        ClassName ownerClass = ClassName.get(owner);
        for (MiddlewarePrism binding : bindings) {
            middlewares.add(new MiddlewareDecl(
                    ownerClass,
                    method.getSimpleName().toString(),
                    Middleware.Scope.valueOf(binding.scope()),
                    binding.order(),
                    queryAndTags.whereQuery(),
                    queryAndTags.metaTags(),
                    params));
        }
    }

    private void extractOnEventMethod(ExecutableElement method) {
        TypeElement owner = enclosingType(method);
        if (owner == null) {
            return;
        }
        if (!seenOnEvents.add(methodSignatureKey(owner, method))) {
            return;
        }
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            error("@OnEvent method must not be private", method);
            return;
        }
        if (WherePrism.isPresent(method)) {
            error("@Where is not supported on @OnEvent methods", method);
            return;
        }
        List<OnEventPrism> bindings = OnEventPrism.getAllInstancesOn(method);
        if (bindings.isEmpty()) {
            return;
        }
        List<ParamDecl> params = parseCommonParameters(method);
        ClassName eventTypeClass = null;
        int eventParamCount = 0;
        List<? extends VariableElement> methodParams = method.getParameters();
        for (int i = 0; i < params.size(); i++) {
            ParamDecl param = params.get(i);
            switch (param.kind()) {
                case EVENT -> {
                    eventParamCount++;
                    TypeMirror mirror = methodParams.get(i).asType();
                    if (mirror instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
                        eventTypeClass = ClassName.get(te);
                    } else {
                        eventTypeClass = ClassName.bestGuess(param.typeQualifiedName());
                    }
                }
                case OBJECT_FACTORY -> {}
                default -> {
                    error("Unsupported @OnEvent parameter '" + param.name()
                            + "' of type " + param.typeKey(), method);
                    return;
                }
            }
        }
        if (eventTypeClass == null || eventParamCount != 1) {
            error("@OnEvent method must accept exactly one parameter implementing io.pickleflow.platform.api.Event",
                    method);
            return;
        }
        TypeMirror runtimeEx = elements.getTypeElement(RuntimeException.class.getName()).asType();
        TypeMirror errorType = elements.getTypeElement(Error.class.getName()).asType();
        for (TypeMirror thrown : method.getThrownTypes()) {
            if (!types.isAssignable(thrown, runtimeEx) && !types.isAssignable(thrown, errorType)) {
                error("@OnEvent method must not declare checked exception " + thrown, method);
                return;
            }
        }
        extractGlueClass(owner);
        ClassName ownerClass = ClassName.get(owner);
        boolean isStatic = method.getModifiers().contains(Modifier.STATIC);
        for (OnEventPrism binding : bindings) {
            onEvents.add(new OnEventDecl(
                    ownerClass,
                    method.getSimpleName().toString(),
                    isStatic,
                    eventTypeClass,
                    binding.order(),
                    params));
        }
    }

    private record StepPatternSpec(StepType.Kind kind, String pattern, String description) {}

    private List<StepPatternSpec> extractStepPatterns(ExecutableElement method) {
        List<StepPatternSpec> result = new ArrayList<>();
        for (StepPrism step : StepPrism.getAllInstancesOn(method)) {
            if (!step.value().isEmpty()) {
                result.add(new StepPatternSpec(
                        StepType.Kind.valueOf(step.kind()),
                        step.value(),
                        step.description()));
            }
        }
        // Inspect meta-annotated step annotations such as @Given("...") (including @Repeatable containers)
        for (AnnotationMirror mirror : method.getAnnotationMirrors()) {
            collectMetaStepMirror(mirror, result);
        }
        return result;
    }

    private void collectMetaStepMirror(AnnotationMirror mirror, List<StepPatternSpec> out) {
        Element annEl = mirror.getAnnotationType().asElement();
        if (!(annEl instanceof TypeElement annType)) {
            return;
        }
        String qName = annType.getQualifiedName().toString();
        if (Step.class.getName().equals(qName) || Step.List.class.getName().equals(qName)) {
            return;
        }
        StepPrism metaStep = StepPrism.getOptionalOn(annType).orElse(null);
        if (metaStep != null) {
            String value = annotationStringAttribute(mirror, "value");
            if (value == null || value.isEmpty()) {
                value = metaStep.value();
            }
            String description = annotationStringAttribute(mirror, "description");
            if (description == null || description.isEmpty()) {
                description = metaStep.description();
            }
            if (!value.isEmpty()) {
                out.add(new StepPatternSpec(StepType.Kind.valueOf(metaStep.kind()), value, description));
            }
            return;
        }
        for (var entry : mirror.getElementValues().entrySet()) {
            if ("value".equals(entry.getKey().getSimpleName().toString())
                    && entry.getValue().getValue() instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof AnnotationValue av && av.getValue() instanceof AnnotationMirror nestedMirror) {
                        collectMetaStepMirror(nestedMirror, out);
                    }
                }
            }
        }
    }

    private boolean hasMetaStepAnnotation(ExecutableElement method) {
        for (AnnotationMirror mirror : method.getAnnotationMirrors()) {
            if (isMetaStepMirror(mirror)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMetaStepMirror(AnnotationMirror mirror) {
        Element annEl = mirror.getAnnotationType().asElement();
        if (!(annEl instanceof TypeElement annType)) {
            return false;
        }
        if (StepPrism.isPresent(annType)) {
            return true;
        }
        for (var entry : mirror.getElementValues().entrySet()) {
            if ("value".equals(entry.getKey().getSimpleName().toString())
                    && entry.getValue().getValue() instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof AnnotationValue av
                            && av.getValue() instanceof AnnotationMirror nested
                            && nested.getAnnotationType().asElement() instanceof TypeElement nestedType
                            && StepPrism.isPresent(nestedType)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private List<ParamDecl> parseCommonParameters(ExecutableElement method) {
        TypeMirror eventType = elements.getTypeElement(Event.class.getName()).asType();
        List<ParamDecl> params = new ArrayList<>(method.getParameters().size());
        for (VariableElement param : method.getParameters()) {
            TypeMirror mirror = param.asType();
            String qType = rawQualifiedTypeName(mirror);
            String typeKey = canonicalTypeKey(mirror);
            TypeName typeName = TypeName.get(mirror);
            boolean isEnum = isEnumType(mirror);
            String paramName = param.getSimpleName().toString();

            if (Context.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.CONTEXT, 0, null, null));
            } else if (Invocation.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.INVOCATION, 0, null, null));
            } else if (ObjectFactory.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.OBJECT_FACTORY, 0, null, null));
            } else if (DataTable.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.DATA_TABLE, 0, null, null));
            } else if (DocString.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.DOC_STRING, 0, null, null));
            } else if (StepNode.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.STEP_NODE, 0, null, null));
            } else if (Scenario.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.SCENARIO, 0, null, null));
            } else if (Feature.class.getName().equals(qType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.FEATURE, 0, null, null));
            } else if (types.isAssignable(mirror, eventType)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.EVENT, 0, null, null));
            } else if (isMetaTagType(mirror)) {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, false, ParamKind.META_TAG, 0, null, qType));
            } else {
                params.add(new ParamDecl(paramName, qType, typeKey, typeName, isEnum, ParamKind.CAPTURE, 0, null, null));
            }
        }
        return List.copyOf(params);
    }

    private static boolean isEnumType(TypeMirror mirror) {
        return mirror instanceof DeclaredType dt
                && dt.asElement() instanceof TypeElement te
                && te.getKind() == ElementKind.ENUM;
    }

    private void validateGlueVisibility() {
        for (GlueClassDecl glueDecl : glueClasses.values()) {
            String key = glueDecl.className().canonicalName();
            if (!validatedGlueClasses.add(key)) {
                continue;
            }
            if (!requiresDiInstantiation(glueDecl.className())) {
                continue;
            }
            if (!(glueDecl.originatingElement() instanceof TypeElement type)) {
                continue;
            }
            if (!isPublicDiInstantiable(type)) {
                error("DI-managed @Glue class " + type.getQualifiedName()
                        + " must be public, non-abstract, and declare a public constructor "
                        + "(or make all its methods static)", type);
            }
        }
    }

    private static boolean isPublicMethod(TypeElement owner, ExecutableElement method) {
        return method.getModifiers().contains(Modifier.PUBLIC) && isPublicHierarchy(owner);
    }

    private static boolean isPublicHierarchy(TypeElement type) {
        for (Element current = type; current instanceof TypeElement te; current = current.getEnclosingElement()) {
            if (!te.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }
            if (current.getEnclosingElement() instanceof TypeElement && !te.getModifiers().contains(Modifier.STATIC)) {
                return false;
            }
        }
        return true;
    }

    private boolean requiresDiInstantiation(ClassName ownerClass) {
        boolean hasAnyMember = false;
        for (MiddlewareDecl mw : middlewares) {
            if (mw.ownerClass().equals(ownerClass)) {
                return true;
            }
        }
        for (StepDecl step : steps) {
            if (step.ownerClass().equals(ownerClass)) {
                hasAnyMember = true;
                if (!step.isStatic()) {
                    return true;
                }
            }
        }
        for (OnEventDecl listener : onEvents) {
            if (listener.ownerClass().equals(ownerClass)) {
                hasAnyMember = true;
                if (!listener.isStatic()) {
                    return true;
                }
            }
        }
        for (ParameterConverterDecl conv : paramConverters.values()) {
            if (conv.ownerClass().equals(ownerClass)) {
                hasAnyMember = true;
                if (!conv.isStatic()) {
                    return true;
                }
            }
        }
        for (DataTableConverterDecl conv : dataTableConverters) {
            if (conv.ownerClass().equals(ownerClass)) {
                hasAnyMember = true;
                if (!conv.isStatic()) {
                    return true;
                }
            }
        }
        for (DocStringConverterDecl conv : docStringConverters) {
            if (conv.ownerClass().equals(ownerClass)) {
                hasAnyMember = true;
                if (!conv.isStatic()) {
                    return true;
                }
            }
        }
        return !hasAnyMember;
    }

    private static boolean isPublicDiInstantiable(TypeElement type) {
        if (type.getModifiers().contains(Modifier.ABSTRACT)
                || type.getKind().isInterface()) {
            return false;
        }
        for (Element current = type; current instanceof TypeElement te; current = current.getEnclosingElement()) {
            if (!te.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }
            if (!te.equals(type) && current.getEnclosingElement() instanceof TypeElement && !te.getModifiers().contains(Modifier.STATIC)) {
                return false;
            }
        }
        if (type.getEnclosingElement() instanceof TypeElement && !type.getModifiers().contains(Modifier.STATIC)) {
            return false;
        }
        List<ExecutableElement> constructors = ElementFilter.constructorsIn(type.getEnclosedElements());
        if (constructors.isEmpty()) {
            return true;
        }
        for (ExecutableElement ctor : constructors) {
            if (ctor.getModifiers().contains(Modifier.PUBLIC)) {
                return true;
            }
        }
        return false;
    }

    private boolean isMetaTagType(TypeMirror mirror) {
        if (mirror instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
            if (MetaPrism.isPresent(te)) {
                extractMetaTag(te);
                return true;
            }
        }
        return false;
    }

    private QueryAndTags extractInheritedWhereAndMetaTags(TypeElement owner) {
        QueryAndTags combined = extractWhereAndMetaTags(elements.getPackageOf(owner));
        List<TypeElement> hierarchy = new ArrayList<>();
        for (Element current = owner; current instanceof TypeElement te; current = current.getEnclosingElement()) {
            hierarchy.add(te);
        }
        for (int i = hierarchy.size() - 1; i >= 0; i--) {
            combined = combine(combined, extractWhereAndMetaTags(hierarchy.get(i)));
        }
        return combined;
    }

    private QueryAndTags appendParamMetaTags(QueryAndTags base, List<ParamDecl> params) {
        QueryAndTags current = base;
        for (ParamDecl param : params) {
            if (param.kind() != ParamKind.META_TAG || param.metaTagQualifiedName() == null) {
                continue;
            }
            String metaQName = param.metaTagQualifiedName();
            if (current.metaTags().contains(metaQName)) {
                continue;
            }
            MetaTagDecl meta = metaTags.get(metaQName);
            String impliedWhere = meta != null && (current.whereQuery() == null || !containsTagReference(current.whereQuery(), meta))
                    ? metaTagQuery(meta)
                    : null;
            current = combine(current, new QueryAndTags(impliedWhere, List.of(metaQName)));
        }
        return current;
    }

    static String metaTagQuery(MetaTagDecl meta) {
        if (meta.aliases().isEmpty()) {
            return "@" + meta.tagName();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("(@").append(meta.tagName());
        for (String alias : meta.aliases()) {
            sb.append(" OR @").append(alias);
        }
        return sb.append(')').toString();
    }

    private static boolean containsTagReference(String query, MetaTagDecl meta) {
        if (containsSingleTagName(query, meta.tagName())) {
            return true;
        }
        for (String alias : meta.aliases()) {
            if (containsSingleTagName(query, alias)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsSingleTagName(String query, String tagName) {
        String needle = "@" + tagName;
        int idx = 0;
        while ((idx = query.indexOf(needle, idx)) >= 0) {
            int end = idx + needle.length();
            if (end == query.length() || !isQueryTagChar(query.charAt(end))) {
                return true;
            }
            idx = end;
        }
        return false;
    }

    private static boolean isQueryTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    private QueryAndTags extractWhereAndMetaTags(Element element) {
        List<String> whereParts = new ArrayList<>();
        List<String> tags = new ArrayList<>();

        WherePrism directWhere = WherePrism.getOptionalOn(element).orElse(null);
        if (directWhere != null && !directWhere.value().isBlank()) {
            validateWhere(directWhere.value(), element);
            whereParts.add(directWhere.value().trim());
        }

        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            Element annEl = mirror.getAnnotationType().asElement();
            if (!(annEl instanceof TypeElement annType)) {
                continue;
            }
            if (Where.class.getName().equals(annType.getQualifiedName().toString())) {
                continue;
            }
            WherePrism metaWhere = WherePrism.getOptionalOn(annType).orElse(null);
            if (metaWhere != null && !metaWhere.value().isBlank()) {
                validateWhere(metaWhere.value(), element);
                whereParts.add(metaWhere.value().trim());
            }
            if (MetaPrism.isPresent(annType)) {
                extractMetaTag(annType);
                String metaQName = annType.getQualifiedName().toString();
                tags.add(metaQName);
                MetaTagDecl metaDecl = metaTags.get(metaQName);
                if (metaDecl != null) {
                    whereParts.add(metaTagQuery(metaDecl));
                }
            }
        }

        if (whereParts.isEmpty()) {
            return new QueryAndTags(null, List.copyOf(tags));
        }
        if (whereParts.size() == 1) {
            return new QueryAndTags(whereParts.get(0), List.copyOf(tags));
        }
        StringBuilder combined = new StringBuilder();
        for (int i = 0; i < whereParts.size(); i++) {
            if (i > 0) {
                combined.append(" AND ");
            }
            combined.append('(').append(whereParts.get(i)).append(')');
        }
        return new QueryAndTags(combined.toString(), List.copyOf(tags));
    }

    private void validateWhere(String query, Element element) {
        try {
            Queries.parse(query);
        } catch (QuerySyntaxException e) {
            error("Invalid @Where query '" + query + "': " + e.getMessage(), element);
        }
    }

    private void error(String message, Element element) {
        hasErrors = true;
        messager.printMessage(Diagnostic.Kind.ERROR, message, element);
    }

    private static QueryAndTags combine(QueryAndTags a, QueryAndTags b) {
        String mergedWhere;
        if (a.whereQuery() == null) {
            mergedWhere = b.whereQuery();
        } else if (b.whereQuery() == null) {
            mergedWhere = a.whereQuery();
        } else {
            mergedWhere = "(" + a.whereQuery() + ") AND (" + b.whereQuery() + ")";
        }
        List<String> mergedTags = new ArrayList<>(a.metaTags());
        for (String t : b.metaTags()) {
            if (!mergedTags.contains(t)) {
                mergedTags.add(t);
            }
        }
        return new QueryAndTags(mergedWhere, List.copyOf(mergedTags));
    }

    private boolean isInScanPackage(String pkgName) {
        for (ScanPkg scan : scanPackages) {
            if (pkgName.equals(scan.packageName())) {
                return true;
            }
            if (scan.recursive() && pkgName.startsWith(scan.packageName() + ".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAccessibleNoArgConstructor(TypeElement type) {
        List<ExecutableElement> constructors = ElementFilter.constructorsIn(type.getEnclosedElements());
        if (constructors.isEmpty()) {
            return true;
        }
        for (ExecutableElement ctor : constructors) {
            if (ctor.getParameters().isEmpty() && !ctor.getModifiers().contains(Modifier.PRIVATE)) {
                return true;
            }
        }
        return false;
    }

    private String methodSignatureKey(TypeElement owner, ExecutableElement method) {
        StringBuilder sb = new StringBuilder();
        sb.append(owner.getQualifiedName()).append('#').append(method.getSimpleName()).append('(');
        List<? extends VariableElement> params = method.getParameters();
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(canonicalTypeKey(params.get(i).asType()));
        }
        sb.append(')');
        return sb.toString();
    }

    private boolean takesContextSecondParam(ExecutableElement method) {
        List<? extends VariableElement> params = method.getParameters();
        return params.size() == 2 && Context.class.getName().equals(rawQualifiedTypeName(params.get(1).asType()));
    }

    private boolean isStringType(TypeMirror mirror) {
        return "java.lang.String".equals(rawQualifiedTypeName(mirror));
    }

    private @Nullable TypeMirror findSuperInterface(TypeElement type, String interfaceName) {
        for (TypeMirror iface : type.getInterfaces()) {
            if (iface instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
                if (interfaceName.equals(te.getQualifiedName().toString())) {
                    return iface;
                }
                TypeMirror nested = findSuperInterface(te, interfaceName);
                if (nested != null) {
                    return nested;
                }
            }
        }
        TypeMirror superClass = type.getSuperclass();
        if (superClass instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
            return findSuperInterface(te, interfaceName);
        }
        return null;
    }

    private static @Nullable String annotationStringAttribute(AnnotationMirror mirror, String attrName) {
        for (var entry : mirror.getElementValues().entrySet()) {
            if (attrName.equals(entry.getKey().getSimpleName().toString())) {
                Object val = entry.getValue().getValue();
                return val != null ? String.valueOf(val) : null;
            }
        }
        return null;
    }

    private String packageName(Element element) {
        return elements.getPackageOf(element).getQualifiedName().toString();
    }

    private static @Nullable TypeElement enclosingType(ExecutableElement method) {
        Element enclosing = method.getEnclosingElement();
        return enclosing instanceof TypeElement te ? te : null;
    }

    private String canonicalTypeKey(TypeMirror mirror) {
        return switch (mirror.getKind()) {
            case BOOLEAN -> "boolean";
            case BYTE -> "byte";
            case SHORT -> "short";
            case INT -> "int";
            case LONG -> "long";
            case FLOAT -> "float";
            case DOUBLE -> "double";
            case CHAR -> "char";
            case VOID -> "void";
            case ARRAY -> canonicalTypeKey(((ArrayType) mirror).getComponentType()) + "[]";
            case DECLARED -> {
                DeclaredType dt = (DeclaredType) mirror;
                String base = dt.asElement() instanceof TypeElement te
                        ? te.getQualifiedName().toString()
                        : dt.toString();
                List<? extends TypeMirror> args = dt.getTypeArguments();
                if (args.isEmpty()) {
                    yield base;
                }
                StringBuilder sb = new StringBuilder(base).append('<');
                for (int i = 0; i < args.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(canonicalTypeKey(args.get(i)));
                }
                sb.append('>');
                yield sb.toString();
            }
            case WILDCARD -> {
                WildcardType wt = (WildcardType) mirror;
                if (wt.getExtendsBound() != null) {
                    yield "? extends " + canonicalTypeKey(wt.getExtendsBound());
                }
                if (wt.getSuperBound() != null) {
                    yield "? super " + canonicalTypeKey(wt.getSuperBound());
                }
                yield "?";
            }
            default -> types.erasure(mirror).toString();
        };
    }

    private String rawQualifiedTypeName(TypeMirror mirror) {
        return switch (mirror.getKind()) {
            case BOOLEAN -> "boolean";
            case BYTE -> "byte";
            case SHORT -> "short";
            case INT -> "int";
            case LONG -> "long";
            case FLOAT -> "float";
            case DOUBLE -> "double";
            case CHAR -> "char";
            case VOID -> "void";
            case ARRAY -> rawQualifiedTypeName(((ArrayType) mirror).getComponentType()) + "[]";
            case DECLARED -> {
                DeclaredType dt = (DeclaredType) mirror;
                if (dt.asElement() instanceof TypeElement te) {
                    yield te.getQualifiedName().toString();
                }
                yield dt.toString();
            }
            default -> types.erasure(mirror).toString();
        };
    }
}
