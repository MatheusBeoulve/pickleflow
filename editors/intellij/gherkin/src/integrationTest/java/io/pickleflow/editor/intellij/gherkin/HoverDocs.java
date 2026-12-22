package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.ide.IdeDocumentationTargetProvider;
import com.intellij.model.Pointer;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.CoroutinesKt;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.impl.ImplKt;
import com.intellij.pom.Navigatable;
import com.intellij.testFramework.fixtures.CodeInsightTestFixture;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * A hover as a person gets it: the IDE's documentation at an offset, its popup title, its text as the popup reads,
 * its one-line hint, and its links, which can be followed as a click in the popup does.
 *
 * @param target the documentation target the IDE found
 * @param title  the popup's title
 * @param html   the documentation, as HTML
 * @param hint   the one-line hint, as HTML
 */
@SuppressWarnings({"UnstableApiUsage", "OverrideOnly"}) // test-only probe of IDE internals
record HoverDocs(@NotNull DocumentationTarget target, @NotNull String title, @NotNull String html,
                 @Nullable String hint) {

    private static final Pattern LINK = Pattern.compile("<a href=['\"]([^'\"]+)['\"]>(.*?)</a>", Pattern.DOTALL);

    /** @return the documentation the IDE finds at {@code offset} of the fixture's file, which must be one */
    static @NotNull HoverDocs at(@NotNull CodeInsightTestFixture fixture, int offset) {
        HoverDocs hover = atOrNull(fixture, offset);
        assertNotNull("documentation at " + offset, hover);
        return hover;
    }

    /** @return the documentation the IDE finds at {@code offset}, or {@code null} when it finds none */
    static @Nullable HoverDocs atOrNull(@NotNull CodeInsightTestFixture fixture, int offset) {
        List<? extends DocumentationTarget> targets = ReadAction.compute(() -> IdeDocumentationTargetProvider
                .getInstance(fixture.getProject())
                .documentationTargets(fixture.getEditor(), fixture.getFile(), offset));
        if (targets.isEmpty()) {
            return null;
        }
        assertEquals("one documentation at " + offset, 1, targets.size());
        return of(targets.get(0));
    }

    /** @return {@code target}'s documentation, as the popup computes it */
    static @NotNull HoverDocs of(@NotNull DocumentationTarget target) {
        String title = ReadAction.compute(() -> target.computePresentation().getPresentableText());
        String hint = ReadAction.compute(target::computeDocumentationHint);
        var data = ImplKt.computeDocumentationBlocking(ReadAction.compute(target::createPointer));
        assertNotNull("documentation of " + title, data);
        return new HoverDocs(target, title, data.getHtml(), hint);
    }

    /**
     * Presses Jump to Source in the popup.
     *
     * @return where it lands: the file and the text of the line, from the caret on; {@code null} when it has no source
     */
    @Nullable String jumpToSource(@NotNull Project project) {
        Navigatable source = ReadAction.compute(target::getNavigatable);
        if (source == null) {
            return null;
        }
        source.navigate(true);
        Editor editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        assertNotNull("Jump to Source opens an editor", editor);
        Document document = editor.getDocument();
        int caret = editor.getCaretModel().getOffset();
        int lineEnd = document.getLineEndOffset(document.getLineNumber(caret));
        return editor.getVirtualFile().getName() + ":" + document.getText(new TextRange(caret, lineEnd)).strip();
    }

    /** @return the documentation as its popup reads: its text, a line for each line, row or section header */
    String text() {
        return plain(html);
    }

    /** @return the text of each link, in order */
    List<String> links() {
        List<String> links = new ArrayList<>();
        Matcher link = LINK.matcher(html);
        while (link.find()) {
            links.add(plain(link.group(2)).strip());
        }
        return links;
    }

    /**
     * Clicks the link whose text is {@code text}, as in the popup.
     *
     * @return the documentation it leads to
     */
    @NotNull HoverDocs follow(@NotNull String text) {
        Matcher link = LINK.matcher(html);
        while (link.find()) {
            if (plain(link.group(2)).strip().equals(text)) {
                return of(resolve(link.group(1)));
            }
        }
        throw new AssertionError("no link '" + text + "' among " + links() + " in\n" + text());
    }

    /** Resolves {@code url} as a click in the popup does: through every link handler, as the IDE asks them. */
    private DocumentationTarget resolve(String url) {
        Pointer<? extends DocumentationTarget> pointer = ReadAction.compute(target::createPointer);
        Pointer<? extends DocumentationTarget> resolved = CoroutinesKt.runBlockingMaybeCancellable(
                (scope, continuation) -> ImplKt.resolveLinkToTarget(pointer, url, continuation));
        assertNotNull("the link " + url + " leads somewhere", resolved);
        DocumentationTarget linked = ReadAction.compute(resolved::dereference);
        assertNotNull("the link " + url + " leads to a target that still exists", linked);
        return linked;
    }

    static String plain(String html) {
        String text = html.replaceAll("(?i)<br/?>|</(div|p|td|tr|pre)>", "\n").replaceAll("<[^>]+>", "")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&");
        return text.replaceAll("[ \t]*\n[ \t]*", "\n").replaceAll("\n{2,}", "\n").strip() + "\n";
    }
}
