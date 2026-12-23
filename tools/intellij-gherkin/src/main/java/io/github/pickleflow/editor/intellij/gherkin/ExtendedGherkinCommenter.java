package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.Commenter;
import org.jspecify.annotations.Nullable;

/**
 * Line commenter ({@code # }) for Extended Gherkin feature files.
 */
public final class ExtendedGherkinCommenter implements Commenter {

    @Override
    public String getLineCommentPrefix() {
        return "# ";
    }

    @Override
    public @Nullable String getBlockCommentPrefix() {
        return null;
    }

    @Override
    public @Nullable String getBlockCommentSuffix() {
        return null;
    }

    @Override
    public @Nullable String getCommentedBlockCommentPrefix() {
        return null;
    }

    @Override
    public @Nullable String getCommentedBlockCommentSuffix() {
        return null;
    }
}
