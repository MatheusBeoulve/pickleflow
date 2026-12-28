package io.github.pickleflow.intellij.java;

import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import org.jspecify.annotations.Nullable;

import javax.lang.model.SourceVersion;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits to glue written in Kotlin or Groovy, made on its text, as the plugin depends on neither language's plugin:
 * what the two write alike (annotations, {@code import a.b.C} lines, {@code @Glue(visibility = Glue.Visibility.X)}),
 * found through UAST and the PSI any language gives. Java glue is edited through its PSI instead.
 */
final class GlueSourceText {

    /** An import line: {@code import a.b.C}, {@code import a.b.*}, {@code import a.b.C as D}, with or without a {@code ;}. */
    private static final Pattern IMPORT = Pattern.compile(
            "^[ \\t]*import[ \\t]+(static[ \\t]+)?([\\w.]+?)(\\.\\*)?([ \\t]+as[ \\t]+\\w+)?[ \\t]*;?[ \\t]*$",
            Pattern.MULTILINE);
    private static final Pattern PACKAGE = Pattern.compile("^[ \\t]*package[ \\t]+[\\w.]+[ \\t]*;?[ \\t]*$",
            Pattern.MULTILINE);

    private GlueSourceText() {}

    /** A JVM language glue is written in, as this plugin writes it. */
    enum Language {
        JAVA("java", "java"),
        KOTLIN("kt", "kotlin"),
        GROOVY("groovy", "groovy");

        private static final Set<String> KOTLIN_KEYWORDS = Set.of("as", "break", "class", "continue", "do", "else",
                "false", "for", "fun", "if", "in", "interface", "is", "null", "object", "package", "return", "super",
                "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while");
        private static final Set<String> GROOVY_KEYWORDS = Set.of("as", "def", "in", "trait", "var");

        private final String extension;
        private final String sourceDirectory;

        Language(String extension, String sourceDirectory) {
            this.extension = extension;
            this.sourceDirectory = sourceDirectory;
        }

        /** @return the language {@code file} is written in, or {@code null} for one this plugin does not write */
        static @Nullable Language of(@Nullable PsiFile file) {
            if (file == null) {
                return null;
            }
            if (file instanceof PsiJavaFile && "JAVA".equals(file.getLanguage().getID())) {
                return JAVA;
            }
            return switch (file.getLanguage().getID()) {
                case "kotlin" -> KOTLIN;
                case "Groovy" -> GROOVY;
                default -> null;
            };
        }

        /** @return the extension of its source files, such as {@code kt} */
        String extension() {
            return extension;
        }

        /** @return the name its source roots usually have, such as {@code src/test/kotlin} */
        String sourceDirectory() {
            return sourceDirectory;
        }

        /** @return whether {@code name} cannot name a method in it */
        boolean isKeyword(String name) {
            return switch (this) {
                case JAVA -> SourceVersion.isKeyword(name);
                case KOTLIN -> KOTLIN_KEYWORDS.contains(name);
                case GROOVY -> SourceVersion.isKeyword(name) || GROOVY_KEYWORDS.contains(name);
            };
        }

        /** @return {@code text} as a string literal holding it literally: no template, no interpolation */
        String literal(String text) {
            StringBuilder literal = new StringBuilder();
            char quote = this == GROOVY ? '\'' : '"';
            literal.append(quote);
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                switch (c) {
                    case '\\' -> literal.append("\\\\");
                    case '\n' -> literal.append("\\n");
                    case '\t' -> literal.append("\\t");
                    case '$' -> literal.append(this == KOTLIN ? "\\$" : "$");
                    default -> {
                        if (c == quote) {
                            literal.append('\\');
                        }
                        literal.append(c);
                    }
                }
            }
            return literal.append(quote).toString();
        }
    }

    /** The name an annotation is written with: {@code Glue} of {@code @Glue(visibility = ...)}. */
    static String annotationName(String annotationText) {
        String text = annotationText.startsWith("@") ? annotationText.substring(1) : annotationText;
        int arguments = text.indexOf('(');
        return (arguments >= 0 ? text.substring(0, arguments) : text).strip();
    }

    /** @return the simple name of {@code qualifiedName}: {@code C} of {@code a.b.C} */
    static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    /** @return the package of {@code qualifiedName}: {@code a.b} of {@code a.b.C} */
    static String packageOf(String qualifiedName) {
        int dot = qualifiedName.lastIndexOf('.');
        return dot < 0 ? "" : qualifiedName.substring(0, dot);
    }

    /**
     * Imports each class of {@code qualifiedNames} a Kotlin or Groovy file of {@code filePackage} does not see yet,
     * after its last import, else after its package statement, else at its start.
     *
     * @return what the file's text grew by before any offset past its imports
     */
    static int addImports(Document document, String filePackage, Collection<String> qualifiedNames) {
        String text = document.getText();
        List<String> missing = new ArrayList<>();
        for (String name : qualifiedNames) {
            if (!packageOf(name).equals(filePackage) && !imports(text, name) && !missing.contains(name)) {
                missing.add(name);
            }
        }
        if (missing.isEmpty()) {
            return 0;
        }
        StringBuilder lines = new StringBuilder();
        for (String name : missing) {
            lines.append("import ").append(name).append('\n');
        }
        int at;
        String inserted;
        Matcher imports = IMPORT.matcher(text);
        int lastImportEnd = -1;
        while (imports.find()) {
            lastImportEnd = imports.end();
        }
        if (lastImportEnd >= 0) {
            at = lastImportEnd;
            inserted = "\n" + lines.toString().stripTrailing();
        } else {
            Matcher packageLine = PACKAGE.matcher(text);
            if (packageLine.find()) {
                at = packageLine.end();
                inserted = "\n\n" + lines.toString().stripTrailing();
            } else {
                at = 0;
                inserted = lines + "\n";
            }
        }
        document.insertString(at, inserted);
        return inserted.length();
    }

    /**
     * Removes the import of {@code qualifiedName} from a Kotlin or Groovy file when its simple name appears nowhere else
     * in it any more.
     */
    static void removeImportIfUnused(Document document, String qualifiedName) {
        String text = document.getText();
        Matcher imports = IMPORT.matcher(text);
        int start = -1;
        int end = -1;
        StringBuilder outsideImports = new StringBuilder();
        int last = 0;
        while (imports.find()) {
            outsideImports.append(text, last, imports.start());
            last = imports.end();
            if (imports.group(1) == null && imports.group(3) == null && imports.group(4) == null
                    && imports.group(2).equals(qualifiedName)) {
                start = imports.start();
                end = imports.end();
            }
        }
        outsideImports.append(text, last, text.length());
        if (start < 0 || Pattern.compile("\\b" + Pattern.quote(simpleName(qualifiedName)) + "\\b")
                .matcher(outsideImports).find()) {
            return;
        }
        // the line, and its line break
        if (end < text.length() && text.charAt(end) == '\n') {
            end++;
        }
        document.deleteString(start, end);
    }

    /** Whether {@code text} imports {@code qualifiedName}, by name or with its package's {@code *}. */
    private static boolean imports(String text, String qualifiedName) {
        Matcher imports = IMPORT.matcher(text);
        while (imports.find()) {
            if (imports.group(1) != null || imports.group(4) != null) {
                continue;
            }
            String imported = imports.group(2);
            if (imports.group(3) != null ? imported.equals(packageOf(qualifiedName)) : imported.equals(qualifiedName)) {
                return true;
            }
        }
        return false;
    }

    /** Commits {@code file}'s document, for its PSI to read what was written on its text. */
    static void commit(PsiFile file) {
        PsiDocumentManager documents = PsiDocumentManager.getInstance(file.getProject());
        Document document = documents.getDocument(file);
        if (document != null) {
            documents.doPostponedOperationsAndUnblockDocument(document);
            documents.commitDocument(document);
        }
    }

    /** {@code file}'s document, ready for its text to be edited, or {@code null} if it has none. */
    static @Nullable Document editableDocument(PsiFile file) {
        PsiDocumentManager documents = PsiDocumentManager.getInstance(file.getProject());
        Document document = documents.getDocument(file);
        if (document != null) {
            documents.doPostponedOperationsAndUnblockDocument(document);
        }
        return document;
    }
}
