package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.navigation.ItemPresentation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;

/**
 * Presents a step or tag by its own first line, and a feature, rule or scenario by its header line, located by the
 * feature and scenario that contain it, so
 * navigation popups (gutter targets, find usages) read {@code Feature › Scenario} instead of the file's package.
 */
final class ExtendedGherkinPresentation implements ItemPresentation {

    private static final NodeKind[] CONTAINERS = {
            NodeKind.FEATURE, NodeKind.RULE, NodeKind.BACKGROUND, NodeKind.SCENARIO
    };

    private final PsiElement element;

    ExtendedGherkinPresentation(@NotNull PsiElement element) {
        this.element = element;
    }

    @Override
    public @NotNull String getPresentableText() {
        if (element instanceof ExtendedGherkinElement container && container.headerKeyword() != null) {
            // a header: from its keyword, past the tags above it
            String text = element.getText().substring(container.getTextOffset() - element.getTextRange().getStartOffset());
            int newline = text.indexOf('\n');
            return (newline < 0 ? text : text.substring(0, newline)).strip();
        }
        String text = element.getText().strip();
        int newline = text.indexOf('\n');
        return (newline < 0 ? text : text.substring(0, newline)).strip();
    }

    @Override
    public @Nullable String getLocationString() {
        List<String> names = new ArrayList<>();
        for (PsiElement current = element.getParent(); current != null && !(current instanceof PsiFile);
             current = current.getParent()) {
            String name = containerName(current.getNode());
            if (name != null) {
                names.add(0, name);
            }
        }
        PsiFile file = element.getContainingFile();
        String fileName = file != null ? file.getName() : null;
        if (names.isEmpty()) {
            return fileName;
        }
        String path = String.join(" › ", names);
        return fileName != null ? path + " · " + fileName : path;
    }

    @Override
    public @Nullable Icon getIcon(boolean unused) {
        return ExtendedGherkinFileType.INSTANCE.getIcon();
    }

    private static @Nullable String containerName(ASTNode node) {
        for (NodeKind kind : CONTAINERS) {
            if (ExtendedGherkinTokenTypes.nodeType(kind).equals(node.getElementType())) {
                ASTNode name = node.findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.NAME));
                if (name != null && !name.getText().isBlank()) {
                    return name.getText().strip();
                }
                return kind == NodeKind.BACKGROUND ? "Background" : null;
            }
        }
        return null;
    }
}
