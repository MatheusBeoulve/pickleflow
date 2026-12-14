package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.codeInsight.documentation.DocumentationManagerProtocol;
import com.intellij.lang.Language;
import com.intellij.lang.LanguageDocumentation;
import com.intellij.lang.documentation.CompositeDocumentationProvider;
import com.intellij.lang.documentation.DocumentationProvider;
import com.intellij.model.Pointer;
import com.intellij.navigation.ItemPresentation;
import com.intellij.navigation.NavigationItem;
import com.intellij.openapi.util.Iconable;
import com.intellij.platform.backend.documentation.DocumentationResult;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.platform.backend.presentation.TargetPresentationBuilder;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Public-API {@link DocumentationTarget} adapters for foreign {@link PsiElement}s, avoiding IntelliJ Platform's internal
 * {@code UtilKt.createPsiDocumentationTarget} helper.
 */
@SuppressWarnings("UnstableApiUsage") // DocumentationTarget/Pointer/TargetPresentation are the only platform doc APIs
public final class GherkinDocumentationTargets {

    private GherkinDocumentationTargets() {}

    /**
     * Builds a {@link DocumentationTarget} delegating presentation, navigation, hint, and HTML documentation to the
     * element's registered {@link DocumentationProvider}s.
     *
     * @param element the target PSI element
     * @return a public-API documentation target for {@code element}
     */
    public static @NotNull DocumentationTarget forElement(@NotNull PsiElement element) {
        return new PsiElementDocTarget(element);
    }

    /**
     * Resolves a {@code psi_element://} documentation link clicked inside a target produced by {@link #forElement}.
     *
     * @param target the active documentation target
     * @param url    the clicked link URL
     * @return the resolved PSI element, or {@code null} when {@code target} is not ours or the link does not resolve
     */
    public static @Nullable PsiElement resolvePsiLink(@NotNull DocumentationTarget target, @NotNull String url) {
        if (!(target instanceof PsiElementDocTarget psiTarget)
                || !url.startsWith(DocumentationManagerProtocol.PSI_ELEMENT_PROTOCOL)) {
            return null;
        }
        PsiElement element = psiTarget.element;
        if (!element.isValid()) {
            return null;
        }
        String link = url.substring(DocumentationManagerProtocol.PSI_ELEMENT_PROTOCOL.length());
        return providerFor(element).getDocumentationElementForLink(element.getManager(), link, element);
    }

    private static @NotNull DocumentationProvider providerFor(@NotNull PsiElement element) {
        Set<DocumentationProvider> providers = new LinkedHashSet<>();
        Language elementLanguage = element.getLanguage();
        addIfNotNull(providers, LanguageDocumentation.INSTANCE.forLanguage(elementLanguage));
        PsiFile file = element.getContainingFile();
        if (file != null) {
            Language fileLanguage = file.getLanguage();
            if (!fileLanguage.is(elementLanguage)) {
                addIfNotNull(providers, LanguageDocumentation.INSTANCE.forLanguage(fileLanguage));
            }
            Language baseLanguage = file.getViewProvider().getBaseLanguage();
            if (!baseLanguage.is(fileLanguage) && !baseLanguage.is(elementLanguage)) {
                addIfNotNull(providers, LanguageDocumentation.INSTANCE.forLanguage(baseLanguage));
            }
        }
        return CompositeDocumentationProvider.wrapProviders(providers);
    }

    private static void addIfNotNull(Set<DocumentationProvider> target, @Nullable DocumentationProvider provider) {
        if (provider != null) {
            target.add(provider);
        }
    }

    private static final class PsiElementDocTarget implements DocumentationTarget {

        private final PsiElement element;

        private PsiElementDocTarget(@NotNull PsiElement element) {
            this.element = element;
        }

        @Override
        public @NotNull Pointer<? extends DocumentationTarget> createPointer() {
            SmartPsiElementPointer<PsiElement> pointer = SmartPointerManager.getInstance(element.getProject())
                    .createSmartPsiElementPointer(element);
            return () -> {
                PsiElement current = pointer.getElement();
                return current != null && current.isValid() ? new PsiElementDocTarget(current) : null;
            };
        }

        @Override
        public @NotNull TargetPresentation computePresentation() {
            ItemPresentation presentation = element instanceof NavigationItem nav ? nav.getPresentation() : null;
            String text = presentation != null ? presentation.getPresentableText() : null;
            if (text == null && element instanceof PsiNamedElement named) {
                text = named.getName();
            }
            if (text == null) {
                text = element.getText();
            }
            if (text == null) {
                text = element.toString();
            }
            Icon icon = element.getIcon(Iconable.ICON_FLAG_VISIBILITY | Iconable.ICON_FLAG_READ_STATUS);
            if (icon == null && presentation != null) {
                icon = presentation.getIcon(false);
            }
            TargetPresentationBuilder builder = TargetPresentation.builder(text).icon(icon);
            String location = presentation != null ? presentation.getLocationString() : null;
            if (location != null && !location.isBlank()) {
                builder = builder.containerText(location);
            }
            return builder.presentation();
        }

        @Override
        public @Nullable Navigatable getNavigatable() {
            return element.isValid() && element instanceof Navigatable nav ? nav : null;
        }

        @Override
        public @Nullable String computeDocumentationHint() {
            return element.isValid() ? providerFor(element).getQuickNavigateInfo(element, null) : null;
        }

        @Override
        public @Nullable DocumentationResult computeDocumentation() {
            if (!element.isValid()) {
                return null;
            }
            String html = providerFor(element).generateDoc(element, null);
            return html != null ? DocumentationResult.documentation(html) : null;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof PsiElementDocTarget that && element.equals(that.element);
        }

        @Override
        public int hashCode() {
            return element.hashCode();
        }
    }
}
