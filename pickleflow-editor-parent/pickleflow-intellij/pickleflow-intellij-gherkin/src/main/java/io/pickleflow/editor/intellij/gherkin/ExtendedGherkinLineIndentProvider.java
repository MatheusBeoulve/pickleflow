package io.pickleflow.editor.intellij.gherkin;

import com.intellij.application.options.CodeStyle;
import com.intellij.lang.Language;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleSettings;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import com.intellij.psi.codeStyle.lineIndent.LineIndentProvider;
import io.pickleflow.gherkin.syntax.Indentation;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Computes Extended Gherkin line indentation on Enter using {@link Indentation} and the active code-style indent unit.
 */
public final class ExtendedGherkinLineIndentProvider implements LineIndentProvider {

    @Override
    public @Nullable String getLineIndent(@NotNull Project project,
                                          @NotNull Editor editor,
                                          @Nullable Language language,
                                          int offset) {
        Document document = editor.getDocument();
        int clamped = Math.max(0, Math.min(offset, document.getTextLength()));
        int zeroBasedLine = document.getLineNumber(clamped);
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(document.getCharsSequence(),
                project);

        int oneBasedLine = zeroBasedLine + 1;
        int level;
        if (oneBasedLine <= tree.lineCount() && !tree.lineText(oneBasedLine).isBlank()) {
            level = Indentation.of(tree, oneBasedLine);
        } else {
            int prev = Math.min(oneBasedLine - 1, tree.lineCount());
            while (prev >= 1 && tree.lineText(prev).isBlank()) {
                prev--;
            }
            level = prev >= 1 ? Indentation.after(tree, prev) : 0;
        }

        CodeStyleSettings settings = CodeStyle.getSettings(editor);
        PsiFile psiFile = PsiDocumentManager.getInstance(project).getPsiFile(document);
        CommonCodeStyleSettings.IndentOptions indentOptions = psiFile != null
                ? settings.getIndentOptionsByFile(psiFile)
                : settings.getIndentOptions(ExtendedGherkinFileType.INSTANCE);
        String unit = indentOptions.USE_TAB_CHARACTER
                ? "\t"
                : " ".repeat(Math.max(1, indentOptions.INDENT_SIZE));
        return unit.repeat(Math.max(0, level));
    }

    @Override
    public boolean isSuitableFor(@Nullable Language language) {
        return language == ExtendedGherkinLanguage.INSTANCE;
    }
}
