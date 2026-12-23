package io.github.pickleflow.glue.tck;

import java.util.List;
import java.util.Objects;

/**
 * One case of the glue contract: the glue of one package, {@code tck.<name>}, written in one or more JVM languages.
 *
 * @param name    the case's name, such as {@code steps}
 * @param sources its source files
 */
public record GlueCase(String name, List<Source> sources) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public GlueCase {
        Objects.requireNonNull(name, "name");
        sources = List.copyOf(sources);
    }

    /**
     * @return the package of its glue, such as {@code tck.steps}
     */
    public String packageName() {
        return "tck." + name;
    }

    /**
     * @return the path of its package in a class or source directory, such as {@code tck/steps/}
     */
    public String packagePath() {
        return "tck/" + name + "/";
    }

    /**
     * One source file of a case.
     *
     * @param path its path from the source root, such as {@code tck/steps/ShopSteps.java}
     * @param text its text
     */
    public record Source(String path, String text) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Source {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(text, "text");
        }
    }
}
