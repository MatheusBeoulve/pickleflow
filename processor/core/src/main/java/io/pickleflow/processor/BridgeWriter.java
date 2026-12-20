package io.pickleflow.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.processor.GlueReader.Conversion;
import io.pickleflow.processor.GlueReader.Converter;
import io.pickleflow.processor.GlueReader.DocConversion;
import io.pickleflow.processor.GlueReader.GlueStep;
import io.pickleflow.processor.GlueReader.TableConversion;
import io.pickleflow.processor.api.GlueSource;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import java.lang.reflect.Type;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes the bridge of a glue class: a public class in the glue's package whose static methods call its step methods,
 * converting a step's captured values (given as text) and its table or DocString, and its converter methods, for the
 * bridges of other glue. Each runs on the glue object of the lifetime it is given. Glue methods and classes may be
 * package-private; only the bridge is public.
 */
final class BridgeWriter {

    private static final ClassName DATA_TABLE = ClassName.bestGuess(GlueReader.DATA_TABLE);
    private static final ClassName DOC_STRING = ClassName.bestGuess(GlueReader.DOC_STRING);

    private final Types types;

    BridgeWriter(Types types) {
        this.types = types;
    }

    /**
     * @param owner the glue class
     * @return the bridge's name, such as {@code com.acme.Outer_Inner__PickleFlow} for {@code com.acme.Outer.Inner}
     */
    static ClassName bridgeName(TypeElement owner) {
        List<String> names = new ArrayList<>();
        Element element = owner;
        while (element instanceof TypeElement type) {
            names.add(0, type.getSimpleName().toString());
            element = element.getEnclosingElement();
        }
        String packageName = element instanceof PackageElement pkg ? pkg.getQualifiedName().toString() : "";
        return ClassName.get(packageName, String.join("_", names) + "__PickleFlow");
    }

    /**
     * @param owner      the glue class
     * @param steps      its step definitions
     * @param converters its converters
     * @param arounds    its around methods
     * @param observers  its observer methods
     * @return the bridge's source
     */
    JavaFile write(TypeElement owner, List<GlueStep> steps, List<Converter> converters,
                   List<GlueReader.GlueAround> arounds, List<GlueReader.GlueObserver> observers) {
        ClassName bridge = bridgeName(owner);
        ClassName glue = ClassName.get(owner);
        TypeSpec.Builder type = TypeSpec.classBuilder(bridge)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addJavadoc("Calls the glue methods of {@link $T}, for the specifications PickleFlow generates.\n",
                        glue)
                .addOriginatingElement(owner)
                .addField(FieldSpec.builder(ParameterizedTypeName.get(ClassName.get(Class.class),
                                WildcardTypeName.subtypeOf(Object.class)), "GLUE",
                                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                        .addJavadoc("The glue class, for its specifications' {@code glue()}.\n")
                        .initializer("$T.class", glue)
                        .build())
                .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
        for (Converter converter : converters) {
            if (converter.kind() == GlueReader.ConverterKind.PARAMETER_TYPE
                    && converter.method().getParameters().size() > 1) {
                String regexp = Objects.requireNonNull(converter.parameterType()).regexps().get(0);
                type.addField(FieldSpec.builder(Pattern.class, patternField(converter.bridgeMethod()),
                                Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                        .initializer("$T.compile($S)", Pattern.class, regexp)
                        .build());
            }
            type.addMethod(converter(glue, converter));
        }
        for (GlueReader.GlueAround around : arounds) {
            type.addMethod(aroundMethod(glue, around));
            if (around.scope().equals(GlueReader.RUN)) {
                String name = around.method().getSimpleName().toString();
                // one instance, however many compilations' run hooks list it: the run uses it once
                type.addField(FieldSpec.builder(Middleware.class, hookField(around.bridgeMethod()),
                                Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                        .addJavadoc("The run around {@code $N}, for the run hooks.\n", name)
                        .initializer("$T::$N", bridge, around.bridgeMethod())
                        .build());
            }
        }
        for (GlueReader.GlueObserver observer : observers) {
            type.addMethod(observer(glue, observer)).addField(observerField(bridge, glue, observer));
        }
        boolean parameterTypes = false;
        for (GlueStep step : steps) {
            if (step.needsParameterTypes()) {
                parameterTypes = true;
                type.addField(FieldSpec.builder(ArrayTypeName.of(Type.class), typesField(step),
                                Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                        .initializer("parameterTypes($T.class, $S$L)", glue, step.method().getSimpleName(),
                                erasures(step.method()))
                        .build());
            }
            switch (step.block()) {
                case NONE -> type.addMethod(step(glue, step, null));
                case DATA_TABLE -> type.addMethod(step(glue, step, DATA_TABLE));
                case DOC_STRING -> type.addMethod(step(glue, step, DOC_STRING));
                case ANY -> type.addMethod(step(glue, step, DATA_TABLE)).addMethod(step(glue, step, DOC_STRING));
            }
        }
        if (parameterTypes) {
            type.addMethod(MethodSpec.methodBuilder("parameterTypes")
                    .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                    .returns(ArrayTypeName.of(Type.class))
                    .addParameter(ParameterizedTypeName.get(ClassName.get(Class.class),
                            WildcardTypeName.subtypeOf(Object.class)), "owner")
                    .addParameter(String.class, "name")
                    .addParameter(ArrayTypeName.of(ParameterizedTypeName.get(ClassName.get(Class.class),
                            WildcardTypeName.subtypeOf(Object.class))), "parameters")
                    .varargs()
                    .beginControlFlow("try")
                    .addStatement("return owner.getDeclaredMethod(name, parameters).getGenericParameterTypes()")
                    .nextControlFlow("catch ($T e)", NoSuchMethodException.class)
                    .addStatement("throw new $T(e)", IllegalStateException.class)
                    .endControlFlow()
                    .build());
        }
        return JavaFile.builder(bridge.packageName(), type.build())
                .addFileComment("Generated by PickleFlow; do not edit.")
                .skipJavaLangImports(true)
                .build();
    }

    private static MethodSpec aroundMethod(ClassName glue, GlueReader.GlueAround around) {
        MethodSpec.Builder method = MethodSpec.methodBuilder(around.bridgeMethod())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addException(Throwable.class)
                .addParameter(Execution.class, "execution");
        String name = around.method().getSimpleName().toString();
        CodeBlock target = around.isStatic()
                ? CodeBlock.of("$T", glue)
                : CodeBlock.of("execution.lifetime().getInstance($T.class)", glue);
        switch (around.phase()) {
            case AROUND -> method.addStatement("$L.$N(execution)", target, name);
            case BEFORE -> {
                method.addStatement("$L.$N($L)", target, name, hookArg(around.parameter(), null));
                method.addStatement("execution.proceed()");
            }
            case AFTER -> {
                if (around.parameter() instanceof GlueSource.HookParameter.Adapted adapted
                        && adapted.receivesFailure()) {
                    method.addStatement("$T failure = null", Throwable.class)
                            .beginControlFlow("try")
                            .addStatement("execution.proceed()")
                            .nextControlFlow("catch ($T thrown)", Throwable.class)
                            .addStatement("failure = thrown")
                            .addStatement("throw thrown")
                            .nextControlFlow("finally")
                            .addStatement("$L.$N($L)", target, name, hookArg(around.parameter(), "failure"))
                            .endControlFlow();
                } else {
                    method.beginControlFlow("try")
                            .addStatement("execution.proceed()")
                            .nextControlFlow("finally")
                            .addStatement("$L.$N($L)", target, name, hookArg(around.parameter(), null))
                            .endControlFlow();
                }
            }
        }
        return method.build();
    }

    private static CodeBlock hookArg(GlueSource.HookParameter parameter, @Nullable String failureVar) {
        return switch (parameter) {
            case GlueSource.HookParameter.None ignored -> CodeBlock.of("");
            case GlueSource.HookParameter.ExecutionParameter ignored -> CodeBlock.of("execution");
            case GlueSource.HookParameter.Adapted adapted -> {
                ClassName adapter = ClassName.bestGuess(adapted.adapterClass());
                yield adapted.receivesFailure() && failureVar != null
                        ? CodeBlock.of("$T.$N(execution, $N)", adapter, adapted.adapterMethod(), failureVar)
                        : CodeBlock.of("$T.$N(execution)", adapter, adapted.adapterMethod());
            }
        };
    }

    /**
     * @param bridgeMethod the bridge method of a run around or an observer
     * @return the name of the bridge's field holding its hook
     */
    static String hookField(String bridgeMethod) {
        return "HOOK_" + bridgeMethod;
    }

    /** Calls an observer method with an event of its type, on the glue object unless the method is static. */
    private static MethodSpec observer(ClassName glue, GlueReader.GlueObserver observer) {
        TypeName event = TypeName.get(observer.event());
        MethodSpec.Builder method = MethodSpec.methodBuilder(observer.bridgeMethod())
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .addException(Throwable.class);
        if (!observer.isStatic()) {
            method.addParameter(glue, "glue");
        }
        method.addParameter(Event.class, "event");
        String name = observer.method().getSimpleName().toString();
        CodeBlock target = observer.isStatic() ? CodeBlock.of("$T", glue) : CodeBlock.of("glue");
        String eventType = ElementAnnotations.erased(observer.event());
        if (eventType.equals(Object.class.getName()) || eventType.equals(Event.class.getName())) {
            method.addStatement("$L.$N(event)", target, name);
        } else {
            method.beginControlFlow("if (event instanceof $T observed)", event)
                    .addStatement("$L.$N(observed)", target, name)
                    .endControlFlow();
        }
        return method.build();
    }

    /**
     * The observer's hook: made from the run's lifetime, it takes the glue object from it once, and lets what the
     * method throws reach the run's listeners, which report it.
     */
    private static FieldSpec observerField(ClassName bridge, ClassName glue, GlueReader.GlueObserver observer) {
        CodeBlock.Builder factory = CodeBlock.builder().add("lifetime -> {\n$>");
        if (!observer.isStatic()) {
            factory.addStatement("$T glue = lifetime.getInstance($T.class)", glue, glue);
        }
        factory.add("return event -> {\n$>")
                .beginControlFlow("try")
                .addStatement("$T.$N($Levent)", bridge, observer.bridgeMethod(), observer.isStatic() ? "" : "glue, ")
                .nextControlFlow("catch ($T | $T e)", RuntimeException.class, Error.class)
                .addStatement("throw e")
                .nextControlFlow("catch ($T e)", Throwable.class)
                .addStatement("throw new $T(e)", UndeclaredThrowableException.class)
                .endControlFlow()
                .add("$<};\n$<}");
        return FieldSpec.builder(ParameterizedTypeName.get(ClassName.get(Function.class), ClassName.get(Lifetime.class),
                                ClassName.get(EventListener.class)), hookField(observer.bridgeMethod()),
                        Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                .addJavadoc("The observer {@code $N}, for the run hooks.\n", observer.method().getSimpleName())
                .initializer(factory.build())
                .build();
    }

    // ------------------------------------------------------------------------------------------------
    // Converters
    // ------------------------------------------------------------------------------------------------

    private MethodSpec converter(ClassName glue, Converter converter) {
        MethodSpec.Builder method = MethodSpec.methodBuilder(converter.bridgeMethod())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addException(Throwable.class)
                .returns(typeName(converter.type()))
                .addParameter(Lifetime.class, "lifetime");
        String name = converter.method().getSimpleName().toString();
        if (converter.kind() == GlueReader.ConverterKind.DATA_TABLE_TYPE) {
            method.addParameter(DATA_TABLE, "table");
            switch (converter.dataTableInput()) {
                case GlueSource.DataTableInput.PickleFlowTable ignored ->
                        addConverterReturn(method, glue, name, converter.isStatic(), CodeBlock.of("table"));
                case GlueSource.DataTableInput.AdaptedTable adapted -> {
                    ClassName adapter = ClassName.bestGuess(adapted.adapter().adapterClass());
                    addConverterReturn(method, glue, name, converter.isStatic(),
                            CodeBlock.of("$T.$N(table)", adapter, adapted.adapter().adapterMethod()));
                }
                case GlueSource.DataTableInput.EntryMap ignored -> addMappedTableConverter(method, glue, converter, name,
                        ParameterizedTypeName.get(Map.class, String.class, String.class), "asMaps");
                case GlueSource.DataTableInput.RowList ignored -> addMappedTableConverter(method, glue, converter, name,
                        ParameterizedTypeName.get(List.class, String.class), "asLists");
                case GlueSource.DataTableInput.CellList ignored -> addCellListConverter(method, glue, converter, name);
            }
            return method.build();
        }
        switch (converter.kind()) {
            case PARAMETER_TYPE -> {
                method.addParameter(String.class, "value");
                int paramCount = converter.method().getParameters().size();
                if (paramCount > 1) {
                    String field = patternField(converter.bridgeMethod());
                    method.addStatement("$T matcher = $N.matcher(value)", Matcher.class, field);
                    method.beginControlFlow("if (!matcher.matches())");
                    method.addStatement(
                            "throw new $T($S + value + $S + $N.pattern())",
                            IllegalArgumentException.class, "Parameter value '", "' did not match ", field);
                    method.endControlFlow();
                    String regexp = Objects.requireNonNull(converter.parameterType()).regexps().get(0);
                    List<Integer> outerGroups = outermostCapturingGroups(regexp);
                    List<CodeBlock> groups = new ArrayList<>(paramCount);
                    for (int i = 0; i < paramCount; i++) {
                        int groupIndex = i < outerGroups.size() ? outerGroups.get(i) : i + 1;
                        groups.add(CodeBlock.of("matcher.group($L)", groupIndex));
                    }
                    addConverterReturn(method, glue, name, converter.isStatic(), CodeBlock.join(groups, ", "));
                    return method.build();
                }
                addConverterReturn(method, glue, name, converter.isStatic(), CodeBlock.of("value"));
            }
            case DATA_TABLE_TYPE -> throw new AssertionError();
            case DOC_STRING_TYPE -> {
                method.addParameter(String.class, "body");
                addConverterReturn(method, glue, name, converter.isStatic(), CodeBlock.of("body"));
            }
            case DEFAULT -> {
                method.addParameter(Object.class, "from").addParameter(Type.class, "to");
                GlueSource.TypeAdapter adapter = converter.defaultAdapter();
                if (adapter != null) {
                    ClassName adapterClass = ClassName.bestGuess(adapter.adapterClass());
                    if (converter.isStatic()) {
                        method.addStatement("return $T.$N($T::$N, from, to)", adapterClass, adapter.adapterMethod(),
                                glue, name);
                    } else {
                        method.addStatement("$T instance = lifetime.getInstance($T.class)", glue, glue);
                        method.addStatement("return $T.$N(instance::$N, from, to)", adapterClass,
                                adapter.adapterMethod(), name);
                    }
                    return method.build();
                }
                addConverterReturn(method, glue, name, converter.isStatic(), CodeBlock.of("from, to"));
            }
        }
        return method.build();
    }

    private static void addConverterReturn(MethodSpec.Builder method, ClassName glue, String name, boolean isStatic,
                                           CodeBlock argument) {
        if (isStatic) {
            method.addStatement("return $T.$N($L)", glue, name, argument);
        } else {
            method.addStatement("return lifetime.getInstance($T.class).$N($L)", glue, name, argument);
        }
    }

    private void addMappedTableConverter(MethodSpec.Builder method, ClassName glue, Converter converter, String name,
                                         TypeName rowType, String tableMethod) {
        TypeMirror rawElement = converter.method().getReturnType();
        TypeMirror elementMirror = rawElement.getKind().isPrimitive()
                ? types.boxedClass((PrimitiveType) rawElement).asType()
                : rawElement;
        TypeName elementType = typeName(elementMirror);
        method.addStatement("$T result = new $T<>()", ParameterizedTypeName.get(ClassName.get(List.class), elementType),
                ArrayList.class);
        if (!converter.isStatic()) {
            method.addStatement("$T instance = lifetime.getInstance($T.class)", glue, glue);
        }
        method.beginControlFlow("for ($T row : table.$N())", rowType, tableMethod);
        if (converter.isStatic()) {
            method.addStatement("result.add($T.$N(row))", glue, name);
        } else {
            method.addStatement("result.add(instance.$N(row))", name);
        }
        method.endControlFlow();
        method.addStatement("return $T.unmodifiableList(result)", Collections.class);
    }

    private void addCellListConverter(MethodSpec.Builder method, ClassName glue, Converter converter, String name) {
        TypeMirror rawElement = converter.method().getReturnType();
        TypeMirror elementMirror = rawElement.getKind().isPrimitive()
                ? types.boxedClass((PrimitiveType) rawElement).asType()
                : rawElement;
        TypeName elementType = typeName(elementMirror);
        method.addStatement("$T result = new $T<>()", ParameterizedTypeName.get(ClassName.get(List.class), elementType),
                ArrayList.class);
        if (!converter.isStatic()) {
            method.addStatement("$T instance = lifetime.getInstance($T.class)", glue, glue);
        }
        method.beginControlFlow("for ($T row : table.asLists())",
                ParameterizedTypeName.get(List.class, String.class));
        method.beginControlFlow("for ($T cell : row)", String.class);
        if (converter.isStatic()) {
            method.addStatement("result.add($T.$N(cell))", glue, name);
        } else {
            method.addStatement("result.add(instance.$N(cell))", name);
        }
        method.endControlFlow();
        method.endControlFlow();
        method.addStatement("return $T.unmodifiableList(result)", Collections.class);
    }

    // ------------------------------------------------------------------------------------------------
    // Steps
    // ------------------------------------------------------------------------------------------------

    /** The bridge method of {@code step} taking {@code block}, the table or DocString class, or nothing. */
    private MethodSpec step(ClassName glue, GlueStep step, @Nullable ClassName block) {
        MethodSpec.Builder method = MethodSpec.methodBuilder(step.bridgeMethod())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addException(Throwable.class)
                .addParameter(Lifetime.class, "lifetime");
        List<? extends VariableElement> parameters = step.method().getParameters();
        List<CodeBlock> arguments = new ArrayList<>();
        boolean unchecked = false;
        for (int i = 0; i < step.conversions().size(); i++) {
            String value = "value" + i;
            method.addParameter(String.class, value);
            Conversion conversion = step.conversions().get(i);
            TypeMirror type = parameters.get(i).asType();
            unchecked |= conversion instanceof Conversion.Defaulted;
            arguments.add(switch (conversion) {
                case Conversion.Raw raw -> CodeBlock.of("$N", value);
                case Conversion.Parsed parsed -> type.getKind().isPrimitive()
                        ? CodeBlock.of("$L($N)", parsed.call(), value)
                        : CodeBlock.of("$N == null ? null : $L($N)", value, parsed.call(), value);
                case Conversion.Converted converted -> CodeBlock.of("$T.$N(lifetime, $N)",
                        bridgeName(converted.converter().owner()), converted.converter().bridgeMethod(), value);
                case Conversion.Defaulted defaulted -> defaulted(defaulted.converter(), CodeBlock.of("$N", value),
                        type, step, defaulted.parameter());
            });
        }
        if (block != null) {
            int last = parameters.size() - 1;
            TypeMirror type = parameters.get(last).asType();
            if (block.equals(DATA_TABLE)) {
                method.addParameter(DATA_TABLE, "table");
                TableConversion table = step.table();
                Converter converter = table != null ? table.converter() : null;
                Converter defaultConverter = table != null ? table.defaultConverter() : null;
                GlueSource.TypeAdapter tableAdapter = table != null ? table.adapter() : null;
                CodeBlock source = table != null && table.transpose() ? CodeBlock.of("table.transpose()")
                        : CodeBlock.of("table");
                if (converter != null) {
                    arguments.add(CodeBlock.of("$T.$N(lifetime, $L)", bridgeName(converter.owner()),
                            converter.bridgeMethod(), source));
                } else if (defaultConverter != null) {
                    unchecked = true;
                    arguments.add(defaulted(defaultConverter, source, type, step, last));
                } else if (tableAdapter != null) {
                    arguments.add(CodeBlock.of("$T.$N($L)", ClassName.bestGuess(tableAdapter.adapterClass()),
                            tableAdapter.adapterMethod(), source));
                } else {
                    arguments.add(source);
                }
            } else {
                method.addParameter(DOC_STRING, "docString");
                DocConversion docString = step.docString();
                if (docString != null && docString.adapter() != null) {
                    GlueSource.TypeAdapter docAdapter = docString.adapter();
                    arguments.add(CodeBlock.of("$T.$N(docString)", ClassName.bestGuess(docAdapter.adapterClass()),
                            docAdapter.adapterMethod()));
                } else if (docString == null || docString.asIs()) {
                    arguments.add(CodeBlock.of("docString"));
                } else {
                    unchecked |= docString.defaultConverter() != null;
                    method.addCode(docStringConversion(docString, type, step, last));
                    arguments.add(CodeBlock.of("converted"));
                }
            }
        }
        if (unchecked) {
            method.addAnnotation(AnnotationSpec.builder(SuppressWarnings.class)
                    .addMember("value", "$S", "unchecked")
                    .build());
        }
        CodeBlock call = CodeBlock.join(arguments, ", ");
        String name = step.method().getSimpleName().toString();
        if (step.isStatic()) {
            method.addStatement("$T.$N($L)", glue, name, call);
        } else {
            method.addStatement("lifetime.getInstance($T.class).$N($L)", glue, name, call);
        }
        return method.build();
    }

    /**
     * Declares {@code converted}: the DocString's body through the {@code @DocStringType} of its content type, else
     * the DocString through the default converter, else an {@link IllegalArgumentException}.
     */
    private CodeBlock docStringConversion(DocConversion docString, TypeMirror type, GlueStep step, int parameter) {
        CodeBlock.Builder code = CodeBlock.builder().addStatement("$T converted", typeName(type));
        Converter defaultConverter = docString.defaultConverter();
        if (docString.converters().isEmpty()) {
            return code.addStatement("converted = $L", defaulted(Objects.requireNonNull(defaultConverter),
                    CodeBlock.of("docString"), type, step, parameter)).build();
        }
        code.addStatement("$T contentType = docString.contentType() == null ? \"\" : "
                + "docString.contentType().strip()", String.class);
        boolean first = true;
        for (Converter converter : docString.converters()) {
            CodeBlock condition = converter.contentTypes().isEmpty() ? CodeBlock.of("contentType.isEmpty()")
                    : CodeBlock.join(converter.contentTypes().stream()
                    .map(contentType -> CodeBlock.of("contentType.equalsIgnoreCase($S)", contentType))
                    .toList(), " || ");
            if (first) {
                code.beginControlFlow("if ($L)", condition);
                first = false;
            } else {
                code.nextControlFlow("else if ($L)", condition);
            }
            code.addStatement("converted = $T.$N(lifetime, docString.content())", bridgeName(converter.owner()),
                    converter.bridgeMethod());
        }
        code.nextControlFlow("else");
        if (defaultConverter != null) {
            code.addStatement("converted = $L",
                    defaulted(defaultConverter, CodeBlock.of("docString"), type, step, parameter));
        } else {
            code.addStatement("throw new $T($S + contentType + $S)", IllegalArgumentException.class,
                    "no @DocStringType converts a DocString of type '", "' into " + type);
        }
        return code.endControlFlow().build();
    }

    /** {@code from} through the default converter into the step method's parameter {@code parameter}. */
    private CodeBlock defaulted(Converter converter, CodeBlock from, TypeMirror type, GlueStep step, int parameter) {
        return CodeBlock.of("($T) $T.$N(lifetime, $L, $N[$L])", typeName(type), bridgeName(converter.owner()),
                converter.bridgeMethod(), from, typesField(step), parameter);
    }

    private static String patternField(String bridgeMethod) {
        return "PATTERN_" + bridgeMethod;
    }

    private static String typesField(GlueStep step) {
        return step.bridgeMethod().toUpperCase(Locale.ROOT) + "_TYPES";
    }

    /** The class literals of {@code method}'s parameter types, erased, each after a comma. */
    private CodeBlock erasures(ExecutableElement method) {
        CodeBlock.Builder code = CodeBlock.builder();
        for (VariableElement parameter : method.getParameters()) {
            code.add(", $T.class", TypeName.get(types.erasure(parameter.asType())));
        }
        return code.build();
    }

    private static List<Integer> outermostCapturingGroups(String regexp) {
        List<Integer> groups = new ArrayList<>();
        int depth = 0;
        int capturingIndex = 0;
        boolean inCharClass = false;
        for (int i = 0; i < regexp.length(); i++) {
            char c = regexp.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (inCharClass) {
                if (c == ']') {
                    inCharClass = false;
                }
                continue;
            }
            if (c == '[') {
                inCharClass = true;
            } else if (c == '(') {
                boolean nonCapturing = i + 1 < regexp.length() && regexp.charAt(i + 1) == '?'
                        && !(i + 2 < regexp.length() && regexp.charAt(i + 2) == '<'
                                && i + 3 < regexp.length() && regexp.charAt(i + 3) != '='
                                && regexp.charAt(i + 3) != '!');
                if (!nonCapturing) {
                    capturingIndex++;
                    if (depth == 0) {
                        groups.add(capturingIndex);
                    }
                }
                depth++;
            } else if (c == ')' && depth > 0) {
                depth--;
            }
        }
        return groups;
    }

    /** The name generated code writes {@code type} with: erased when it holds a type variable it cannot write. */
    private TypeName typeName(TypeMirror type) {
        return TypeName.get(ElementAnnotations.hasTypeVariable(type) ? types.erasure(type) : type);
    }
}
