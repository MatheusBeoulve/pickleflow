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
 * Computes Extended Gherkin line indentation on Enter using {@link Indentation} and the active code-style indent unit:
 * a new line follows the indentation already in place, as {@link Indentation#ofBlankLine} says, and a second Enter
 * leaves a finished block.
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
        String unit = indentUnit(project, editor, document);
        if (oneBasedLine <= tree.lineCount() && !tree.lineText(oneBasedLine).isBlank()) {
            // Enter in the middle of a line: the text moved down goes where its structure says
            return unit.repeat(Indentation.of(tree, oneBasedLine));
        }
        return Indentation.ofBlankLine(tree, oneBasedLine, unit);
    }

    private static String indentUnit(Project project, Editor editor, Document document) {
        CodeStyleSettings settings = CodeStyle.getSettings(editor);
        PsiFile psiFile = PsiDocumentManager.getInstance(project).getPsiFile(document);
        CommonCodeStyleSettings.IndentOptions indentOptions = psiFile != null
                ? settings.getIndentOptionsByFile(psiFile)
                : settings.getIndentOptions(ExtendedGherkinFileType.INSTANCE);
        return indentOptions.USE_TAB_CHARACTER ? "\t" : " ".repeat(Math.max(1, indentOptions.INDENT_SIZE));
    }

    @Override
    public boolean isSuitableFor(@Nullable Language language) {
        return language == ExtendedGherkinLanguage.INSTANCE;
    }
}
