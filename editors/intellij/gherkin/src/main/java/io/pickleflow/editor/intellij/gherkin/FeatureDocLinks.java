package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.platform.backend.documentation.DocumentationLinkHandler;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.documentation.LinkResolveResult;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiPolyVariantReference;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.impl.source.resolve.reference.impl.PsiMultiReference;
import io.pickleflow.editor.intellij.gherkin.api.GherkinDocumentationTargets;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The links of a feature file's documentation, and where they lead. There are six kinds:
 *
 * <ul>
 *   <li>{@link #reference}: what the reference at an offset resolves to, so a link leads where Ctrl+click there does;</li>
 *   <li>{@link #element}: the feature element documented at an offset, such as a scenario's Feature;</li>
 *   <li>{@link #hook}: a hook, by its id in the feature's glue;</li>
 *   <li>{@link #configurer}: a configurer, by its id in the feature's glue;</li>
 *   <li>{@link #step}: a step definition, by its id in the feature's glue;</li>
 *   <li>{@link #parameterType}: a step's parameter type, by its step id and placeholder in the feature's glue.</li>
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
    private static final String CONFIGURER = SCHEME + "configurer:";
    private static final String STEP = SCHEME + "step:";
    private static final String PARAMETER_TYPE = SCHEME + "param:";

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

    /** @return a link to the configurer with id {@code id} in the documented file's glue */
    static @NotNull String configurer(@NotNull String id) {
        return CONFIGURER + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    /** @return a link to the step definition with id {@code id} in the documented file's glue */
    static @NotNull String step(@NotNull String id) {
        return STEP + URLEncoder.encode(id, StandardCharsets.UTF_8);
    }

    /** @return a link to the parameter type for {@code placeholder} of {@code stepId} in the documented file's glue */
    static @NotNull String parameterType(@NotNull String stepId, @NotNull String placeholder) {
        return PARAMETER_TYPE + URLEncoder.encode(stepId, StandardCharsets.UTF_8) + ":"
                + URLEncoder.encode(placeholder, StandardCharsets.UTF_8);
    }

    @Override
    public @Nullable LinkResolveResult resolveLink(@NotNull DocumentationTarget target, @NotNull String url) {
        if (!(target instanceof FeatureDocTarget from)) {
            PsiElement linked = GherkinDocumentationTargets.resolvePsiLink(target, url);
            DocumentationTarget resolved = targetOf(linked);
            return resolved != null ? LinkResolveResult.resolvedTarget(resolved) : null;
        }
        if (!url.startsWith(SCHEME)) {
            return null;
        }
        PsiFile file = from.file();
        if (!file.isValid()) {
            return null;
        }
        DocumentationTarget to = null;
        if (url.startsWith(REFERENCE)) {
            to = targetOf(resolve(file, offset(url, REFERENCE)));
        } else if (url.startsWith(ELEMENT)) {
            to = FeatureDocTarget.at(file, offset(url, ELEMENT));
        } else if (url.startsWith(HOOK)) {
            String id = decode(url.substring(HOOK.length()));
            if (id != null) {
                to = targetOf(FeatureDocContext.of(file).analysis().glue().hookResolver().apply(id));
            }
        } else if (url.startsWith(CONFIGURER)) {
            String id = decode(url.substring(CONFIGURER.length()));
            if (id != null) {
                to = targetOf(FeatureDocContext.of(file).analysis().glue().configurerResolver().apply(id));
            }
        } else if (url.startsWith(STEP)) {
            String id = decode(url.substring(STEP.length()));
            if (id != null) {
                to = targetOf(FeatureDocContext.of(file).analysis().glue().stepResolver().apply(id));
            }
        } else if (url.startsWith(PARAMETER_TYPE)) {
            String rest = url.substring(PARAMETER_TYPE.length());
            int sep = rest.indexOf(':');
            if (sep >= 0) {
                String stepId = decode(rest.substring(0, sep));
                String placeholder = decode(rest.substring(sep + 1));
                if (stepId != null && placeholder != null) {
                    to = targetOf(FeatureDocContext.of(file).analysis().glue()
                            .parameterTypeResolver().apply(stepId, placeholder));
                }
            }
        }
        return to == null ? null : LinkResolveResult.resolvedTarget(to);
    }

    private static @Nullable String decode(@NotNull String encoded) {
        try {
            return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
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
        return GherkinDocumentationTargets.forElement(element);
    }
}
