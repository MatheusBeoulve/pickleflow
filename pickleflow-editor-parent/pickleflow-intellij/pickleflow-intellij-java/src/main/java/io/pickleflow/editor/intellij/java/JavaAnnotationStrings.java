package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Where;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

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
     * @param parameterTypes the parameter types that serve the step, as its {@code @Glue} visibility lets them
     * @param outOfReach     placeholders the pattern uses that are declared, but only by converters that cannot serve
     *                       the step
     */
    record StepPatternTarget(
            @NotNull String pattern,
            @NotNull StepType.PatternKind patternKind,
            int methodParameterCount,
            @NotNull List<ParameterTypeSchema> parameterTypes,
            @NotNull List<OutOfReachParameter> outOfReach) implements Target {}

    /**
     * A placeholder of a step pattern declared only by converters that cannot serve the step.
     *
     * @param schema the parameter type as declared, so the rest of the pattern can still be read
     * @param reason why the converter cannot serve the step, for a person to read
     * @param fix    the edit making it serve the step, or {@code null} if it is not in the project's sources
     */
    record OutOfReachParameter(@NotNull ParameterTypeSchema schema,
                               @NotNull String reason,
                               @Nullable IntentionAction fix) {}

    record WhereQueryTarget(
            @NotNull String query,
            @NotNull List<TagType> tagTypes) implements Target {}

    private JavaAnnotationStrings() {}

    static @Nullable Target resolve(@NotNull PsiLiteralExpression literal) {
        if (literal.isTextBlock() || !(literal.getValue() instanceof String text)) {
            return null;
        }
        PsiAnnotation annotation = PsiTreeUtil.getParentOfType(literal, PsiAnnotation.class, true);
        if (annotation == null) {
            return null;
        }
        PsiNameValuePair pair = PsiTreeUtil.getParentOfType(literal, PsiNameValuePair.class, true);
        String attrName = pair != null && pair.getName() != null ? pair.getName() : "value";

        PsiClass annClass = annotation.resolveAnnotationType();
        if (annClass == null) {
            return null;
        }
        Project project = literal.getProject();
        GlobalSearchScope scope = searchScope(literal);

        if (WHERE.equals(annClass.getQualifiedName()) && "value".equals(attrName)) {
            List<TagType> tagTypes = JavaPsiMetaTagReader.scan(project, scope).tagTypes();
            return new WhereQueryTarget(text, tagTypes);
        }

        if (JavaGlueDeclarations.isStepAnnotation(annClass) && "value".equals(attrName)) {
            PsiMethod method = PsiTreeUtil.getParentOfType(annotation, PsiMethod.class, true);
            StepType.PatternKind kind = resolvePatternKind(annotation);
            int parameterCount = method != null ? method.getParameterList().getParametersCount() : -1;
            return stepPattern(text, kind, parameterCount, method, project, scope);
        }
        return null;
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

    static @NotNull GlobalSearchScope searchScope(@NotNull PsiLiteralExpression literal) {
        Module module = ModuleUtilCore.findModuleForPsiElement(literal);
        return module != null
                ? GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)
                : GlobalSearchScope.allScope(literal.getProject());
    }

    private static StepType.PatternKind resolvePatternKind(PsiAnnotation annotation) {
        PsiAnnotationMemberValue kindVal = annotation.findAttributeValue("patternKind");
        if (kindVal != null && kindVal.getText().contains("REGEX")) {
            return StepType.PatternKind.REGEX;
        }
        PsiClass annClass = annotation.resolveAnnotationType();
        if (annClass != null) {
            PsiAnnotation stepMeta = annClass.getAnnotation(Step.class.getName());
            if (stepMeta != null) {
                PsiAnnotationMemberValue metaKind = stepMeta.findAttributeValue("patternKind");
                if (metaKind != null && metaKind.getText().contains("REGEX")) {
                    return StepType.PatternKind.REGEX;
                }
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
        List<ParameterTypeSchema> serving = JavaPsiConverterReader.Converters.of(converters,
                converter -> converter.reach().covers(stepReach)).parameterTypes();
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
                    outOfReach.add(new OutOfReachParameter(schema, placeholder + " is converted by "
                            + converter.label() + ", which " + JavaPsiConverterReader.cannotServe(converter, stepReach),
                            fix));
                    break;
                }
            }
        }
        return new StepPatternTarget(pattern, kind, parameterCount, serving, List.copyOf(outOfReach));
    }
}
