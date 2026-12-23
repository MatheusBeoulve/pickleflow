package io.github.pickleflow.editor.intellij.java;

import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.DocumentationTargetProvider;
import com.intellij.psi.PsiFile;

import java.util.List;

/**
 * Provides documentation targets for parameter placeholders (such as {@code {shopname}}) inside step pattern
 * annotations ({@code @Step}, {@code @Given}, {@code @When}, {@code @Then}, etc.).
 */
public final class StepPatternDocTargetProvider implements DocumentationTargetProvider {

    @Override
    public List<? extends DocumentationTarget> documentationTargets(PsiFile file, int offset) {
        StepPatternDocTarget target = StepPatternDocTarget.at(file, offset);
        return target == null ? List.of() : List.of(target);
    }
}
