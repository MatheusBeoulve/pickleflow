package io.pickleflow.editor.intellij.java;

import com.intellij.platform.backend.documentation.DocumentationLinkHandler;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.LinkResolveResult;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import io.pickleflow.editor.intellij.gherkin.api.GherkinDocumentationTargets;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Resolves links inside step-pattern placeholder documentation to the declaring {@code @ParameterType} method's own
 * Java documentation.
 */
public final class JavaStepPatternDocLinks implements DocumentationLinkHandler {

    private static final String PREFIX = "pickleflow-java:param:";

    /** @return a link to the {@code @ParameterType} declaration documented at {@code offset} */
    static @NotNull String parameterType(int offset) {
        return PREFIX + offset;
    }

    @Override
    public @Nullable LinkResolveResult resolveLink(@NotNull DocumentationTarget target, @NotNull String url) {
        if (!(target instanceof JavaStepPatternDocTarget from) || !url.startsWith(PREFIX)) {
            return null;
        }
        PsiFile file = from.file();
        if (!file.isValid()) {
            return null;
        }
        int offset;
        try {
            offset = Integer.parseInt(url.substring(PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
        JavaStepPatternDocTarget found = JavaStepPatternDocTarget.at(file, offset);
        PsiMethod method = found != null ? found.method() : null;
        if (method == null || !method.isValid()) {
            return null;
        }
        return LinkResolveResult.resolvedTarget(GherkinDocumentationTargets.forElement(method));
    }
}
