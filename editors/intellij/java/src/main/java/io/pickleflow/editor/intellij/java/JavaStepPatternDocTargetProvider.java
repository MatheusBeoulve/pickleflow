package io.pickleflow.editor.intellij.java;

import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.DocumentationTargetProvider;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Provides documentation targets for parameter placeholders (such as {@code {shopname}}) inside Java step pattern
 * annotations ({@code @Step}, {@code @Given}, {@code @When}, {@code @Then}, etc.).
 */
public final class JavaStepPatternDocTargetProvider implements DocumentationTargetProvider {

    @Override
    public @NotNull List<? extends DocumentationTarget> documentationTargets(@NotNull PsiFile file, int offset) {
        JavaStepPatternDocTarget target = JavaStepPatternDocTarget.at(file, offset);
        return target == null ? List.of() : List.of(target);
    }
}
