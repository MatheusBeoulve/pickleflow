package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.Location;
import com.intellij.execution.PsiLocation;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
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
import com.intellij.psi.util.PsiTreeUtil;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinPsi;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Shared helpers for resolving PickleFlow run targets, classpath availability, helper jars, and editable source
 * locations inside IntelliJ IDEA.
 */
public final class PickleFlowRunSupport {

    /** Fully qualified main class launched in the user project's test JVM. */
    public static final String MAIN_CLASS = "io.github.pickleflow.runner.PickleFlowMain";

    /** Protocol prefix the TeamCity reporter of {@code pickleflow-reporting} writes test location hints with. */
    public static final String LOCATION_PROTOCOL = "pickleflow";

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
            PickleFlowRunTargetKind kind,
            String resourcePath,
            int line,
            String displayName) {}

    /**
     * Checks whether {@value #MAIN_CLASS} is available on {@code module}'s test classpath. Returns {@code true} while
     * indexing (dumb mode) so callers do not fail spuriously before indexes are ready.
     */
    public static boolean hasMainClass(Module module) {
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
    public static String resourcePath(Project project, VirtualFile file) {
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
    public static @Nullable ResolvedTarget resolveTarget(PsiElement element) {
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
    public static boolean isRunnableKeywordToken(PsiElement element) {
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
     * Checks whether {@code element} is the first leaf of a data row of an {@code Examples} table, where the row's run
     * icon goes: each such row runs as a scenario of its own.
     */
    public static boolean isExamplesRowStart(PsiElement element) {
        if (element.getFirstChild() != null) {
            return false;
        }
        for (PsiElement current = element.getParent(); current != null && !(current instanceof PsiFile);
                current = current.getParent()) {
            if (ExtendedGherkinPsi.kind(current) == NodeKind.ROW) {
                return isExamplesDataRow(current) && PsiTreeUtil.getDeepestFirst(current).equals(element);
            }
        }
        return false;
    }

    /**
     * The text of the line a {@code pickleflow://<resourcePath>:<line>} location points at, stripped, as the feature
     * file in the project's sources has it now, or {@code null} when the location names no line or no such file.
     */
    public static @Nullable String lineText(Project project, String url) {
        String prefix = LOCATION_PROTOCOL + "://";
        int colon = url.lastIndexOf(':');
        if (!url.startsWith(prefix) || colon <= prefix.length()) {
            return null;
        }
        int line;
        try {
            line = Integer.parseInt(url.substring(colon + 1));
        } catch (NumberFormatException e) {
            return null; // a whole file, which has no line
        }
        String path = url.substring(prefix.length(), colon);
        return ReadAction.compute(() -> {
            if (project.isDisposed()) {
                return null;
            }
            VirtualFile file = findInSourceRoots(project, path);
            Document document = file == null ? null : FileDocumentManager.getInstance().getDocument(file);
            return document == null ? null : lineText(document, line);
        });
    }

    /** The text of 1-based {@code line} of {@code document}, stripped, or {@code null} past its end. */
    public static @Nullable String lineText(Document document, int line) {
        if (line < 1 || line > document.getLineCount()) {
            return null;
        }
        return document.getText(new TextRange(document.getLineStartOffset(line - 1),
                document.getLineEndOffset(line - 1))).strip();
    }

    /**
     * Resolves a {@code pickleflow://<resourcePath>[:<line>]} hint back to an editable source-root {@code .feature}
     * file location for IntelliJ test-tree navigation.
     */
    public static List<Location<?>> resolveSourceLocation(
            Project project,
            String pathHint) {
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
    public static String testStateUrl(String resourcePath, int line) {
        return line > 0
                ? LOCATION_PROTOCOL + "://" + resourcePath + ":" + line
                : LOCATION_PROTOCOL + "://" + resourcePath;
    }

    /**
     * Checks whether {@code dir} contains at least one {@code .feature} file directly or inside a subdirectory.
     */
    public static boolean containsFeatureFile(VirtualFile dir) {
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
