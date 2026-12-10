package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.documentation.psi.UtilKt;
import com.intellij.platform.backend.documentation.DocumentationLinkHandler;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.LinkResolveResult;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The links of a feature file's documentation, and where they lead. There are three kinds:
 *
 * <ul>
 *   <li>{@link #reference}: what the reference at an offset resolves to, so a link leads where Ctrl+click there does,
 *       such as from a step to its definition;</li>
 *   <li>{@link #element}: the feature element documented at an offset, such as a scenario's Feature;</li>
 *   <li>{@link #hook}: a hook, by its id in the feature's glue.</li>
 * </ul>
 *
 * <p>A link leads to that element's documentation in the same popup: a feature element's from this plugin, glue's from
 * its own language.</p>
 */
public final class FeatureDocLinks implements DocumentationLinkHandler {

    private static final String SCHEME = "pickleflow-feature:";
    private static final String REFERENCE = SCHEME + "ref:";
    private static final String ELEMENT = SCHEME + "at:";
    private static final String HOOK = SCHEME + "hook:";

    /** @return a link to what the reference at {@code offset} of the documented file resolves to */
    static @NotNull String reference(int offset) {
        return REFERENCE + offset;
    }

    /** @return a link to the documentation of the feature element at {@code offset} of the documented file */
    static @NotNull String element(int offset) {
        return ELEMENT + offset;
    }

    /** @return a link to the hook with id {@code id} in the documented file's glue */
    static @NotNull String hook(@NotNull String id) {
        return HOOK + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    @Override
    public @Nullable LinkResolveResult resolveLink(@NotNull DocumentationTarget target, @NotNull String url) {
        if (!(target instanceof FeatureDocTarget from) || !url.startsWith(SCHEME)) {
            return null;
        }
        PsiFile file = from.file();
        DocumentationTarget to;
        if (url.startsWith(REFERENCE)) {
            to = targetOf(resolve(file, offset(url, REFERENCE)));
        } else if (url.startsWith(ELEMENT)) {
            to = FeatureDocTarget.at(file, offset(url, ELEMENT));
        } else {
            String id = URLDecoder.decode(url.substring(HOOK.length()), StandardCharsets.UTF_8);
            to = targetOf(FeatureDocContext.of(file).analysis().glue().hookResolver().apply(id));
        }
        return to == null ? null : LinkResolveResult.resolvedTarget(to);
    }

    private static int offset(String url, String prefix) {
        try {
            return Integer.parseInt(url.substring(prefix.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * @return where Ctrl+click at {@code offset} goes: the narrowest reference there, resolved, as a value's reference
     *         narrows its step's
     */
    static @Nullable PsiElement resolve(PsiFile file, int offset) {
        PsiReference reference = offset >= 0 ? narrowest(file.findReferenceAt(offset), offset) : null;
        if (reference instanceof PsiPolyVariantReference poly) {
            for (ResolveResult result : poly.multiResolve(false)) {
                if (result.getElement() != null) {
                    return result.getElement();
                }
            }
            return null;
        }
        return reference != null ? reference.resolve() : null;
    }

    /**
     * @return of the references at {@code offset}, the one whose range is the narrowest: the platform gathers the
     *         references of an offset into one, which resolves to the first of them, not the narrowest
     */
    private static @Nullable PsiReference narrowest(@Nullable PsiReference found, int offset) {
        if (!(found instanceof PsiMultiReference multi)) {
            return found;
        }
        PsiReference narrowest = null;
        for (PsiReference reference : multi.getReferences()) {
            TextRange range = reference.getAbsoluteRange();
            if (range.containsOffset(offset) && offset < range.getEndOffset()
                    && (narrowest == null || range.getLength() < narrowest.getAbsoluteRange().getLength())) {
                narrowest = reference;
            }
        }
        return narrowest != null ? narrowest : found;
    }

    /** @return the documentation of {@code element}: this plugin's for a feature element, else its own language's */
    private static @Nullable DocumentationTarget targetOf(@Nullable PsiElement element) {
        if (element == null || !element.isValid()) {
            return null;
        }
        if (element.getContainingFile() instanceof ExtendedGherkinFile feature) {
            return FeatureDocTarget.at(feature, element.getTextOffset());
        }
        return UtilKt.createPsiDocumentationTarget(element, null);
    }
}
