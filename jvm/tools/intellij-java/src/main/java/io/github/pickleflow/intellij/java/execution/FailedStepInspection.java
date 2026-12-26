package io.github.pickleflow.intellij.java.execution;

import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SyntaxTraverser;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.github.pickleflow.intellij.java.PickleFlowJavaBundle;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Marks the steps that failed when this session last ran them, with why: the step's line, as long as it still reads
 * as when the step ran, so that an edited file does not mark another step. A step of an outline is marked when a row of
 * its examples failed it. When the run's feature file was not found to read the line, the step's text is compared with
 * the step that ran instead.
 */
public final class FailedStepInspection extends LocalInspectionTool {

    /** An outline's placeholder, such as {@code <count>}, which a row's value takes the place of. */
    private static final Pattern PLACEHOLDER = Pattern.compile("<[^<>]+>");

    @Override
    public boolean runForWholeFile() {
        return true;
    }

    @Override
    public ProblemDescriptor @Nullable [] checkFile(PsiFile file, InspectionManager manager, boolean isOnTheFly) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
        Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
        if (virtualFile == null || document == null) {
            return null;
        }
        PickleFlowLiveTestStates states = PickleFlowLiveTestStates.getInstance(file.getProject());
        String path = PickleFlowRunSupport.resourcePath(file.getProject(), virtualFile);
        List<ProblemDescriptor> problems = new ArrayList<>();
        for (PsiElement step : SyntaxTraverser.psiTraverser(file)
                .filter(element -> ExtendedGherkinPsi.kind(element) == NodeKind.STEP)) {
            int start = step.getTextRange().getStartOffset();
            int line = document.getLineNumber(start);
            PickleFlowLiveTestStates.Live live = states.live(PickleFlowRunSupport.testStateUrl(path, line + 1));
            if (live == null || !live.failed()) {
                continue;
            }
            TextRange stepLine = TextRange.create(start,
                    Math.min(document.getLineEndOffset(line), step.getTextRange().getEndOffset()));
            String text = document.getText(stepLine).strip();
            if (live.line() != null ? !live.isOf(PickleFlowRunSupport.lineText(document, line + 1))
                    : !ranAs(text, live.name())) {
                continue;
            }
            String message = live.message();
            problems.add(manager.createProblemDescriptor(file,
                    TextRange.from(start, text.length()),
                    message == null || message.isBlank()
                            ? PickleFlowJavaBundle.message("inspection.failed.step.message.none")
                            : PickleFlowJavaBundle.message("inspection.failed.step.message", message.strip()),
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING, isOnTheFly));
        }
        return problems.toArray(ProblemDescriptor.EMPTY_ARRAY);
    }

    /**
     * Whether the step written {@code text} is the step that ran named {@code name}: the same, or an outline's step
     * whose placeholders a row's values took the place of.
     */
    static boolean ranAs(String text, String name) {
        if (text.equals(name)) {
            return true;
        }
        Matcher placeholder = PLACEHOLDER.matcher(text);
        if (!placeholder.find()) {
            return false;
        }
        StringBuilder pattern = new StringBuilder();
        int from = 0;
        do {
            pattern.append(Pattern.quote(text.substring(from, placeholder.start()))).append(".*?");
            from = placeholder.end();
        } while (placeholder.find());
        pattern.append(Pattern.quote(text.substring(from)));
        return Pattern.compile(pattern.toString(), Pattern.DOTALL).matcher(name).matches();
    }
}
