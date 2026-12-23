package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nls;

/**
 * Reports a {@code @DataTableType} or {@code @DocStringType} converter that converts no table or DocString of the
 * project's feature files. The default converter is not checked: it also converts values, which lead to it nowhere.
 */
public final class UnusedConverterInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(PsiMethod method) {
        return JavaGlueDeclarations.isTableOrDocStringConverter(method);
    }

    @Override
    protected @Nls String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.converter.problem");
    }
}
