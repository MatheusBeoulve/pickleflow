package io.pickleflow.editor.intellij.java.execution;

import com.intellij.execution.Location;
import com.intellij.execution.PsiLocation;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.OrderEnumerator;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinPsi;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Shared helpers for resolving PickleFlow run targets, classpath availability, helper jars, and editable source
 * locations inside IntelliJ IDEA.
 */
public final class PickleFlowRunSupport {

    /** Fully qualified main class launched in the user project's test JVM. */
    public static final String MAIN_CLASS = "io.pickleflow.runner.core.PickleFlowMain";

    /** Protocol prefix emitted by {@code pickleflow-reporting-teamcity} for test location hints. */
    public static final String LOCATION_PROTOCOL = "pickleflow";

    /** Helper jar filename packaged under {@code lib/rt/} of the {@code io.pickleflow.java} plugin. */
    private static final String TEAMCITY_JAR_NAME = "pickleflow-reporting-teamcity.jar";

    private PickleFlowRunSupport() {}

    /**
     * Resolved runnable target inside a feature file.
     *
     * @param kind         target kind ({@link PickleFlowRunTargetKind#FEATURE_FILE} or {@link PickleFlowRunTargetKind#LINE})
     * @param resourcePath classpath-relative resource path using forward slashes
     * @param line         1-based keyword or data-row line, or {@code 0} for whole file
     * @param displayName  short human-readable label for configuration naming
     */
    public record ResolvedTarget(
            @NotNull PickleFlowRunTargetKind kind,
            @NotNull String resourcePath,
            int line,
            @NotNull String displayName) {}

    /**
     * Checks whether {@value #MAIN_CLASS} is available on {@code module}'s test classpath. Returns {@code true} while
     * indexing (dumb mode) so callers do not fail spuriously before indexes are ready.
     */
    public static boolean hasMainClass(@NotNull Module module) {
        Project project = module.getProject();
        if (DumbService.isDumb(project)) {
            return true;
        }
        GlobalSearchScope scope = GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true);
        return JavaPsiFacade.getInstance(project).findClass(MAIN_CLASS, scope) != null;
    }

    /**
     * Computes the classpath-relative forward-slash path of {@code file} under its owning source or resource root,
     * falling back to the project base path when outside a root.
     */
    public static @NotNull String resourcePath(@NotNull Project project, @NotNull VirtualFile file) {
        VirtualFile root = ProjectFileIndex.getInstance(project).getSourceRootForFile(file);
        if (root != null) {
            String relative = VfsUtilCore.getRelativePath(file, root, '/');
            if (relative != null && !relative.isEmpty()) {
                return relative;
            }
        }
        String basePath = project.getBasePath();
        if (basePath != null) {
            VirtualFile baseDir = LocalFileSystem.getInstance().findFileByPath(basePath);
            if (baseDir != null) {
                String relative = VfsUtilCore.getRelativePath(file, baseDir, '/');
                if (relative != null && !relative.isEmpty()) {
                    return relative;
                }
            }
        }
        return file.getName();
    }

    /**
     * Resolves the enclosing runnable target (feature, rule, scenario/outline, examples, or examples data row) for a
     * PSI element inside an {@link ExtendedGherkinFile}.
     */
    public static @Nullable ResolvedTarget resolveTarget(@NotNull PsiElement element) {
        PsiFile file = element.getContainingFile();
        if (!(file instanceof ExtendedGherkinFile)) {
            return null;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf == null) {
            return null;
        }
        Project project = file.getProject();
        String path = resourcePath(project, vf);
        Document document = PsiDocumentManager.getInstance(project).getDocument(file);
        if (document == null) {
            return new ResolvedTarget(PickleFlowRunTargetKind.FEATURE_FILE, path, 0, vf.getNameWithoutExtension());
        }

        for (PsiElement current = element; current != null && !(current instanceof PsiFile); current = current.getParent()) {
            NodeKind kind = ExtendedGherkinPsi.kind(current);
            if (kind == null) {
                continue;
            }
            if (kind == NodeKind.ROW && isExamplesDataRow(current)) {
                int line = lineOfOffset(document, current.getTextRange().getStartOffset());
                return new ResolvedTarget(PickleFlowRunTargetKind.LINE, path, line, vf.getName() + ":" + line);
            }
            if (kind == NodeKind.SCENARIO || kind == NodeKind.EXAMPLES
                    || kind == NodeKind.RULE || kind == NodeKind.FEATURE) {
                PsiElement keyword = findDirectKeyword(current, kind);
                int offset = keyword != null
                        ? keyword.getTextRange().getStartOffset()
                        : current.getTextRange().getStartOffset();
                int line = lineOfOffset(document, offset);
                String name = kind == NodeKind.FEATURE
                        ? vf.getNameWithoutExtension()
                        : vf.getName() + ":" + line;
                return new ResolvedTarget(PickleFlowRunTargetKind.LINE, path, line, name);
            }
        }
        return new ResolvedTarget(PickleFlowRunTargetKind.FEATURE_FILE, path, 0, vf.getNameWithoutExtension());
    }

    /**
     * Checks whether {@code element} is a keyword leaf token that should carry a gutter Run icon.
     */
    public static boolean isRunnableKeywordToken(@NotNull PsiElement element) {
        if (element.getFirstChild() != null) {
            return false;
        }
        IElementType type = element.getNode().getElementType();
        return type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.FEATURE_KEYWORD))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.RULE_KEYWORD))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_KEYWORD))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_OUTLINE_KEYWORD))
                || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.EXAMPLES_KEYWORD));
    }

    /**
     * Resolves the packaged {@code pickleflow-reporting-teamcity.jar} shipped in {@code lib/rt/} next to this plugin's
     * jar, or {@code null} if not found.
     */
    public static @Nullable Path findTeamCityReporterJar() {
        String ownJar = PathManager.getJarPathForClass(PickleFlowRunSupport.class);
        if (ownJar == null) {
            return null;
        }
        Path jarPath = Path.of(ownJar);
        Path parent = jarPath.getParent();
        if (parent == null) {
            return null;
        }
        Path candidate = parent.resolve("rt").resolve(TEAMCITY_JAR_NAME);
        if (Files.isRegularFile(candidate)) {
            return candidate;
        }
        // Fallback when running directly from a Gradle sandbox where version suffix may be present.
        Path rtDir = parent.resolve("rt");
        if (Files.isDirectory(rtDir)) {
            try (var stream = Files.list(rtDir)) {
                return stream
                        .filter(p -> {
                            String name = p.getFileName().toString();
                            return name.startsWith("pickleflow-reporting-teamcity") && name.endsWith(".jar");
                        })
                        .findFirst()
                        .orElse(null);
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * Resolves a {@code pickleflow://<resourcePath>[:<line>]} hint back to an editable source-root {@code .feature}
     * file location for IntelliJ test-tree navigation.
     */
    public static @NotNull List<Location<?>> resolveSourceLocation(
            @NotNull Project project,
            @NotNull String pathHint) {
        String resourcePath = pathHint.trim();
        int line = 0;
        int colon = resourcePath.lastIndexOf(':');
        if (colon > 1) {
            String suffix = resourcePath.substring(colon + 1);
            if (!suffix.isEmpty() && suffix.chars().allMatch(Character::isDigit)) {
                try {
                    line = Integer.parseInt(suffix);
                    resourcePath = resourcePath.substring(0, colon);
                } catch (NumberFormatException ignored) {
                    line = 0;
                }
            }
        }
        String normalized = resourcePath.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }

        VirtualFile match = findInSourceRoots(project, normalized);
        if (match == null) {
            return List.of();
        }
        PsiFile psiFile = PsiManager.getInstance(project).findFile(match);
        if (psiFile == null) {
            return List.of();
        }
        if (line > 0) {
            Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
            if (document != null && line <= document.getLineCount()) {
                int offset = document.getLineStartOffset(line - 1);
                PsiElement target = psiFile.findElementAt(offset);
                if (target != null) {
                    return List.of(PsiLocation.fromPsiElement(project, target));
                }
            }
        }
        return List.of(PsiLocation.fromPsiElement(project, psiFile));
    }

    /**
     * Returns the TestStateStorage URL for a runnable target.
     */
    public static @NotNull String testStateUrl(@NotNull String resourcePath, int line) {
        return line > 0
                ? LOCATION_PROTOCOL + "://" + resourcePath + ":" + line
                : LOCATION_PROTOCOL + "://" + resourcePath;
    }

    /**
     * Checks whether {@code dir} contains at least one {@code .feature} file directly or inside a subdirectory.
     */
    public static boolean containsFeatureFile(@NotNull VirtualFile dir) {
        if (!dir.isDirectory()) {
            return false;
        }
        for (VirtualFile child : dir.getChildren()) {
            if (child.isDirectory()) {
                if (containsFeatureFile(child)) {
                    return true;
                }
            } else if ("feature".equalsIgnoreCase(child.getExtension())) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable VirtualFile findInSourceRoots(Project project, String relativePath) {
        VirtualFile[] roots = OrderEnumerator.orderEntries(project).sources().getRoots();
        for (VirtualFile root : roots) {
            VirtualFile candidate = root.findFileByRelativePath(relativePath);
            if (candidate != null && !candidate.isDirectory()) {
                return candidate;
            }
        }
        VirtualFile[] testRoots = OrderEnumerator.orderEntries(project).withoutLibraries().getSourceRoots();
        for (VirtualFile root : testRoots) {
            VirtualFile candidate = root.findFileByRelativePath(relativePath);
            if (candidate != null && !candidate.isDirectory()) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isExamplesDataRow(PsiElement row) {
        PsiElement table = row.getParent();
        if (table == null || ExtendedGherkinPsi.kind(table) != NodeKind.DATA_TABLE) {
            return false;
        }
        PsiElement examples = table.getParent();
        if (examples == null || ExtendedGherkinPsi.kind(examples) != NodeKind.EXAMPLES) {
            return false;
        }
        // The first ROW child of an Examples table is the header row.
        for (PsiElement sibling = table.getFirstChild(); sibling != null; sibling = sibling.getNextSibling()) {
            if (ExtendedGherkinPsi.kind(sibling) == NodeKind.ROW) {
                return !sibling.equals(row);
            }
        }
        return false;
    }

    private static @Nullable PsiElement findDirectKeyword(PsiElement container, NodeKind kind) {
        for (PsiElement child = container.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getFirstChild() != null) {
                continue;
            }
            IElementType type = child.getNode().getElementType();
            boolean matches = switch (kind) {
                case FEATURE -> type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.FEATURE_KEYWORD));
                case RULE -> type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.RULE_KEYWORD));
                case SCENARIO -> type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_KEYWORD))
                        || type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.SCENARIO_OUTLINE_KEYWORD));
                case EXAMPLES -> type.equals(ExtendedGherkinTokenTypes.tokenType(TokenKind.EXAMPLES_KEYWORD));
                default -> false;
            };
            if (matches) {
                return child;
            }
        }
        return null;
    }

    private static int lineOfOffset(Document document, int offset) {
        int clamped = Math.max(0, Math.min(offset, document.getTextLength()));
        TextRange range = new TextRange(clamped, clamped);
        return document.getLineNumber(range.getStartOffset()) + 1;
    }
}
