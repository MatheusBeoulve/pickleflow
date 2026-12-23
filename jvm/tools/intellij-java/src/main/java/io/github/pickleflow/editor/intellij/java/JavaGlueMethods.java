package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMethod;

import java.util.Set;

/**
 * What every kind of glue method shares, as the editor shows it: its label, and the id a feature snapshot knows it by.
 */
final class JavaGlueMethods {

    private JavaGlueMethods() {}

    /** @return {@code Class.method}, for a person */
    static String label(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        String className = owner != null && owner.getName() != null ? owner.getName() : "";
        return className.isEmpty() ? method.getName() : className + "." + method.getName();
    }

    /**
     * @return {@code owner#method}, with {@code #2}, {@code #3} … for the next of one name: an id unique in
     *         {@code seen}, which it is added to
     */
    static String uniqueId(String ownerName, String methodName, Set<String> seen) {
        String base = ownerName + "#" + methodName;
        if (seen.add(base)) {
            return base;
        }
        int suffix = 2;
        while (!seen.add(base + "#" + suffix)) {
            suffix++;
        }
        return base + "#" + suffix;
    }

}
