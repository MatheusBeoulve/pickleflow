package io.github.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.util.IconLoader;

import javax.swing.Icon;

/** The icons of feature files, for host-language plugins to show where they lead into features. */
public final class GherkinIcons {

    /** A feature file. */
    public static final Icon FEATURE = IconLoader.getIcon("/icons/feature.svg", GherkinIcons.class);

    private GherkinIcons() {}
}
