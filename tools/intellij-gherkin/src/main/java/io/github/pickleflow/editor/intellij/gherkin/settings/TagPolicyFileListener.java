package io.github.pickleflow.editor.intellij.gherkin.settings;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguageService;

import java.util.List;

/**
 * Rereads the {@link TagPolicy} when the properties file it comes from is saved, created, deleted, moved or renamed.
 */
public final class TagPolicyFileListener implements BulkFileListener {

    private final Project project;

    public TagPolicyFileListener(Project project) {
        this.project = project;
    }

    @Override
    public void after(List<? extends VFileEvent> events) {
        ExtendedGherkinLanguageService service = project.getServiceIfCreated(ExtendedGherkinLanguageService.class);
        if (service == null) {
            return; // nothing analyzed yet, so nothing to reread
        }
        for (VFileEvent event : events) {
            if (service.mayBeTagPolicyFile(event.getPath())
                    || (event instanceof VFileMoveEvent move && service.mayBeTagPolicyFile(move.getOldPath()))
                    || (event instanceof VFilePropertyChangeEvent change
                    && service.mayBeTagPolicyFile(change.getOldPath()))) {
                service.tagPolicyChanged();
                return;
            }
        }
    }
}
