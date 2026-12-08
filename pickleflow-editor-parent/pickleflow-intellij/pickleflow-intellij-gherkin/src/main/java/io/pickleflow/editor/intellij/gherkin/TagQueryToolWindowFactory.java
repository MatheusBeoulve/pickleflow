package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.search.FileTypeIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.jetbrains.annotations.NotNull;

import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Tool window for testing PickleFlow tag queries live across all {@code .feature} files in the project and jumping
 * directly to matching scenarios.
 */
public final class TagQueryToolWindowFactory implements ToolWindowFactory, DumbAware {

    /** One matched scenario in a project feature file. */
    public record MatchHit(@NotNull VirtualFile file, @NotNull DocumentOutline.RunTarget target) {
        @Override
        public String toString() {
            return file.getName() + ":" + target.line() + " — " + target.name();
        }
    }

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        JBTextField queryField = new JBTextField();
        queryField.getEmptyText().setText("Enter query, e.g. @smoke and not @wip");
        JButton runButton = new JButton("Match");
        JBLabel statusLabel = new JBLabel("Ready");
        DefaultListModel<MatchHit> model = new DefaultListModel<>();
        JBList<MatchHit> resultList = new JBList<>(model);

        Runnable execute = () -> {
            String query = queryField.getText();
            model.clear();
            List<TagType> tagTypes = collectProjectTagTypes(project);
            List<QueryAnalysis.Issue> issues = QueryAnalysis.validate(query, tagTypes);
            if (!issues.isEmpty()) {
                statusLabel.setText(issues.get(0).message());
            } else {
                statusLabel.setText("Valid query");
            }
            try {
                List<MatchHit> hits = findMatches(project, query);
                for (MatchHit hit : hits) {
                    model.addElement(hit);
                }
                if (issues.isEmpty()) {
                    statusLabel.setText(hits.size() + (hits.size() == 1 ? " scenario matched" : " scenarios matched"));
                }
            } catch (QuerySyntaxException e) {
                statusLabel.setText("Syntax error: " + e.getMessage());
            }
        };

        queryField.getDocument().addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                execute.run();
            }
        });
        queryField.addActionListener(e -> execute.run());
        runButton.addActionListener(e -> execute.run());

        resultList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() >= 2) {
                    MatchHit selected = resultList.getSelectedValue();
                    if (selected != null) {
                        new OpenFileDescriptor(project, selected.file(), selected.target().offset()).navigate(true);
                    }
                }
            }
        });

        JPanel top = new JPanel(new BorderLayout(8, 4));
        top.add(queryField, BorderLayout.CENTER);
        top.add(runButton, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(4, 4));
        root.add(top, BorderLayout.NORTH);
        root.add(new JBScrollPane(resultList), BorderLayout.CENTER);
        root.add(statusLabel, BorderLayout.SOUTH);

        Content content = ContentFactory.getInstance().createContent(root, "", false);
        toolWindow.getContentManager().addContent(content);
    }

    /**
     * Evaluates {@code query} against every {@code .feature} file in {@code project}.
     */
    public static @NotNull List<MatchHit> findMatches(@NotNull Project project, @NotNull String query) {
        return ReadAction.compute(() -> {
            List<MatchHit> hits = new ArrayList<>();
            Collection<VirtualFile> files = FileTypeIndex.getFiles(
                    ExtendedGherkinFileType.INSTANCE, GlobalSearchScope.projectScope(project));
            PsiManager psiManager = PsiManager.getInstance(project);
            for (VirtualFile vf : files) {
                PsiFile psiFile = psiManager.findFile(vf);
                if (psiFile == null) {
                    continue;
                }
                SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(psiFile);
                for (DocumentOutline.RunTarget target : QueryAnalysis.matchingScenarios(tree, query)) {
                    hits.add(new MatchHit(vf, target));
                }
            }
            return List.copyOf(hits);
        });
    }

    private static List<TagType> collectProjectTagTypes(Project project) {
        return ReadAction.compute(() -> {
            Collection<VirtualFile> files = FileTypeIndex.getFiles(
                    ExtendedGherkinFileType.INSTANCE, GlobalSearchScope.projectScope(project));
            PsiManager psiManager = PsiManager.getInstance(project);
            for (VirtualFile vf : files) {
                PsiFile psiFile = psiManager.findFile(vf);
                if (psiFile != null) {
                    return ExtendedGherkinLanguageService.getInstance(project).analyze(psiFile)
                            .language().tagTypes();
                }
            }
            return List.of();
        });
    }
}
