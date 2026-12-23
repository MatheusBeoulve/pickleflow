package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.Nullable;

/**
 * Factory supplying {@link ExtendedGherkinSyntaxHighlighter}.
 */
public final class ExtendedGherkinSyntaxHighlighterFactory extends SyntaxHighlighterFactory {

    @Override
    public SyntaxHighlighter getSyntaxHighlighter(@Nullable Project project, @Nullable VirtualFile virtualFile) {
        return new ExtendedGherkinSyntaxHighlighter(ExtendedGherkinDialects.of(project));
    }
}
