package io.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

/**
 * Reports a {@code @DataTableType} or {@code @DocStringType} converter that converts no table or DocString of the
 * project's feature files. The default converter is not checked: it also converts values, which lead to it nowhere.
 */
public final class UnusedConverterInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(@NotNull PsiMethod method) {
        return JavaGlueDeclarations.isTableOrDocStringConverter(method);
    }

    @Override
    protected @Nls @NotNull String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.converter.problem");
    }
}
