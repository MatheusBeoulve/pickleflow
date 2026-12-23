package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.IconLoader;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinIcons;
import io.github.pickleflow.gherkin.syntax.NodeKind;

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
     * @return its icon in the Structure tool window, in Go to Symbol and in documentation
     */
    public static Icon of(NodeKind kind) {
        return node(kind).icon();
    }

    /**
     * @param kind the kind of an outlined node
     * @return its icon as documentation names it: the same icon as {@link #of}, by its path in {@link AllIcons}
     */
    public static String documentationId(NodeKind kind) {
        return node(kind).id();
    }

    /** An icon, with its path in {@link AllIcons}, by which documentation HTML names it. */
    private record NodeIcon(String id, Icon icon) {}

    private static NodeIcon node(NodeKind kind) {
        return switch (kind) {
            case FEATURE -> new NodeIcon("AllIcons.Nodes.Module", AllIcons.Nodes.Module);
            case RULE -> new NodeIcon("AllIcons.Nodes.Package", AllIcons.Nodes.Package);
            case BACKGROUND -> new NodeIcon("AllIcons.Nodes.ConfigFolder", AllIcons.Nodes.ConfigFolder);
            case SCENARIO -> new NodeIcon("AllIcons.Nodes.Method", AllIcons.Nodes.Method);
            case EXAMPLES -> new NodeIcon("AllIcons.Nodes.DataTables", AllIcons.Nodes.DataTables);
            default -> new NodeIcon("AllIcons.Nodes.Annotationtype", AllIcons.Nodes.Annotationtype);
        };
    }
}
