package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.gherkin.jvm.ClasspathDialects;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Gherkin dialects of a project: English, built in, and those the dialect files of its libraries and sources hold
 * ({@code pickleflow/dialects/<code>/dialect.json}, such as {@code pickleflow-gherkin-dialect-pt}'s), as the
 * processor and the runtime find them on the class path. While indexing, English only.
 */
@Service(Service.Level.PROJECT)
public final class ExtendedGherkinDialects {

    private static final Logger LOG = Logger.getInstance(ExtendedGherkinDialects.class);

    private final Project project;
    private final SimpleModificationTracker changes = new SimpleModificationTracker();

    public ExtendedGherkinDialects(@NotNull Project project) {
        this.project = project;
        project.getMessageBus().connect(project).subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull List<? extends VFileEvent> events) {
                for (VFileEvent event : events) {
                    VirtualFile file = event.getFile();
                    if (file != null ? path(file) != null : isDialectPath(event.getPath())) {
                        changes.incModificationCount();
                        return;
                    }
                }
            }
        });
    }

    /**
     * @return a tracker that changes when a dialect file's content or existence changes in the project's VFS
     */
    public @NotNull ModificationTracker dialectChanges() {
        return changes;
    }

    private static boolean isDialectPath(@Nullable String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.replace('\\', '/');
        return normalized.contains("/" + ClasspathDialects.DIRECTORY + "/")
                && normalized.endsWith("/" + ClasspathDialects.FILE);
    }

    /**
     * @param project a project, or {@code null} outside one
     * @return its dialects; English only outside a project
     */
    public static @NotNull GherkinDialects of(@Nullable Project project) {
        if (project == null || project.isDisposed() || project.isDefault()) {
            return GherkinDialects.standard();
        }
        return project.getService(ExtendedGherkinDialects.class).dialects();
    }

    /**
     * @return English and the dialects of the project's dialect files
     */
    public @NotNull GherkinDialects dialects() {
        return CachedValuesManager.getManager(project).getCachedValue(project, () -> CachedValueProvider.Result.create(
                read(), ProjectRootModificationTracker.getInstance(project),
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS, DumbService.getInstance(project).getModificationTracker(),
                changes));
    }

    private GherkinDialects read() {
        if (DumbService.isDumb(project)) {
            return GherkinDialects.standard();
        }
        Map<String, VirtualFile> files = new HashMap<>();
        try {
            for (VirtualFile file : FilenameIndex.getVirtualFilesByName(ClasspathDialects.FILE,
                    GlobalSearchScope.allScope(project))) {
                String path = path(file);
                if (path != null) {
                    files.putIfAbsent(path, file);
                }
            }
        } catch (IndexNotReadyException e) {
            return GherkinDialects.standard();
        }
        ClasspathDialects.Found found = ClasspathDialects.find(
                files.keySet().stream().map(ExtendedGherkinDialects::code).toList(),
                path -> files.containsKey(path) ? files.get(path).getInputStream() : null);
        for (String problem : found.problems()) {
            LOG.warn("A dialect file cannot be read: " + problem);
        }
        return found.dialects();
    }

    /** The class path of a dialect file, {@code pickleflow/dialects/<code>/dialect.json}, or {@code null}. */
    private static @Nullable String path(VirtualFile file) {
        VirtualFile code = file.getParent();
        VirtualFile dialects = code == null ? null : code.getParent();
        VirtualFile pickleflow = dialects == null ? null : dialects.getParent();
        if (pickleflow == null || !dialects.getName().equals("dialects") || !pickleflow.getName().equals("pickleflow")) {
            return null;
        }
        return ClasspathDialects.DIRECTORY + code.getName() + "/" + ClasspathDialects.FILE;
    }

    /** The language code a dialect file's path names. */
    private static String code(String path) {
        String directory = path.substring(ClasspathDialects.DIRECTORY.length(),
                path.length() - ClasspathDialects.FILE.length() - 1);
        return directory.replace('_', '-');
    }
}
