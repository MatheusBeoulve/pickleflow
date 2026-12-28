package io.github.pickleflow.intellij.java;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDirectory;

import java.util.Objects;

/**
 * Where a new step definition goes: a glue class that already reaches the feature, written in Java, Kotlin or Groovy,
 * or a class to create in a source root of the feature's module, in the feature's package.
 */
sealed interface JavaStepTarget {

    /** @return the class's simple name */
    String className();

    /** @return the class's package, empty for the default package */
    String packageName();

    /**
     * A glue class of the feature's module that reaches the feature.
     *
     * @param psiClass the class
     */
    record ExistingClass(PsiClass psiClass) implements JavaStepTarget {

        public ExistingClass {
            Objects.requireNonNull(psiClass, "psiClass");
        }

        @Override
        public String className() {
            return Objects.requireNonNullElse(psiClass.getName(), "");
        }

        @Override
        public String packageName() {
            return JavaStepTargets.packageName(psiClass);
        }

        /** @return the language the class is written in, Java when unknown */
        public GlueSourceText.Language language() {
            return Objects.requireNonNullElse(JavaStepTargets.language(psiClass), GlueSourceText.Language.JAVA);
        }
    }

    /**
     * A class to create, or to add to if a file of its name is already there.
     *
     * @param sourceRoot  the source root to create it under, never a resource root
     * @param packageName its package, whose directories are created as needed
     * @param className   its simple name
     * @param language    the language to write it in: the one the module's glue is written in
     */
    record NewClass(PsiDirectory sourceRoot, String packageName, String className, GlueSourceText.Language language)
            implements JavaStepTarget {

        public NewClass {
            Objects.requireNonNull(sourceRoot, "sourceRoot");
            Objects.requireNonNull(packageName, "packageName");
            Objects.requireNonNull(className, "className");
            Objects.requireNonNull(language, "language");
        }

        /**
         * A class to write in Java.
         *
         * @param sourceRoot  the source root to create it under
         * @param packageName its package
         * @param className   its simple name
         */
        public NewClass(PsiDirectory sourceRoot, String packageName, String className) {
            this(sourceRoot, packageName, className, GlueSourceText.Language.JAVA);
        }
    }
}
