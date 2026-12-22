package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.navigation.GotoRelatedItem;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiNameIdentifierOwner;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import io.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;
import java.util.Collection;

/**
 * Marks, in the gutter, a glue declaration with what of the feature files it leads to: the same {@link GlueFeatureUses}
 * as its Code Vision hint, by tooltip, popup title and targets, opened by the platform's own target popup. One provider
 * per {@link GlueKind}, so each can be turned off under Settings | Editor | General | Gutter Icons. A
 * declaration nothing in a feature uses gets no mark.
 *
 * <p>It runs in the slow line-marker pass, and only for glue declarations of Java files, as the hint. The feature
 * elements are looked up only when the mark is clicked, or its related items are asked for, from the uses as they are
 * then, as the hint's click does.</p>
 */
public abstract class JavaGlueLineMarkerProvider extends RelatedItemLineMarkerProvider {

    private final GlueKind kind;

    JavaGlueLineMarkerProvider(GlueKind kind) {
        this.kind = kind;
    }

    @Override
    public final @NotNull String getName() {
        return kind.settingName();
    }

    @Override
    public final @NotNull Icon getIcon() {
        return GherkinIcons.FEATURE;
    }

    @Override
    protected final void collectNavigationMarkers(@NotNull PsiElement element,
                                                  @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        // a mark goes on the name of a declaration of this kind, in a Java file as the hint
        if (!(element instanceof PsiIdentifier identifier)
                || !(identifier.getContainingFile() instanceof PsiJavaFile)
                || !(identifier.getParent() instanceof PsiNameIdentifierOwner declaration)
                || !identifier.equals(declaration.getNameIdentifier())
                || GlueKind.of(declaration) != kind) {
            return;
        }
        GlueFeatureUses uses = GlueFeatureUses.of(declaration);
        if (uses == null) {
            return;
        }
        Project project = declaration.getProject();
        SmartPsiElementPointer<PsiElement> pointer = SmartPointerManager.createPointer(declaration);
        result.add(new RelatedItemLineMarkerInfo<>(
                identifier,
                identifier.getTextRange(),
                getIcon(),
                ignored -> uses.label(),
                null,
                (event, elt) -> GlueFeatureUses.navigate(pointer, project, uses.popupTitle(), null, event),
                GutterIconRenderer.Alignment.CENTER,
                () -> GotoRelatedItem.createItems(GlueFeatureUses.currentTargets(pointer), kind.settingName()),
                () -> kind.settingName()));
    }

    /** Marks a step definition with the feature steps it matches. */
    public static final class Steps extends JavaGlueLineMarkerProvider {
        public Steps() {
            super(GlueKind.STEPS);
        }
    }

    /** Marks a parameter type or a converter with the steps and Examples values it converts. */
    public static final class Converters extends JavaGlueLineMarkerProvider {
        public Converters() {
            super(GlueKind.CONVERTERS);
        }
    }

    /** Marks a {@code @Meta} type with the tags naming it, and a policy with the tags of the types given it. */
    public static final class Tags extends JavaGlueLineMarkerProvider {
        public Tags() {
            super(GlueKind.TAGS);
        }
    }

    /** Marks a hook with the features, rules and scenarios it wraps. */
    public static final class Hooks extends JavaGlueLineMarkerProvider {
        public Hooks() {
            super(GlueKind.HOOKS);
        }
    }

    /** Marks a configurer with the features, rules and scenarios it configures. */
    public static final class Configurers extends JavaGlueLineMarkerProvider {
        public Configurers() {
            super(GlueKind.CONFIGURERS);
        }
    }
}
