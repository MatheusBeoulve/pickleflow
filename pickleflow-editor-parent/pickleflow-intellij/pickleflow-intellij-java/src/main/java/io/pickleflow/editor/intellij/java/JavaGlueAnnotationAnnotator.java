package io.pickleflow.editor.intellij.java;

import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationParameterList;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiNameValuePair;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.glue.annotation.api.ParameterType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Highlights and validates step expression patterns ({@code @Given("...")}), tag query expressions
 * ({@code @Where("...")}) and parameter type examples ({@code @ParameterType(example = "...")}) inside Java source
 * files.
 */
public final class JavaGlueAnnotationAnnotator implements Annotator {

    private static final String PARAMETER_TYPE = ParameterType.class.getName();

    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof PsiLiteralExpression literal)) {
            return;
        }
        annotateExample(literal, holder);
        JavaAnnotationStrings.Target target = JavaAnnotationStrings.resolve(literal);
        if (target == null) {
            return;
        }
        String literalText = literal.getText();
        int literalStart = literal.getTextRange().getStartOffset();

        if (target instanceof JavaAnnotationStrings.StepPatternTarget stepTarget) {
            // a placeholder whose converter cannot serve the step is reported on the placeholder, as the processor
            // refuses it; the rest of the pattern is read with that converter, so it is not reported again
            List<ParameterTypeSchema> readWith = new ArrayList<>(stepTarget.parameterTypes());
            for (JavaAnnotationStrings.OutOfReachParameter outOfReach : stepTarget.outOfReach()) {
                readWith.add(outOfReach.schema());
            }
            List<StepExpressionAnalysis.Highlight> parameters = StepExpressionAnalysis.highlights(
                    stepTarget.pattern(), stepTarget.patternKind(), readWith);
            for (StepExpressionAnalysis.Highlight h : parameters) {
                TextRange range = mapRange(literalStart, literalText, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(DefaultLanguageHighlighterColors.PARAMETER)
                            .create();
                }
            }
            for (JavaAnnotationStrings.OutOfReachParameter outOfReach : stepTarget.outOfReach()) {
                for (StepExpressionAnalysis.Highlight h : parameters) {
                    if (!stepTarget.pattern().substring(h.offset(), h.end())
                            .equals(outOfReach.schema().placeholder())) {
                        continue;
                    }
                    AnnotationBuilder builder = holder.newAnnotation(HighlightSeverity.ERROR, outOfReach.reason())
                            .range(mapIssueRange(literal.getTextRange(), literalStart, literalText, h.offset(),
                                    h.end()));
                    if (outOfReach.fix() != null) {
                        builder = builder.withFix(outOfReach.fix());
                    }
                    builder.create();
                }
            }
            for (StepExpressionAnalysis.Issue issue : StepExpressionAnalysis.validate(
                    stepTarget.pattern(),
                    stepTarget.patternKind(),
                    readWith,
                    stepTarget.methodParameterCount())) {
                TextRange range = mapIssueRange(literal.getTextRange(), literalStart, literalText,
                        issue.offset(), issue.end());
                HighlightSeverity severity = issue.severity() == Diagnostic.Severity.WARNING
                        ? HighlightSeverity.WARNING
                        : HighlightSeverity.ERROR;
                holder.newAnnotation(severity, issue.message()).range(range).create();
            }
        } else if (target instanceof JavaAnnotationStrings.WhereQueryTarget queryTarget) {
            for (QueryAnalysis.Highlight h : QueryAnalysis.highlights(queryTarget.query())) {
                TextRange range = mapRange(literalStart, literalText, h.offset(), h.end());
                if (range != null) {
                    holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                            .range(range)
                            .textAttributes(queryHighlightKey(h.kind()))
                            .create();
                }
            }
            for (QueryAnalysis.Issue issue : QueryAnalysis.validate(queryTarget.query(), queryTarget.tagTypes())) {
                TextRange range = mapIssueRange(literal.getTextRange(), literalStart, literalText,
                        issue.offset(), issue.end());
                HighlightSeverity severity = issue.severity() == Diagnostic.Severity.WARNING
                        ? HighlightSeverity.WARNING
                        : HighlightSeverity.ERROR;
                holder.newAnnotation(severity, issue.message()).range(range).create();
            }
        }
    }

    /**
     * Reports a {@code @ParameterType(example = ...)} that the type's regular expressions do not match, as the
     * processor does; the type itself still serves its steps.
     */
    private static void annotateExample(PsiLiteralExpression literal, AnnotationHolder holder) {
        if (!(literal.getParent() instanceof PsiNameValuePair pair) || !"example".equals(pair.getName())
                || !(pair.getParent() instanceof PsiAnnotationParameterList list)
                || !(list.getParent() instanceof PsiAnnotation annotation)
                || !PARAMETER_TYPE.equals(annotation.getQualifiedName())) {
            return;
        }
        PsiConstantEvaluationHelper eval =
                JavaPsiFacade.getInstance(literal.getProject()).getConstantEvaluationHelper();
        Map<String, Object> values = JavaPsiAnnotationHelper.readAnnotationAttributes(annotation, eval);
        String placeholder = JavaPsiAnnotationHelper.stringOrEmpty(values.get("value"));
        List<String> regexps = JavaPsiAnnotationHelper.asStringList(values.get("regexps"));
        ParameterTypeSchema schema = placeholder.isEmpty() || regexps.isEmpty() ? null
                : JavaPsiConverterReader.parameterTypeSchema(placeholder, regexps, values, ParameterTypeSchema.ANY);
        String example = JavaPsiAnnotationHelper.stringOrEmpty(values.get("example"));
        if (schema != null && !example.isEmpty() && schema.example().isEmpty()) {
            holder.newAnnotation(HighlightSeverity.ERROR,
                    PickleFlowJavaBundle.message("parameter.type.example.unmatched", example, placeholder))
                    .range(literal).create();
        }
    }

    private static TextAttributesKey queryHighlightKey(QueryAnalysis.HighlightKind kind) {
        return switch (kind) {
            case TAG -> DefaultLanguageHighlighterColors.METADATA;
            case ATTRIBUTE -> DefaultLanguageHighlighterColors.INSTANCE_FIELD;
            case OPERATOR -> DefaultLanguageHighlighterColors.OPERATION_SIGN;
            case KEYWORD -> DefaultLanguageHighlighterColors.KEYWORD;
            case VALUE -> DefaultLanguageHighlighterColors.CONSTANT;
            case PUNCTUATION -> DefaultLanguageHighlighterColors.PARENTHESES;
        };
    }

    private static TextRange mapRange(int literalStart, String literalText, int relStart, int relEnd) {
        int start = JavaAnnotationStrings.sourceOffsetInLiteral(literalText, relStart);
        int end = JavaAnnotationStrings.sourceOffsetInLiteral(literalText, relEnd);
        return end > start ? TextRange.create(literalStart + start, literalStart + end) : null;
    }

    private static TextRange mapIssueRange(TextRange fallback,
                                           int literalStart,
                                           String literalText,
                                           int relStart,
                                           int relEnd) {
        TextRange mapped = mapRange(literalStart, literalText, relStart, relEnd);
        return mapped != null ? mapped : fallback;
    }
}
