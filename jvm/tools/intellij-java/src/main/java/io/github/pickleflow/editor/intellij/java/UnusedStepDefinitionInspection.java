package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nls;

/** Reports a step definition that no step of the project's feature files matches. */
public final class UnusedStepDefinitionInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(PsiMethod method) {
        return JavaGlueDeclarations.isStepDefinition(method);
    }

    @Override
    protected @Nls String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.step.definition.problem");
    }
}
