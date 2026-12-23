package io.github.pickleflow.glue.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The package of a feature file, which glue declared {@code PACKAGE} reaches: the directories of its path, each made a
 * Java identifier, such as {@code features.shop} for {@code features/shop/cart.feature}, or {@code my_flows} for
 * {@code my-flows/check-out.feature}.
 */
public final class FeaturePaths {

    /** The keywords of Java, and its literals: no package name part. */
    private static final Set<String> KEYWORDS = Set.of("abstract", "assert", "boolean", "break", "byte", "case",
            "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
            "final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short",
            "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try",
            "void", "volatile", "while", "true", "false", "null", "_", "non-sealed");

    private FeaturePaths() {}

    /**
     * @param path a feature file's path, such as {@code features/checkout-flow.feature}
     * @return its package, such as {@code features}; empty for a file at the root
     */
    public static String packageOf(String path) {
        String[] segments = path.replace('\\', '/').split("/", -1);
        List<String> packages = new ArrayList<>();
        for (int i = 0; i < segments.length - 1; i++) {
            if (!segments[i].isEmpty()) {
                packages.add(identifier(segments[i]));
            }
        }
        return String.join(".", packages);
    }

    /** {@code name} as a package name part: what no identifier holds becomes {@code _}. */
    private static String identifier(String name) {
        StringBuilder out = new StringBuilder(name.length() + 1);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(i == 0 ? (Character.isJavaIdentifierStart(c) ? c : '_')
                    : (Character.isJavaIdentifierPart(c) ? c : '_'));
        }
        if (!Character.isJavaIdentifierStart(name.charAt(0)) && Character.isJavaIdentifierPart(name.charAt(0))) {
            out.insert(0, '_');
            out.setCharAt(1, name.charAt(0));
        }
        String identifier = out.toString();
        return KEYWORDS.contains(identifier) ? identifier + "_" : identifier;
    }
}
