package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nls;

/**
 * Reports a parameter type that converts no value of the project's feature files: no step's value, nor a value of an
 * Examples table whose column a step's value is.
 */
public final class UnusedParameterTypeInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(PsiMethod method) {
        return JavaGlueDeclarations.isParameterType(method);
    }

    @Override
    protected @Nls String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.parameter.type.problem");
    }
}
