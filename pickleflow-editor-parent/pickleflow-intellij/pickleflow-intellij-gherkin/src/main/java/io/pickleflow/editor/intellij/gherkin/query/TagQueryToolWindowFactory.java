package io.pickleflow.editor.intellij.gherkin.query;

import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

/**
 * The Tag Query tool window, to try a tag query, such as {@code @smoke and not @wip}, on the project's scenarios and
 * open those it selects. While the IDE indexes, the query waits for it to finish.
 */
public final class TagQueryToolWindowFactory implements ToolWindowFactory, DumbAware {

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        TagQueryPanel panel = new TagQueryPanel(project);
        Content content = ContentFactory.getInstance().createContent(panel, "", false);
        content.setDisposer(panel);
        content.setPreferredFocusableComponent(panel.queryField());
        toolWindow.getContentManager().addContent(content);
    }
}
