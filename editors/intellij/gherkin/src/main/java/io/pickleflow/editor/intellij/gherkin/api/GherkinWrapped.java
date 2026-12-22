package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * A feature, rule or scenario of a feature file that a hook wraps, or that a configurer configures.
 *
 * @param node its PSI element, which navigates to its header
 * @param kind which kind of node it is
 */
public record GherkinWrapped(@NotNull PsiElement node, @NotNull GherkinHook.Wraps kind) {

    public GherkinWrapped {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(kind, "kind");
    }
}
