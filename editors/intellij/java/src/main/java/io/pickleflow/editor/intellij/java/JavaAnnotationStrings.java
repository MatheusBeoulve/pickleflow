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
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.glue.annotation.api.Where;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
            @NotNull String pattern,
            @NotNull StepType.PatternKind patternKind,
            int methodParameterCount,
            @NotNull List<ParameterTypeSchema> parameterTypes,
            @NotNull Map<String, PsiMethod> parameterTypeMethods,
            @NotNull List<OutOfReachParameter> outOfReach) implements Target {

        /** @return every parameter type the pattern reads, serving first and out-of-reach appended */
        @NotNull List<ParameterTypeSchema> readWith() {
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
        @Nullable ParameterTypeSchema findSchema(@NotNull String placeholder) {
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
        @Nullable PsiMethod findMethod(@NotNull String placeholder) {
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
        @Nullable OutOfReachParameter findOutOfReach(@NotNull String placeholder) {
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
    record OutOfReachParameter(@NotNull ParameterTypeSchema schema,
                               @NotNull PsiMethod method,
                               @NotNull String reason,
                               @Nullable IntentionAction fix) {}

    record WhereQueryTarget(
            @NotNull String query,
            @NotNull List<TagType> tagTypes) implements Target {}

    private JavaAnnotationStrings() {}

    static @Nullable Target resolve(@NotNull PsiLiteralExpression literal) {
        AnnotationLiteral context = annotationLiteral(literal);
        if (context == null) {
            return null;
        }
        if (WHERE.equals(context.annClass().getQualifiedName())) {
            List<TagType> tagTypes = JavaPsiMetaTagReader.scan(context.project(), context.scope()).tagTypes();
            return new WhereQueryTarget(context.text(), tagTypes);
        }
        return stepPatternIfAnnotated(context);
    }

    /**
     * Resolves {@code literal} only when it is a step pattern annotation's {@code value}, skipping {@code @Where} tag
     * scanning.
     */
    static @Nullable StepPatternTarget resolveStepPattern(@NotNull PsiLiteralExpression literal) {
        AnnotationLiteral context = annotationLiteral(literal);
        return context == null ? null : stepPatternIfAnnotated(context);
    }

    private record AnnotationLiteral(@NotNull String text,
                                     @NotNull PsiAnnotation annotation,
                                     @NotNull PsiClass annClass,
                                     @NotNull Project project,
                                     @NotNull GlobalSearchScope scope) {}

    private static @Nullable AnnotationLiteral annotationLiteral(@NotNull PsiLiteralExpression literal) {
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
        return new AnnotationLiteral(text, annotation, annClass, literal.getProject(), searchScope(literal));
    }

    private static @Nullable StepPatternTarget stepPatternIfAnnotated(AnnotationLiteral context) {
        if (!JavaGlueDeclarations.isStepAnnotation(context.annClass())) {
            return null;
        }
        PsiMethod method = PsiTreeUtil.getParentOfType(context.annotation(), PsiMethod.class, true);
        StepType.PatternKind kind = resolvePatternKind(context.annotation());
        int parameterCount = method != null ? method.getParameterList().getParametersCount() : -1;
        return stepPattern(context.text(), kind, parameterCount, method, context.project(), context.scope());
    }

    /**
     * Maps {@code [relStart, relEnd)} in the unescaped string value to a range relative to {@code literalText};
     * {@code null} if empty.
     */
    static @Nullable TextRange mapRangeInLiteral(@NotNull String literalText, int relStart, int relEnd) {
        int start = sourceOffsetInLiteral(literalText, relStart);
        int end = sourceOffsetInLiteral(literalText, relEnd);
        return end > start ? TextRange.create(start, end) : null;
    }

    /**
     * Maps a 0-based UTF-16 offset in the unescaped string value back to the UTF-16 offset inside the Java string
     * literal source text {@code "..."}.
     */
    static int sourceOffsetInLiteral(@NotNull String literalText, int valueOffset) {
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
    static int valueOffsetInLiteral(@NotNull String literalText, int sourceOffset) {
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

    static @NotNull GlobalSearchScope searchScope(@NotNull PsiLiteralExpression literal) {
        Module module = ModuleUtilCore.findModuleForPsiElement(literal);
        return module != null
                ? GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)
                : GlobalSearchScope.allScope(literal.getProject());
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

    private static StepPatternTarget stepPattern(String pattern,
                                                 StepType.PatternKind kind,
                                                 int parameterCount,
                                                 @Nullable PsiMethod method,
                                                 Project project,
                                                 GlobalSearchScope scope) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        Module module = method != null ? ModuleUtilCore.findModuleForPsiElement(method) : null;
        List<JavaPsiConverterReader.Converter> converters = module != null
                ? JavaPsiConverterReader.readConverters(module)
                : JavaPsiConverterReader.readConverters(facade, scope, eval);
        JavaGlueReach stepReach = JavaGlueReach.of(method != null ? method.getContainingClass() : null, facade, eval);
        JavaPsiConverterReader.Converters servingConverters = JavaPsiConverterReader.Converters.of(converters,
                converter -> converter.reach().covers(stepReach));
        List<ParameterTypeSchema> serving = servingConverters.parameterTypes();
        List<OutOfReachParameter> outOfReach = new ArrayList<>();
        if (kind == StepType.PatternKind.EXPRESSION) {
            for (String placeholder : JavaPsiStepReader.placeholders(pattern, converters)) {
                if (serving.stream().anyMatch(type -> type.placeholder().equals(placeholder))) {
                    continue;
                }
                for (JavaPsiConverterReader.Converter converter : converters) {
                    ParameterTypeSchema schema = converter.parameterType();
                    if (schema == null || !schema.placeholder().equals(placeholder)) {
                        continue;
                    }
                    PsiClass owner = converter.method().getContainingClass();
                    IntentionAction fix = owner != null && converter.reach().module() != null
                            ? JavaGlueVisibilityFix.of(owner, converter.reach().visibilityCovering(stepReach))
                            : null;
                    outOfReach.add(new OutOfReachParameter(schema, converter.method(),
                            placeholder + " is converted by " + converter.label() + ", which "
                                    + JavaPsiConverterReader.cannotServe(converter, stepReach),
                            fix));
                    break;
                }
            }
        }
        return new StepPatternTarget(pattern, kind, parameterCount, serving,
                Map.copyOf(servingConverters.parameterTypeMethods()), List.copyOf(outOfReach));
    }
}
