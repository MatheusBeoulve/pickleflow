package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.CodeInsightBundle;
import com.intellij.lang.parameterInfo.CreateParameterInfoContext;
import com.intellij.lang.parameterInfo.ParameterInfoHandler;
import com.intellij.lang.parameterInfo.ParameterInfoUIContext;
import com.intellij.lang.parameterInfo.UpdateParameterInfoContext;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinStepElement;
import io.pickleflow.gherkin.model.step.StepMatcher;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Parameter Info (Ctrl+P / Cmd+P) on a step's text: the arguments the step passes the definition it matches, each
 * as its parameter's name and type, such as {@code item: String, count: int}, the one under the caret highlighted.
 *
 * <p>The arguments come from the feature's analysis, as the inline parameter names do; a step no definition
 * matches shows nothing.</p>
 */
public final class ExtendedGherkinParameterInfoHandler
        implements ParameterInfoHandler<ExtendedGherkinStepElement, StepMatcher.Match> {

    private static final String SEPARATOR = ", ";

    @Override
    public @Nullable ExtendedGherkinStepElement findElementForParameterInfo(
            @NotNull CreateParameterInfoContext context) {
        StepMatcher.Match match = matchAt(context.getFile(), context.getOffset());
        if (match == null) {
            return null;
        }
        context.setItemsToShow(new Object[] {match});
        return step(context.getFile(), match);
    }

    @Override
    public void showParameterInfo(@NotNull ExtendedGherkinStepElement element,
                                  @NotNull CreateParameterInfoContext context) {
        context.showHint(element, element.getTextRange().getStartOffset(), this);
    }

    @Override
    public @Nullable ExtendedGherkinStepElement findElementForUpdatingParameterInfo(
            @NotNull UpdateParameterInfoContext context) {
        StepMatcher.Match match = matchAt(context.getFile(), context.getOffset());
        if (match == null) {
            return null;
        }
        ExtendedGherkinStepElement step = step(context.getFile(), match);
        // the caret left the step it was shown for: close it
        return step != null && step.equals(context.getParameterOwner()) ? step : null;
    }

    @Override
    public void updateParameterInfo(@NotNull ExtendedGherkinStepElement step,
                                    @NotNull UpdateParameterInfoContext context) {
        StepMatcher.Match match = matchAt(context.getFile(), context.getOffset());
        context.setCurrentParameter(match == null ? -1 : argumentAt(match, context.getOffset()));
    }

    @Override
    public void updateUI(@NotNull StepMatcher.Match match, @NotNull ParameterInfoUIContext context) {
        List<StepMatcher.Argument> arguments = match.arguments();
        if (arguments.isEmpty()) {
            context.setupUIComponentPresentation(CodeInsightBundle.message("parameter.info.no.parameters"),
                    -1, -1, false, false, false, context.getDefaultParameterColor());
            return;
        }
        StringBuilder text = new StringBuilder();
        int highlightStart = -1;
        int highlightEnd = -1;
        int current = context.getCurrentParameterIndex();
        for (int i = 0; i < arguments.size(); i++) {
            if (i > 0) {
                text.append(SEPARATOR);
            }
            if (i == current) {
                highlightStart = text.length();
            }
            StepMatcher.Argument argument = arguments.get(i);
            text.append(argument.name());
            if (!argument.type().isBlank()) {
                text.append(": ").append(argument.type());
            }
            if (i == current) {
                highlightEnd = text.length();
            }
        }
        context.setupUIComponentPresentation(text.toString(), highlightStart, highlightEnd, false, false, false,
                context.getDefaultParameterColor());
    }

    /** The match of the step whose text holds {@code offset}, its end included, or {@code null}. */
    private static @Nullable StepMatcher.Match matchAt(PsiFile file, int offset) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        ExtendedGherkinLanguageService.ResolvedAnalysis analysis =
                ExtendedGherkinLanguageService.getInstance(file.getProject()).analyze(file);
        return analysis.language().matchedStepAt(analysis.tree(), offset)
                .filter(match -> match.offset() <= offset && offset <= match.end())
                .orElse(null);
    }

    private static @Nullable ExtendedGherkinStepElement step(PsiFile file, StepMatcher.Match match) {
        return PsiTreeUtil.getParentOfType(file.findElementAt(match.offset()), ExtendedGherkinStepElement.class);
    }

    /** The index of the argument whose text holds {@code offset}, its end included, or {@code -1}. */
    private static int argumentAt(StepMatcher.Match match, int offset) {
        List<StepMatcher.Argument> arguments = match.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            StepMatcher.Span text = arguments.get(i).text();
            if (text != null && text.offset() <= offset && offset <= text.end()) {
                return i;
            }
        }
        return -1;
    }
}
