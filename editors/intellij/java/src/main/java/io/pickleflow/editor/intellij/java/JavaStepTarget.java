package io.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiDirectory;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Where a new step definition goes: a glue class that already reaches the feature, or a class to create in a source
 * root of the feature's module, in the feature's package.
 */
sealed interface JavaStepTarget {

    /** @return the class's simple name */
    @NotNull String className();

    /** @return the class's package, empty for the default package */
    @NotNull String packageName();

    /**
     * A glue class of the feature's module that reaches the feature.
     *
     * @param psiClass the class
     */
    record ExistingClass(@NotNull PsiClass psiClass) implements JavaStepTarget {

        public ExistingClass {
            Objects.requireNonNull(psiClass, "psiClass");
        }

        @Override
        public @NotNull String className() {
            return Objects.requireNonNullElse(psiClass.getName(), "");
        }

        @Override
        public @NotNull String packageName() {
            return psiClass.getContainingFile() instanceof PsiClassOwner file ? file.getPackageName() : "";
        }
    }

    /**
     * A class to create, or to add to if a file of its name is already there.
     *
     * @param sourceRoot  the Java source root to create it under, never a resource root
     * @param packageName its package, whose directories are created as needed
     * @param className   its simple name
     */
    record NewClass(@NotNull PsiDirectory sourceRoot, @NotNull String packageName, @NotNull String className)
            implements JavaStepTarget {

        public NewClass {
            Objects.requireNonNull(sourceRoot, "sourceRoot");
            Objects.requireNonNull(packageName, "packageName");
            Objects.requireNonNull(className, "className");
        }
    }
}
