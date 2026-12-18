package io.pickleflow.processor;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LineMap;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.SourceLocation;
import org.jspecify.annotations.Nullable;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;

/**
 * Where the compilation's own elements are declared, as the interchange formats name places: a URI relative to the
 * directory of the file naming it, a line and a UTF-16 column. It asks javac's tree API, so with another compiler, or
 * for an element read from a class file, nothing is known: a producer then leaves the place out, never guessing it.
 */
final class SourcePositions {

    private final @Nullable Trees trees;

    SourcePositions(ProcessingEnvironment environment) {
        this.trees = trees(environment);
    }

    /**
     * A place of {@code element}.
     *
     * @param file   its source file
     * @param line   the line its declaration starts on, from 1
     * @param column the UTF-16 column there, from 1
     */
    record Position(Path file, int line, int column) {}

    /**
     * @param element an element of the compilation
     * @return where its declaration starts, with its annotations; {@code null} when that is not known
     */
    @Nullable Position of(Element element) {
        if (trees == null) {
            return null;
        }
        try {
            TreePath path = trees.getPath(element);
            if (path == null) {
                return null;
            }
            CompilationUnitTree unit = path.getCompilationUnit();
            URI file = unit.getSourceFile().toUri();
            long start = trees.getSourcePositions().getStartPosition(unit, path.getLeaf());
            if (!"file".equals(file.getScheme()) || start < 0) {
                return null;
            }
            LineMap lines = unit.getLineMap();
            long line = lines.getLineNumber(start);
            // javac's positions count chars, so the column counts UTF-16 code units, tabs as one
            long column = start - lines.getStartPosition(line) + 1;
            return new Position(Path.of(file), Math.toIntExact(line), Math.toIntExact(column));
        } catch (RuntimeException e) {
            return null; // a compiler whose trees are not javac's own
        }
    }

    /**
     * @param element a step method or a tag type of the compilation
     * @param base    the directory of the file that will name it
     * @return where it is declared, relative to {@code base}, or {@code null} when that is not known
     */
    @Nullable SourceLocation source(Element element, @Nullable Path base) {
        Position position = of(element);
        if (position == null || base == null) {
            return null;
        }
        String uri = relativeUri(base, position.file());
        return uri == null ? null
                : new SourceLocation(uri, new Location(position.line(), position.column()), symbol(element));
    }

    /**
     * @param base a directory
     * @param file a file
     * @return the file as a URI reference relative to {@code base}, such as {@code ../../src/Pay.java}, or
     *         {@code null} when it has none (another drive)
     */
    static @Nullable String relativeUri(Path base, Path file) {
        try {
            String relative = real(base).relativize(real(file)).toString().replace('\\', '/');
            return new URI(null, null, relative, null).toASCIIString();
        } catch (IllegalArgumentException | URISyntaxException e) {
            return null;
        }
    }

    /**
     * {@code path} with its links resolved, as far as it exists: two spellings of one place (such as macOS's
     * {@code /var} and {@code /private/var}) relate by their real path, not by climbing to the root.
     */
    private static Path real(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        try {
            return absolute.toRealPath();
        } catch (IOException e) {
            Path parent = absolute.getParent();
            Path name = absolute.getFileName();
            return parent == null || name == null ? absolute : real(parent).resolve(name);
        }
    }

    /** A type as its qualified name, a method as {@code type#name}. */
    private static String symbol(Element element) {
        if (element instanceof ExecutableElement method
                && method.getEnclosingElement() instanceof TypeElement owner) {
            return owner.getQualifiedName() + "#" + method.getSimpleName();
        }
        return element instanceof TypeElement type ? type.getQualifiedName().toString()
                : element.getSimpleName().toString();
    }

    private static @Nullable Trees trees(ProcessingEnvironment environment) {
        try {
            return Trees.instance(environment);
        } catch (IllegalArgumentException | LinkageError e) {
            return null; // not javac, or its tree API is not readable
        }
    }
}
