package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.glue.annotation.api.Where;
import io.pickleflow.glue.model.api.Converter;
import io.pickleflow.glue.model.api.ConverterKind;
import io.pickleflow.glue.model.api.Reach;
import io.pickleflow.glue.model.api.Visibility;
import io.pickleflow.glue.rules.Reaches;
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
 * Resolves Java PSI string literals inside step pattern annotations ({@code @Step}, {@code @Given}, {@code @When},
 * {@code @Then}, etc.) and {@code @Where} tag query annotations.
 */
final class JavaAnnotationStrings {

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

    private JavaAnnotationStrings() {}

    static @Nullable Target resolve(PsiLiteralExpression literal) {
        AnnotationLiteral context = annotationLiteral(literal);
        if (context == null) {
            return null;
        }
        if (WHERE.equals(context.annClass().getQualifiedName())) {
            PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(context.project(),
                    ModuleUtilCore.findModuleForPsiElement(context.annotation()));
            return new WhereQueryTarget(context.text(), List.copyOf(glue.tagTypes().keySet()));
        }
        return stepPatternIfAnnotated(context);
    }

    /**
     * @param literal a string literal
     * @return its text when it is a step pattern, as written; {@code null} otherwise
     */
    static @Nullable String stepPatternText(PsiLiteralExpression literal) {
        AnnotationLiteral context = annotationLiteral(literal);
        return context != null && JavaGlueDeclarations.isStepAnnotation(context.annClass()) ? context.text() : null;
    }

    /**
     * Resolves {@code literal} only when it is a step pattern annotation's {@code value}, skipping {@code @Where} tag
     * scanning.
     */
    static @Nullable StepPatternTarget resolveStepPattern(PsiLiteralExpression literal) {
        AnnotationLiteral context = annotationLiteral(literal);
        return context == null ? null : stepPatternIfAnnotated(context);
    }

    private record AnnotationLiteral(String text,
                                     PsiAnnotation annotation,
                                     PsiClass annClass,
                                     Project project) {}

    private static @Nullable AnnotationLiteral annotationLiteral(PsiLiteralExpression literal) {
        if (literal.isTextBlock() || !(literal.getValue() instanceof String text)) {
            return null;
        }
        PsiAnnotation annotation = PsiTreeUtil.getParentOfType(literal, PsiAnnotation.class, true,
                PsiCodeBlock.class, PsiStatement.class);
        if (annotation == null) {
            return null;
        }
        PsiNameValuePair pair = PsiTreeUtil.getParentOfType(literal, PsiNameValuePair.class, true);
        String attrName = pair != null && pair.getName() != null ? pair.getName() : "value";
        if (!"value".equals(attrName)) {
            return null;
        }
        PsiClass annClass = annotation.resolveAnnotationType();
        if (annClass == null) {
            return null;
        }
        return new AnnotationLiteral(text, annotation, annClass, literal.getProject());
    }

    private static @Nullable StepPatternTarget stepPatternIfAnnotated(AnnotationLiteral context) {
        if (!JavaGlueDeclarations.isStepAnnotation(context.annClass())) {
            return null;
        }
        PsiMethod method = PsiTreeUtil.getParentOfType(context.annotation(), PsiMethod.class, true);
        StepType.PatternKind kind = resolvePatternKind(context.annotation());
        int parameterCount = method != null ? method.getParameterList().getParametersCount() : -1;
        return stepPattern(context.text(), kind, parameterCount, method, context.project());
    }

    /**
     * Maps {@code [relStart, relEnd)} in the unescaped string value to a range relative to {@code literalText};
     * {@code null} if empty.
     */
    static @Nullable TextRange mapRangeInLiteral(String literalText, int relStart, int relEnd) {
        int start = sourceOffsetInLiteral(literalText, relStart);
        int end = sourceOffsetInLiteral(literalText, relEnd);
        return end > start ? TextRange.create(start, end) : null;
    }

    /**
     * Maps a 0-based UTF-16 offset in the unescaped string value back to the UTF-16 offset inside the Java string
     * literal source text {@code "..."}.
     */
    static int sourceOffsetInLiteral(String literalText, int valueOffset) {
        if (!literalText.startsWith("\"")) {
            return Math.min(valueOffset, literalText.length());
        }
        int src = 1;
        int val = 0;
        int maxSrc = literalText.endsWith("\"") ? literalText.length() - 1 : literalText.length();
        while (src < maxSrc && val < valueOffset) {
            char c = literalText.charAt(src);
            if (c == '\\' && src + 1 < maxSrc) {
                char esc = literalText.charAt(src + 1);
                if (esc == 'u') {
                    int u = src + 2;
                    while (u < maxSrc && literalText.charAt(u) == 'u') {
                        u++;
                    }
                    src = Math.min(maxSrc, u + 4);
                } else {
                    src += 2;
                }
            } else {
                src++;
            }
            val++;
        }
        return Math.min(src, maxSrc);
    }

    /**
     * Maps a UTF-16 offset in the Java string literal source text (including its opening quote) back to an offset in
     * its unescaped value, so completion honours {@code \\n}, {@code \\uXXXX} and other escapes before the caret.
     */
    static int valueOffsetInLiteral(String literalText, int sourceOffset) {
        if (!literalText.startsWith("\"")) {
            return Math.max(0, Math.min(sourceOffset, literalText.length()));
        }
        int src = 1;
        int val = 0;
        int maxSrc = literalText.endsWith("\"") ? literalText.length() - 1 : literalText.length();
        while (src < maxSrc && src < sourceOffset) {
            char c = literalText.charAt(src);
            if (c == '\\' && src + 1 < maxSrc) {
                char esc = literalText.charAt(src + 1);
                if (esc == 'u') {
                    int u = src + 2;
                    while (u < maxSrc && literalText.charAt(u) == 'u') {
                        u++;
                    }
                    src = Math.min(maxSrc, u + 4);
                } else {
                    src += 2;
                }
            } else {
                src++;
            }
            val++;
        }
        return val;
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
                                                 Project project) {
        Module module = method != null ? ModuleUtilCore.findModuleForPsiElement(method) : null;
        PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(project, module);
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
     * the step included, as {@link io.pickleflow.gherkin.model.step.StepMatcher} would read them.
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
