package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind;
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering;
import com.intellij.codeInsight.codeVision.settings.CodeVisionGroupSettingProvider;
import com.intellij.codeInsight.hints.codeVision.CodeVisionProviderBase;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.jspecify.annotations.Nullable;

import java.awt.event.MouseEvent;
import java.util.List;

/**
 * Shows, at a glue declaration of any JVM language UAST reads (Java, Kotlin, Groovy), what of the feature files it
 * leads to: the same {@link GlueFeatureUses} as its gutter
 * icon, by text, popup and target, such as {@code 3 feature steps} or {@code wraps 2 scenarios, 1 feature}. Java's own
 * usage count leaves glue out, as glue is used implicitly; this hint comes right after it.
 *
 * <p>One provider per {@link GlueKind}, each its own Code Vision group, so each can be turned off under
 * Settings | Editor | Inlay Hints | Code Vision, as its gutter icon can under Gutter Icons. A declaration nothing in a
 * feature uses shows nothing: an inspection reports it.</p>
 */
public abstract class GlueCodeVisionProvider extends CodeVisionProviderBase {

    /** The id of Java's own usage count, which these follow. */
    private static final String JAVA_REFERENCES = "java.references";

    private final GlueKind kind;

    GlueCodeVisionProvider(GlueKind kind) {
        this.kind = kind;
    }

    @Override
    public final boolean acceptsFile(PsiFile file) {
        return UastGlueDeclarations.readable(file);
    }

    @Override
    public final boolean acceptsElement(PsiElement element) {
        PsiElement declaration = UastGlueDeclarations.declaredBy(element);
        return declaration != null && GlueKind.of(declaration) == kind;
    }

    @Override
    public final @Nullable String getHint(PsiElement element, PsiFile file) {
        PsiElement declaration = UastGlueDeclarations.declaredBy(element);
        GlueFeatureUses uses = declaration != null ? GlueFeatureUses.of(declaration) : null;
        return uses != null ? uses.label() : null;
    }

    /**
     * Leads where a click on the declaration's gutter icon does: its uses are read in the background, once indexing has
     * ended, then shown as the gutter shows them.
     */
    @Override
    public final void handleClick(Editor editor, PsiElement element, @Nullable MouseEvent event) {
        PsiElement declaration = UastGlueDeclarations.declaredBy(element);
        if (declaration != null) {
            GlueFeatureUses.navigate(declaration, kind, editor, event);
        }
    }

    @Override
    public final String getId() {
        return kind.codeVisionGroup();
    }

    @Override
    public final String getGroupId() {
        return kind.codeVisionGroup();
    }

    @Override
    public final String getName() {
        return kind.settingName();
    }

    @Override
    public final CodeVisionAnchorKind getDefaultAnchor() {
        return CodeVisionAnchorKind.Default;
    }

    @Override
    public final List<CodeVisionRelativeOrdering> getRelativeOrderings() {
        return List.of(new CodeVisionRelativeOrdering.CodeVisionRelativeOrderingAfter(JAVA_REFERENCES));
    }

    /** Shows at a step definition how many feature steps it matches. */
    public static final class Steps extends GlueCodeVisionProvider {
        public Steps() {
            super(GlueKind.STEPS);
        }
    }

    /** Shows at a parameter type or a converter how many steps and Examples values it converts. */
    public static final class Converters extends GlueCodeVisionProvider {
        public Converters() {
            super(GlueKind.CONVERTERS);
        }
    }

    /** Shows at a {@code @Meta} type how many tags name it, and at a policy how many tags of the types given it. */
    public static final class Tags extends GlueCodeVisionProvider {
        public Tags() {
            super(GlueKind.TAGS);
        }
    }

    /** Shows at a hook which features, rules and scenarios it wraps. */
    public static final class Hooks extends GlueCodeVisionProvider {
        public Hooks() {
            super(GlueKind.HOOKS);
        }
    }

    /** Shows at a configurer which features, rules and scenarios it configures. */
    public static final class Configurers extends GlueCodeVisionProvider {
        public Configurers() {
            super(GlueKind.CONFIGURERS);
        }
    }

    /** The Settings entry of one kind's Code Vision group: its name and what it shows. */
    public abstract static class Group implements CodeVisionGroupSettingProvider {

        private final GlueKind kind;

        Group(GlueKind kind) {
            this.kind = kind;
        }

        @Override
        public final String getGroupId() {
            return kind.codeVisionGroup();
        }

        @Override
        public final String getGroupName() {
            return kind.settingName();
        }

        @Override
        public final String getDescription() {
            return kind.settingDescription();
        }

        public static final class Steps extends Group {
            public Steps() {
                super(GlueKind.STEPS);
            }
        }

        public static final class Converters extends Group {
            public Converters() {
                super(GlueKind.CONVERTERS);
            }
        }

        public static final class Tags extends Group {
            public Tags() {
                super(GlueKind.TAGS);
            }
        }

        public static final class Hooks extends Group {
            public Hooks() {
                super(GlueKind.HOOKS);
            }
        }

        public static final class Configurers extends Group {
            public Configurers() {
                super(GlueKind.CONFIGURERS);
            }
        }
    }
}
