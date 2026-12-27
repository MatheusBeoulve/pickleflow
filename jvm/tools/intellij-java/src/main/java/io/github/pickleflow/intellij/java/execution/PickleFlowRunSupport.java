package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.Location;
import com.intellij.execution.PsiLocation;
import com.intellij.lang.ASTNode;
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
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryText;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.OutlineParameter;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TableCells;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinTokenTypes;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinFile;
import io.github.pickleflow.intellij.gherkin.psi.ExtendedGherkinPsi;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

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
     * @param line         1-based run-configuration line for {@link PickleFlowRunTargetKind#LINE}, or {@code 0} when
     *                     the run configuration targets the whole file (optionally narrowed by {@code query})
     * @param query        PickleFlow Query Language filter narrowing a {@link PickleFlowRunTargetKind#FEATURE_FILE}
     *                     target, or {@code ""} when none
     * @param stateLine    1-based keyword or data-row line for gutter test-state lookup, or {@code 0} when unavailable
     * @param displayName  short human-readable label for configuration naming and gutter tooltips
     */
    public record ResolvedTarget(
            PickleFlowRunTargetKind kind,
            String resourcePath,
            int line,
            String query,
            int stateLine,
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
            return new ResolvedTarget(
                    PickleFlowRunTargetKind.FEATURE_FILE, path, 0, "", 0, vf.getNameWithoutExtension());
        }

        for (PsiElement current = element; current != null && !(current instanceof PsiFile); current = current.getParent()) {
            NodeKind kind = ExtendedGherkinPsi.kind(current);
            if (kind == null) {
                continue;
            }
            if (kind == NodeKind.ROW && isExamplesDataRow(current)) {
                int line = lineOfOffset(document, current.getTextRange().getStartOffset());
                return new ResolvedTarget(
                        PickleFlowRunTargetKind.LINE, path, line, "", line, vf.getName() + ":" + line);
            }
            if (kind == NodeKind.SCENARIO || kind == NodeKind.EXAMPLES
                    || kind == NodeKind.RULE || kind == NodeKind.FEATURE) {
                PsiElement keyword = findDirectKeyword(current, kind);
                int offset = keyword != null
                        ? keyword.getTextRange().getStartOffset()
                        : current.getTextRange().getStartOffset();
                int stateLine = lineOfOffset(document, offset);
                String nodeName = nodeName(current);
                String displayName = !nodeName.isEmpty()
                        ? nodeName
                        : (kind == NodeKind.FEATURE ? vf.getNameWithoutExtension() : vf.getName() + ":" + stateLine);

                if (kind == NodeKind.FEATURE) {
                    return new ResolvedTarget(
                            PickleFlowRunTargetKind.FEATURE_FILE, path, 0, "", stateLine, displayName);
                }
                if (kind == NodeKind.RULE) {
                    String query = uniqueRuleQuery(file, offset, nodeName);
                    if (query != null) {
                        return new ResolvedTarget(
                                PickleFlowRunTargetKind.FEATURE_FILE, path, 0, query, stateLine, displayName);
                    }
                }
                if (kind == NodeKind.SCENARIO) {
                    String query = uniqueScenarioQuery(file, current, offset, nodeName);
                    if (query != null) {
                        return new ResolvedTarget(
                                PickleFlowRunTargetKind.FEATURE_FILE, path, 0, query, stateLine, displayName);
                    }
                }
                return new ResolvedTarget(
                        PickleFlowRunTargetKind.LINE, path, stateLine, "", stateLine, displayName);
            }
        }
        return new ResolvedTarget(
                PickleFlowRunTargetKind.FEATURE_FILE, path, 0, "", 0, vf.getNameWithoutExtension());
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

    private static String nodeName(PsiElement container) {
        ASTNode name = container.getNode().findChildByType(ExtendedGherkinTokenTypes.tokenType(TokenKind.NAME));
        return name != null ? name.getText().strip() : "";
    }

    private static boolean isSafeQueryName(String name) {
        // NamePattern treats '*' and '?' as globs with no escape syntax.
        return !name.isEmpty() && name.indexOf('*') < 0 && name.indexOf('?') < 0;
    }

    /**
     * The query naming the rule whose keyword is at {@code keywordOffset}, when it selects that rule's scenarios and
     * no other scenario of the file, as a run evaluates it.
     */
    private static @Nullable String uniqueRuleQuery(PsiFile file, int keywordOffset, String ruleName) {
        if (!isSafeQueryName(ruleName)) {
            return null;
        }
        String query = "rule:" + QueryText.literal(ruleName);
        return selectsOnly(runScenarios(file), query, run -> run.ruleOffset() == keywordOffset) ? query : null;
    }

    /**
     * The query naming the scenario whose keyword is at {@code keywordOffset}, qualified by its rule when its name alone
     * is not enough, when it selects that scenario (each row, for an outline) and no other scenario of the file, as a
     * run evaluates it; {@code null} when no such query exists, such as for an outline whose name its rows fill in.
     */
    private static @Nullable String uniqueScenarioQuery(PsiFile file,
                                                        PsiElement scenarioElement,
                                                        int keywordOffset,
                                                        String scenarioName) {
        if (!isSafeQueryName(scenarioName)) {
            return null;
        }
        List<RunScenario> runs = runScenarios(file);
        Predicate<RunScenario> own = run -> run.scenarioOffset() == keywordOffset;
        String scenarioExpr = "scenario:" + QueryText.literal(scenarioName);
        if (selectsOnly(runs, scenarioExpr, own)) {
            return scenarioExpr;
        }
        PsiElement enclosingRule = findEnclosingNode(scenarioElement, NodeKind.RULE);
        if (enclosingRule == null) {
            return null;
        }
        String ruleName = nodeName(enclosingRule);
        if (!isSafeQueryName(ruleName)) {
            return null;
        }
        String qualified = "rule:" + QueryText.literal(ruleName) + " and " + scenarioExpr;
        return selectsOnly(runs, qualified, own) ? qualified : null;
    }

    /**
     * A scenario of a file as a run sees it: an outline is one per data row, its name filled in from the row, and the
     * query matches each by name and by slug id.
     *
     * @param scenarioOffset offset of the keyword of the scenario or outline it comes from
     * @param ruleOffset     offset of the keyword of its rule, or {@code -1} outside rules
     */
    private record RunScenario(int scenarioOffset, int ruleOffset, Feature feature, @Nullable Rule rule,
                               Scenario scenario) {}

    /** Whether {@code query} selects at least one of {@code runs} and only ones that are {@code own}. */
    private static boolean selectsOnly(List<RunScenario> runs, String query, Predicate<RunScenario> own) {
        QueryExpression expression;
        try {
            expression = Queries.parse(query);
        } catch (QuerySyntaxException e) {
            return false;
        }
        boolean selected = false;
        for (RunScenario run : runs) {
            if (expression.matches(ModelQueryTarget.of(run.feature(), run.rule(), run.scenario()))) {
                if (!own.test(run)) {
                    return false;
                }
                selected = true;
            }
        }
        return selected;
    }

    private static List<RunScenario> runScenarios(PsiFile file) {
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);
        List<RunScenario> runs = new ArrayList<>();
        collectRunScenarios(tree, tree.root(), null, null, -1, runs);
        return runs;
    }

    private static void collectRunScenarios(SyntaxTree tree, SyntaxNode node, @Nullable Feature feature,
                                            @Nullable Rule rule, int ruleOffset, List<RunScenario> out) {
        for (SyntaxNode child : node.nodes()) {
            switch (child.kind()) {
                case FILE -> collectRunScenarios(tree, child, feature, rule, ruleOffset, out);
                case FEATURE -> collectRunScenarios(tree, child, new Feature(
                        "en", syntaxName(child), "", List.of(), null, List.of(), List.of(), List.of(), null),
                        null, -1, out);
                case RULE -> collectRunScenarios(tree, child, feature,
                        new Rule(syntaxName(child), "", List.of(), null, List.of()), keywordOffset(child), out);
                case SCENARIO -> {
                    if (feature != null) {
                        for (String name : runNames(tree, child)) {
                            out.add(new RunScenario(keywordOffset(child), ruleOffset, feature, rule,
                                    new Scenario(name, "", List.of(), List.of(), List.of())));
                        }
                    }
                }
                default -> { }
            }
        }
    }

    /** The names a run gives the scenario: its own, or for an outline one per data row, filled in from the row. */
    private static List<String> runNames(SyntaxTree tree, SyntaxNode scenario) {
        String name = syntaxName(scenario);
        List<SyntaxNode> examples = scenario.nodes(NodeKind.EXAMPLES);
        if (examples.isEmpty()) {
            return List.of(name);
        }
        List<String> names = new ArrayList<>();
        for (SyntaxNode table : examples) {
            SyntaxNode data = table.node(NodeKind.DATA_TABLE);
            List<SyntaxNode> rows = data != null ? data.nodes(NodeKind.ROW) : List.of();
            if (rows.isEmpty()) {
                continue;
            }
            List<String> header = TableCells.of(tree, rows.getFirst());
            for (SyntaxNode row : rows.subList(1, rows.size())) {
                List<String> cells = TableCells.of(tree, row);
                Map<String, String> values = new HashMap<>();
                for (int i = 0; i < header.size() && i < cells.size(); i++) {
                    values.putIfAbsent(header.get(i), cells.get(i));
                }
                names.add(fillIn(name, values));
            }
        }
        return names;
    }

    /** {@code text} with each {@code <column>} replaced by its value in {@code values}, as an outline's rows do. */
    private static String fillIn(String text, Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (OutlineParameter parameter : OutlineParameter.find(text)) {
            String value = values.get(parameter.name());
            out.append(text, at, parameter.offset())
                    .append(value != null ? value : text.substring(parameter.offset(), parameter.end()));
            at = parameter.end();
        }
        return out.append(text, at, text.length()).toString();
    }

    private static String syntaxName(SyntaxNode node) {
        SyntaxToken name = node.token(TokenKind.NAME);
        return name != null ? name.text().strip() : "";
    }

    /** The offset of the node's keyword, or of the node when it has none, as {@link #resolveTarget} reads it. */
    private static int keywordOffset(SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        return keyword != null ? keyword.offset() : node.offset();
    }

    private static @Nullable PsiElement findEnclosingNode(PsiElement element, NodeKind targetKind) {
        for (PsiElement current = element.getParent(); current != null && !(current instanceof PsiFile);
             current = current.getParent()) {
            if (ExtendedGherkinPsi.kind(current) == targetKind) {
                return current;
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
