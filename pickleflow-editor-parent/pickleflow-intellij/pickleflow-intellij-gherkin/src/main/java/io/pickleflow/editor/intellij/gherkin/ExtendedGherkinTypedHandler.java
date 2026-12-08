package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TextEdit;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Auto-closes {@code """} DocString fences and aligns closed Gherkin tables when typing {@code |}.
 */
public final class ExtendedGherkinTypedHandler extends TypedHandlerDelegate {

    @Override
    public @NotNull Result charTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return Result.CONTINUE;
        }
        if (c == '"') {
            handleQuote(editor);
            return Result.CONTINUE;
        }
        if (c == '|') {
            handlePipe(project, editor);
            return Result.CONTINUE;
        }
        return Result.CONTINUE;
    }

    private static void handleQuote(Editor editor) {
        Document document = editor.getDocument();
        int caret = editor.getCaretModel().getOffset();
        CharSequence chars = document.getCharsSequence();
        int line = document.getLineNumber(caret);
        int lineStart = document.getLineStartOffset(line);
        String prefix = chars.subSequence(lineStart, caret).toString();
        String trimmed = prefix.stripLeading();
        if (!"\"\"\"".equals(trimmed)) {
            return;
        }
        int lineEnd = document.getLineEndOffset(line);
        String afterCaret = chars.subSequence(caret, lineEnd).toString();
        if (!afterCaret.isBlank() && !isOnlyQuotesAndSpaces(afterCaret)) {
            return;
        }
        String indent = prefix.substring(0, prefix.length() - 3);
        String tail = chars.subSequence(lineEnd, chars.length()).toString();
        if (tail.stripLeading().startsWith("\"\"\"")) {
            return;
        }
        String insertion = "\n" + indent + "\n" + indent + "\"\"\"";
        document.replaceString(caret, lineEnd, insertion);
        editor.getCaretModel().moveToOffset(caret + 1 + indent.length());
    }

    private static boolean isOnlyQuotesAndSpaces(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch != '"' && !Character.isWhitespace(ch)) {
                return false;
            }
        }
        return true;
    }

    private static void handlePipe(Project project, Editor editor) {
        Document document = editor.getDocument();
        PsiDocumentManager.getInstance(project).commitDocument(document);
        int caret = editor.getCaretModel().getOffset();
        if (caret <= 0) {
            return;
        }
        int line = document.getLineNumber(caret);
        int lineStart = document.getLineStartOffset(line);
        int pipeOrdinal = countOccurrences(document.getCharsSequence(), lineStart, caret, '|');
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(document.getCharsSequence(), project);
        Optional<TextEdit> format = TableEdits.formatTableAt(tree, caret - 1);
        if (format.isEmpty()) {
            return;
        }
        TextEdit edit = format.get();
        String current = document.getCharsSequence().subSequence(edit.offset(), edit.end()).toString();
        if (current.equals(edit.replacement())) {
            return;
        }
        int relativeLine = line - document.getLineNumber(edit.offset());
        document.replaceString(edit.offset(), edit.end(), edit.replacement());
        PsiDocumentManager.getInstance(project).commitDocument(document);
        int targetLine = document.getLineNumber(edit.offset()) + relativeLine;
        if (targetLine < document.getLineCount()) {
            int newStart = document.getLineStartOffset(targetLine);
            int newEnd = document.getLineEndOffset(targetLine);
            int newCaret = offsetAfterNthPipe(document.getCharsSequence(), newStart, newEnd, pipeOrdinal);
            if (newCaret >= 0) {
                editor.getCaretModel().moveToOffset(newCaret);
            }
        }
    }

    private static int countOccurrences(CharSequence seq, int start, int end, char target) {
        int count = 0;
        for (int i = start; i < end; i++) {
            if (seq.charAt(i) == target) {
                count++;
            }
        }
        return count;
    }

    private static int offsetAfterNthPipe(CharSequence seq, int start, int end, int nth) {
        if (nth <= 0) {
            return -1;
        }
        int count = 0;
        for (int i = start; i < end; i++) {
            if (seq.charAt(i) == '|') {
                count++;
                if (count == nth) {
                    return i + 1;
                }
            }
        }
        return -1;
    }
}
