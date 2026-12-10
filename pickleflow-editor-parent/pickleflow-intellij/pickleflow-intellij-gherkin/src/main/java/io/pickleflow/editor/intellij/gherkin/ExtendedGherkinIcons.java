package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.IconLoader;
import io.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import io.pickleflow.gherkin.syntax.NodeKind;

import javax.swing.Icon;

/**
 * The Extended Gherkin plugin's icons, from {@code /icons}; each has a {@code _dark} variant for dark themes.
 */
public final class ExtendedGherkinIcons {

    /** A feature file, and the Extended Gherkin language. */
    public static final Icon FEATURE = GherkinIcons.FEATURE;

    /** The Tag Query tool window. */
    public static final Icon TAG_QUERY = IconLoader.getIcon("/icons/tagQuery.svg", ExtendedGherkinIcons.class);

    private ExtendedGherkinIcons() {}

    /**
     * @param kind the kind of an outlined node, such as a Scenario or a tag
     * @return its icon in the Structure tool window and in Go to Symbol
     */
    public static Icon of(NodeKind kind) {
        return switch (kind) {
            case FEATURE -> AllIcons.Nodes.Module;
            case RULE -> AllIcons.Nodes.Package;
            case BACKGROUND -> AllIcons.Nodes.ConfigFolder;
            case SCENARIO -> AllIcons.Nodes.Method;
            case EXAMPLES -> AllIcons.Nodes.DataTables;
            default -> AllIcons.Nodes.Annotationtype;
        };
    }
}
