package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;

import javax.lang.model.SourceVersion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The names of generated specifications: the package of the feature file's directory, the class named after the file.
 */
final class Names {

    private Names() {}

    /**
     * @param path  a feature file's resource path, such as {@code features/checkout-flow.feature}
     * @param taken the class names already given, which this one joins
     * @return its specification's class, such as {@code features.CheckoutFlowSpecification}; a directory name that is
     *         no Java identifier is made one, and a class name already taken gets a number
     */
    static ClassName specification(String path, Set<String> taken) {
        String[] segments = path.split("/", -1);
        List<String> packages = new ArrayList<>();
        for (int i = 0; i < segments.length - 1; i++) {
            if (!segments[i].isEmpty()) {
                packages.add(identifier(segments[i]));
            }
        }
        String packageName = String.join(".", packages);
        String file = segments[segments.length - 1];
        String base = file.endsWith(".feature") ? file.substring(0, file.length() - ".feature".length()) : file;
        String simple = className(base) + "Specification";
        String candidate = simple;
        for (int n = 2; !taken.add(packageName + "." + candidate); n++) {
            candidate = simple + n;
        }
        return ClassName.get(packageName, candidate);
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
        return SourceVersion.isKeyword(identifier) ? identifier + "_" : identifier;
    }

    /** {@code checkout-flow} as {@code CheckoutFlow}: each run of letters and digits capitalized. */
    private static String className(String name) {
        StringBuilder out = new StringBuilder(name.length());
        boolean upper = true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = true;
            }
        }
        if (out.isEmpty() || !Character.isJavaIdentifierStart(out.charAt(0))) {
            out.insert(0, '_');
        }
        return out.toString().toLowerCase(Locale.ROOT).equals("") ? "_" : out.toString();
    }
}
