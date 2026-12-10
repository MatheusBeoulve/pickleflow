package io.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

/** Reports a step definition that no step of the project's feature files matches. */
public final class UnusedStepDefinitionInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(@NotNull PsiMethod method) {
        return JavaGlueDeclarations.isStepDefinition(method);
    }

    @Override
    protected @Nls @NotNull String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.step.definition.problem");
    }
}
