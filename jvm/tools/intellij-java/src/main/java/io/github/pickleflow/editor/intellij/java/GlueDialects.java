package io.github.pickleflow.editor.intellij.java;

import io.github.pickleflow.glue.model.api.GlueDialect;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/**
 * The glue dialects this plugin ships, such as Cucumber's: each applies to a project whose libraries hold its
 * marker, as the indexer applies it to a build's.
 */
final class GlueDialects {

    private static final List<GlueDialect> ALL = load();

    private GlueDialects() {}

    /** @return the dialects, in a stable order */
    static List<GlueDialect> all() {
        return ALL;
    }

    private static List<GlueDialect> load() {
        // the plugin's own class loader: the platform's, the context one, does not see the plugin's jars
        List<GlueDialect> dialects = new ArrayList<>();
        ServiceLoader.load(GlueDialect.class, GlueDialects.class.getClassLoader()).forEach(dialects::add);
        dialects.sort((a, b) -> a.id().compareTo(b.id()));
        return List.copyOf(dialects);
    }
}
