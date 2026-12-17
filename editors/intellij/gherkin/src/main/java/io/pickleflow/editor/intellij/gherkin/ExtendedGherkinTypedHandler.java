package io.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.syntax.TokenKind;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Auto-closes {@code """} DocString fences, aligns closed Gherkin tables when typing {@code |}, and opens completion
 * inside tags: after {@code @}, and where an attribute or value goes ({@code (}, {@code =}, {@code ,}, {@code [},
 * <code>&#123;</code> and a space after them).
 */
public final class ExtendedGherkinTypedHandler extends TypedHandlerDelegate {

    /** The characters after which a tag name, attribute or value may follow. */
    private static final String TAG_POPUP_CHARS = "@(=,[{";

    @Override
    public @NotNull Result checkAutoPopup(char c, @NotNull Project project, @NotNull Editor editor,
                                          @NotNull PsiFile file) {
        if (!(file instanceof ExtendedGherkinFile) || !opensTagCompletion(editor, c)) {
            return Result.CONTINUE;
        }
        Document document = editor.getDocument();
        int caret = editor.getCaretModel().getOffset();
        CharSequence chars = document.getCharsSequence();
        String typed = chars.subSequence(0, caret) + String.valueOf(c) + chars.subSequence(caret, chars.length());
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(typed, project);
        if (TagContext.at(tree, caret + 1).isPresent()) {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
        }
        return Result.CONTINUE;
    }

    /** Whether typing {@code c} may start a tag name, attribute or value; a space only right after one that does. */
    private static boolean opensTagCompletion(Editor editor, char c) {
        if (TAG_POPUP_CHARS.indexOf(c) >= 0) {
            return true;
        }
        int caret = editor.getCaretModel().getOffset();
        return c == ' ' && caret > 0
                && "(=,[{".indexOf(editor.getDocument().getCharsSequence().charAt(caret - 1)) >= 0;
    }

    @Override
    public @NotNull Result charTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        if (!(file instanceof ExtendedGherkinFile)) {
            return Result.CONTINUE;
        }
        if (c == '"') {
            handleQuote(project, editor);
            return Result.CONTINUE;
        }
        if (c == '|') {
            handlePipe(project, editor);
            return Result.CONTINUE;
        }
        return Result.CONTINUE;
    }

    private static void handleQuote(Project project, Editor editor) {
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
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(document.getCharsSequence(), project);
        int fencesBefore = 0;
        for (SyntaxToken token : tree.root().tokens()) {
            if (token.kind() == TokenKind.DOCSTRING_FENCE && token.end() <= lineStart) {
                fencesBefore++;
            }
        }
        if ((fencesBefore & 1) == 1) {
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
