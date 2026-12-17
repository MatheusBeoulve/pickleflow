package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.TestOnly;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The parses of a project's feature files: one per edit, the PSI parser's, which the file's syntax-only tree and its
 * analysis then share. A reparse builds the tree of a copy of the file, so the latest trees are kept by their text.
 */
@Service(Service.Level.PROJECT)
public final class ExtendedGherkinParses {

    /** A tree, with the dialects it was parsed in. */
    record Parsed(@NotNull GherkinDialects dialects, @NotNull SyntaxTree tree) {}

    /** How many of the latest parses are kept for files to take: enough for the files being edited at once. */
    private static final int RECENT = 16;

    private static final AtomicLong PARSES = new AtomicLong();

    /** The trees {@link ExtendedGherkinParser} built latest, by their text, oldest first. */
    private final Map<String, Parsed> recent = Collections.synchronizedMap(
            new LinkedHashMap<>(RECENT, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Parsed> eldest) {
                    return size() > RECENT;
                }
            });

    static @NotNull ExtendedGherkinParses getInstance(@NotNull Project project) {
        return project.getService(ExtendedGherkinParses.class);
    }

    /** @return how many times a feature's text has been parsed, for tests to tell a parse from a reused tree */
    @TestOnly
    public static long parses() {
        return PARSES.get();
    }

    /** Parses {@code text}, counting it. */
    static @NotNull SyntaxTree parse(@NotNull GherkinDialects dialects, @NotNull CharSequence text) {
        PARSES.incrementAndGet();
        return new GherkinSyntaxParser(dialects).parse(text);
    }

    /** Keeps a tree a file's PSI was built from, so that the file's syntax-only tree is not parsed again. */
    void parsed(@NotNull GherkinDialects dialects, @NotNull SyntaxTree tree) {
        recent.put(tree.text(), new Parsed(dialects, tree));
    }

    /**
     * @return the tree of {@code file}, in the project's dialects: the one its PSI was built from when the text and
     *         dialects are the same, kept until the file or the project's roots change
     */
    @SuppressWarnings("ReferenceEquality") // dialects are one cached instance until they change
    static @NotNull Parsed syntaxOf(@NotNull PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> {
            Project project = file.getProject();
            GherkinDialects dialects = ExtendedGherkinDialects.of(project);
            String text = file.getText();
            Parsed parsed = project.isDefault() ? null : getInstance(project).recent.get(text);
            Parsed syntax = parsed != null && parsed.dialects() == dialects && parsed.tree().text().equals(text)
                    ? parsed
                    : new Parsed(dialects, parse(dialects, text));
            return CachedValueProvider.Result.create(syntax, file, ProjectRootModificationTracker.getInstance(project),
                    project.getService(ExtendedGherkinDialects.class).dialectChanges());
        });
    }
}
