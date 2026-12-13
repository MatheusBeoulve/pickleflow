package io.pickleflow.editor.intellij.gherkin.query;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.ListSpeedSearch;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.EditSourceOnDoubleClickHandler;
import com.intellij.util.EditSourceOnEnterKeyHandler;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.ui.JBUI;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinBundle;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import org.jetbrains.concurrency.CancellablePromise;
import org.jetbrains.concurrency.Promises;

import javax.swing.DefaultListModel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.event.DocumentEvent;
import java.awt.BorderLayout;

/**
 * The Tag Query tool window's content: a query field, the scenarios it selects, and what is wrong with it.
 *
 * <p>The query runs as it is typed, in the background, one run at a time (a newer query cancels an older one); it
 * runs again when a feature file changes. Enter or a double click on a scenario opens it.</p>
 */
@SuppressWarnings("serial") // a Swing panel, never serialized
final class TagQueryPanel extends JPanel implements Disposable {

    private final Project project;
    private final JBTextField query = new JBTextField();
    private final DefaultListModel<TagQuery.Hit> hits = new DefaultListModel<>();
    private final JBList<TagQuery.Hit> list = new JBList<>(hits);
    private final JBLabel status = new JBLabel();
    private final PsiModificationTracker features;
    /** The feature files' modification count the shown result is of. */
    private long shownFeaturesCount = -1;
    /** The latest run, which replaced any older one. */
    private CancellablePromise<Searched> searching = Promises.resolvedCancellablePromise(null);

    TagQueryPanel(@NotNull Project project) {
        super(new BorderLayout());
        this.project = project;
        this.features = PsiModificationTracker.getInstance(project);

        query.getEmptyText().setText(ExtendedGherkinBundle.message("query.placeholder"));
        query.getDocument().addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                search();
            }
        });
        list.setCellRenderer(new HitRenderer());
        list.getEmptyText().setText(ExtendedGherkinBundle.message("query.no.scenarios"));
        ListSpeedSearch.installOn(list, hit -> hit.target().name());
        EditSourceOnDoubleClickHandler.install(list, this::openSelected);
        EditSourceOnEnterKeyHandler.install(list, this::openSelected);
        status.setBorder(JBUI.Borders.empty(2, 4));

        add(query, BorderLayout.NORTH);
        add(new JBScrollPane(list), BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);

        project.getMessageBus().connect(this).subscribe(PsiModificationTracker.TOPIC, () -> {
            if (shownFeaturesCount != featuresCount()) {
                search();
            }
        });
        search();
    }

    /** Runs the query in the field, replacing a run of an older one. */
    private void search() {
        String text = query.getText();
        searching = ReadAction.nonBlocking(() -> new Searched(TagQuery.run(project, text), featuresCount()))
                .inSmartMode(project)
                .expireWith(this)
                .coalesceBy(this)
                .finishOnUiThread(ModalityState.any(), this::show)
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    /** A result, and the feature files' modification count it was found at. */
    private record Searched(TagQuery.Result result, long featuresCount) {}

    private long featuresCount() {
        return features.forLanguage(ExtendedGherkinLanguage.INSTANCE).getModificationCount();
    }

    private void show(Searched searched) {
        shownFeaturesCount = searched.featuresCount();
        TagQuery.Result result = searched.result();
        hits.clear();
        hits.addAll(result.hits());
        QueryAnalysis.Issue issue = result.issues().isEmpty() ? null : result.issues().get(0);
        if (issue != null && issue.severity() == Diagnostic.Severity.ERROR) {
            status.setText(ExtendedGherkinBundle.message("query.status.invalid", issue.message()));
        } else {
            String count = ExtendedGherkinBundle.message("query.status.matched", result.hits().size());
            status.setText(issue == null ? count : count + " · " + issue.message());
        }
    }

    private void openSelected() {
        TagQuery.Hit hit = list.getSelectedValue();
        if (hit != null && hit.file().isValid()) {
            new OpenFileDescriptor(project, hit.file(), hit.target().offset()).navigate(true);
        }
    }

    /** The field, to type a query into. */
    @NotNull JBTextField queryField() {
        return query;
    }

    @TestOnly
    @NotNull CancellablePromise<?> searching() {
        return searching;
    }

    @TestOnly
    @NotNull String statusText() {
        return status.getText();
    }

    @TestOnly
    @Nullable TagQuery.Hit hitAt(int index) {
        return index < hits.size() ? hits.get(index) : null;
    }

    @Override
    public void dispose() {
    }

    /** A scenario as {@code Pay with card  cart.feature:12}. */
    @SuppressWarnings("serial") // a Swing renderer, never serialized
    private static final class HitRenderer extends ColoredListCellRenderer<TagQuery.Hit> {

        @Override
        protected void customizeCellRenderer(@NotNull JList<? extends TagQuery.Hit> list, TagQuery.Hit hit, int index,
                                             boolean selected, boolean hasFocus) {
            setIcon(ExtendedGherkinFileType.INSTANCE.getIcon());
            append(hit.target().name().isEmpty()
                    ? ExtendedGherkinBundle.message("query.unnamed.scenario")
                    : hit.target().name());
            append("  " + hit.file().getName() + ":" + hit.target().line(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
    }
}
