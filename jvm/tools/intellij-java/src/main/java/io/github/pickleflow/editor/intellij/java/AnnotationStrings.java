package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.LiteralTextEscaper;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiMethod;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.glue.rules.Reaches;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UDeclaration;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UFile;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;
import org.jetbrains.uast.expressions.UInjectionHost;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Resolves the strings written in step pattern annotations ({@code @Step}, {@code @Given}, {@code @When},
 * {@code @Then}, etc.) and {@code @Where} tag query annotations, in any JVM language UAST reads (Java, Kotlin,
 * Groovy): each a {@link UInjectionHost}, its value read, and mapped back to its source, by the language's own
 * {@link LiteralTextEscaper}.
 */
final class AnnotationStrings {

    private static final String WHERE = Where.class.getName();

    sealed interface Target permits StepPatternTarget, WhereQueryTarget {}

    /**
     * A step pattern.
     *
     * @param parameterTypes       the parameter types that serve the step, as its {@code @Glue} visibility lets them
     * @param parameterTypeMethods the declaring {@link PsiMethod} of each non-built-in parameter type serving the step
     * @param outOfReach           placeholders the pattern uses that are declared, but only by converters that cannot
     *                             serve the step
     */
    record StepPatternTarget(
            String pattern,
            StepType.PatternKind patternKind,
            int methodParameterCount,
            List<ParameterTypeSchema> parameterTypes,
            Map<String, PsiMethod> parameterTypeMethods,
            List<OutOfReachParameter> outOfReach) implements Target {

        /** @return every parameter type the pattern reads, serving first and out-of-reach appended */
        List<ParameterTypeSchema> readWith() {
            if (outOfReach.isEmpty()) {
                return parameterTypes;
            }
            List<ParameterTypeSchema> all = new ArrayList<>(parameterTypes.size() + outOfReach.size());
            all.addAll(parameterTypes);
            for (OutOfReachParameter missing : outOfReach) {
                all.add(missing.schema());
            }
            return List.copyOf(all);
        }

        /** @return the parameter type schema for {@code placeholder}, serving or out-of-reach, else {@code null} */
        @Nullable ParameterTypeSchema findSchema(String placeholder) {
            for (ParameterTypeSchema schema : parameterTypes) {
                if (schema.placeholder().equals(placeholder)) {
                    return schema;
                }
            }
            for (OutOfReachParameter missing : outOfReach) {
                if (missing.schema().placeholder().equals(placeholder)) {
                    return missing.schema();
                }
            }
            return null;
        }

        /** @return the declaring method of {@code placeholder}, serving or out-of-reach, else {@code null} */
        @Nullable PsiMethod findMethod(String placeholder) {
            PsiMethod method = parameterTypeMethods.get(placeholder);
            if (method != null) {
                return method;
            }
            for (OutOfReachParameter missing : outOfReach) {
                if (missing.schema().placeholder().equals(placeholder)) {
                    return missing.method();
                }
            }
            return null;
        }

        /** @return the out-of-reach metadata for {@code placeholder}, or {@code null} if serving or unknown */
        @Nullable OutOfReachParameter findOutOfReach(String placeholder) {
            for (OutOfReachParameter missing : outOfReach) {
                if (missing.schema().placeholder().equals(placeholder)) {
                    return missing;
                }
            }
            return null;
        }
    }

    /**
     * A placeholder of a step pattern declared only by converters that cannot serve the step.
     *
     * @param schema the parameter type as declared, so the rest of the pattern can still be read
     * @param method the declaring {@code @ParameterType} method
     * @param reason why the converter cannot serve the step, for a person to read
     * @param fix    the edit making it serve the step, or {@code null} if it is not in the project's sources
     */
    record OutOfReachParameter(ParameterTypeSchema schema,
                               PsiMethod method,
                               String reason,
                               @Nullable IntentionAction fix) {}

    record WhereQueryTarget(
            String query,
            List<TagType> tagTypes) implements Target {}

    private AnnotationStrings() {}

    /**
     * A string written as the {@code value} of an annotation: its value, as its language reads it, and the escaper
     * mapping the value back to the host's text.
     *
     * @param host       the string as written, such as a Java literal or a Kotlin string template
     * @param value      its value
     * @param valueRange the part of {@code host}'s text the value is written in, inside its quotes
     * @param escaper    its language's escaper
     * @param annotation the annotation it is written in
     * @param type       the annotation's type
     */
    record Literal(PsiLanguageInjectionHost host, String value, TextRange valueRange,
                   LiteralTextEscaper<? extends PsiLanguageInjectionHost> escaper, UAnnotation annotation,
                   PsiClass type) {

        /**
         * @return where {@code [start, end)} of the value is written, relative to the host; {@code null} when it is
         *         empty or cannot be mapped
         */
        @Nullable TextRange sourceRange(int start, int end) {
            int from = escaper.getOffsetInHost(start, valueRange);
            int to = escaper.getOffsetInHost(end, valueRange);
            return from >= 0 && to > from ? TextRange.create(from, to) : null;
        }

        /** @return the offset in the value at which {@code hostOffset}, relative to the host, is: what precedes it */
        int valueOffset(int hostOffset) {
            int offset = 0;
            while (offset < value.length() && escaper.getOffsetInHost(offset, valueRange) >= 0
                    && escaper.getOffsetInHost(offset, valueRange) < hostOffset) {
                offset++;
            }
            return offset;
        }
    }

    /**
     * @param element an element of the sources
     * @return the string {@code element} is, when it is written as an annotation's {@code value} (or one of its
     *         values); {@code null} otherwise, or when it holds what its language does not read as text alone, such as
     *         a Kotlin template's {@code $name}
     */
    static @Nullable Literal literal(PsiElement element) {
        if (!(element instanceof PsiLanguageInjectionHost host) || !host.isValidHost()) {
            return null; // what is no string, read without converting it
        }
        UInjectionHost string = UastContextKt.toUElement(element, UInjectionHost.class);
        if (string == null || !string.isString()) {
            return null;
        }
        UAnnotation annotation = null;
        for (UElement parent = string.getUastParent(); parent != null; parent = parent.getUastParent()) {
            if (parent instanceof UAnnotation found) {
                annotation = found;
                break;
            }
            if (parent instanceof UDeclaration || parent instanceof UFile) {
                return null;
            }
        }
        if (annotation == null) {
            return null;
        }
        PsiClass type = annotation.resolve();
        if (type == null || GlueProblems.strings(annotation, "value").stream()
                .noneMatch(written -> written.source().equals(element))) {
            return null;
        }
        LiteralTextEscaper<? extends PsiLanguageInjectionHost> escaper = host.createLiteralTextEscaper();
        TextRange valueRange = escaper.getRelevantTextRange();
        StringBuilder value = new StringBuilder();
        if (!escaper.decode(valueRange, value)) {
            return null;
        }
        return new Literal(host, value.toString(), valueRange, escaper, annotation, type);
    }

    /** @return what {@code literal} is: a step pattern or a {@code @Where} query; {@code null} when neither */
    static @Nullable Target resolve(Literal literal) {
        if (WHERE.equals(literal.type().getQualifiedName())) {
            PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(literal.host().getProject(),
                    ModuleUtilCore.findModuleForPsiElement(literal.host()));
            return new WhereQueryTarget(literal.value(), List.copyOf(glue.tagTypes().keySet()));
        }
        return resolveStepPattern(literal);
    }

    /** @return {@code literal} as a step pattern, when it is one; {@code null} otherwise */
    static @Nullable StepPatternTarget resolveStepPattern(Literal literal) {
        if (!JavaGlueDeclarations.isStepAnnotation(literal.type())) {
            return null;
        }
        PsiMethod method = literal.annotation().getUastParent() instanceof UMethod annotated
                ? annotated.getJavaPsi() : null;
        PsiAnnotation javaAnnotation = literal.annotation().getJavaPsi();
        StepType.PatternKind kind = javaAnnotation != null ? resolvePatternKind(javaAnnotation)
                : StepType.PatternKind.EXPRESSION;
        int parameterCount = method != null ? method.getParameterList().getParametersCount() : -1;
        return stepPattern(literal.value(), kind, parameterCount, method, literal.host());
    }

    private static StepType.PatternKind resolvePatternKind(PsiAnnotation annotation) {
        Project project = annotation.getProject();
        PsiConstantEvaluationHelper eval = JavaPsiFacade.getInstance(project).getConstantEvaluationHelper();
        List<Map<String, Object>> bindings = new ArrayList<>();
        ComposedAnnotations.collectBindings(new JavaPsiAnnotationModel(eval), annotation,
                JavaPsiStepReader.STEP, bindings);
        for (Map<String, Object> binding : bindings) {
            if (JavaPsiStepReader.parsePatternKind(binding.get("patternKind")) == StepType.PatternKind.REGEX) {
                return StepType.PatternKind.REGEX;
            }
        }
        return StepType.PatternKind.EXPRESSION;
    }

    /**
     * A step pattern as the shared glue rules read its step: read with the parameter types serving the step's reach,
     * the built-in ones and those of converters whose reach covers it ({@link Reaches#covers}), and showing those its
     * placeholders name that only converters not serving it declare.
     */
    private static StepPatternTarget stepPattern(String pattern,
                                                 StepType.PatternKind kind,
                                                 int parameterCount,
                                                 @Nullable PsiMethod method,
                                                 PsiElement written) {
        Module module = ModuleUtilCore.findModuleForPsiElement(written);
        PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(written.getProject(), module);
        PsiClass owner = method != null ? method.getContainingClass() : null;
        // a pattern of no class is served as library glue is: by every converter not limited to a package
        Reach stepReach = owner != null ? glue.reach(owner) : new Reach(Visibility.LIBRARY, "", null);
        JavaGlueReach presentedStep = owner != null ? glue.presentedReach(owner) : JavaGlueReach.EVERYWHERE;
        Map<String, ParameterTypeSchema> serving = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            serving.put(builtIn.placeholder(), builtIn);
        }
        Map<String, PsiMethod> servingMethods = new HashMap<>();
        List<Converter<PsiClass, PsiMethod>> parameterTypes = new ArrayList<>();
        for (Converter<PsiClass, PsiMethod> converter : glue.glue().converters()) {
            ParameterTypeSchema schema = converter.parameterType();
            if (converter.kind() != ConverterKind.PARAMETER_TYPE || schema == null) {
                continue;
            }
            parameterTypes.add(converter);
            if (Reaches.covers(converter.reach(), stepReach)
                    && servingMethods.putIfAbsent(schema.placeholder(), converter.method()) == null) {
                serving.put(schema.placeholder(), schema);
            }
        }
        List<OutOfReachParameter> outOfReach = new ArrayList<>();
        if (kind == StepType.PatternKind.EXPRESSION) {
            for (String placeholder : placeholders(pattern, parameterTypes)) {
                if (serving.containsKey(placeholder)) {
                    continue;
                }
                for (Converter<PsiClass, PsiMethod> converter : parameterTypes) {
                    ParameterTypeSchema schema = Objects.requireNonNull(converter.parameterType());
                    if (schema.placeholder().equals(placeholder)) {
                        outOfReach.add(new OutOfReachParameter(schema, converter.method(),
                                placeholder + " is converted by " + glue.cannotServe(converter, presentedStep),
                                glue.fix(converter, presentedStep)));
                        break;
                    }
                }
            }
        }
        return new StepPatternTarget(pattern, kind, parameterCount, List.copyOf(serving.values()),
                Map.copyOf(servingMethods), List.copyOf(outOfReach));
    }

    /**
     * The placeholders of a step expression, each once, in order, read with every parameter type, those not serving
     * the step included, as {@link io.github.pickleflow.gherkin.model.step.StepMatcher} would read them.
     */
    private static List<String> placeholders(String pattern, List<Converter<PsiClass, PsiMethod>> parameterTypes) {
        List<ParameterTypeSchema> known = new ArrayList<>(ParameterTypeSchema.defaults());
        for (Converter<PsiClass, PsiMethod> converter : parameterTypes) {
            known.add(Objects.requireNonNull(converter.parameterType()));
        }
        Set<String> placeholders = new LinkedHashSet<>();
        for (StepExpressionAnalysis.Highlight highlight : StepExpressionAnalysis.highlights(pattern,
                StepType.PatternKind.EXPRESSION, known)) {
            placeholders.add(pattern.substring(highlight.offset(), highlight.end()));
        }
        return List.copyOf(placeholders);
    }
}
