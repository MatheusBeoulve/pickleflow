package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiTreeChangeAdapter;
import com.intellij.psi.PsiTreeChangeEvent;
import com.intellij.psi.impl.PsiTreeChangeEventImpl;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Changes when Java code changes in a way that can change glue: anywhere but inside a method's or initializer's body.
 * Glue is read from declarations alone (annotations, their constant values, signatures, records, enums, packages), so
 * typing inside a body, which is most typing, leaves the glue and every feature's analysis cached.
 *
 * <p>A change of another language's file counts not at all, nor adding or removing one; moving or renaming a Java file
 * or a directory, or changing the roots, counts. So does a change of a file whose tree is not loaded, as a checkout or
 * a generator makes, which tells neither the file nor what changed, and a Java file changed with no precise events,
 * as one is reloaded from disk.</p>
 */
@Service(Service.Level.PROJECT)
public final class JavaGlueModificationTracker implements ModificationTracker, Disposable {

    /** What can move a class to another package or source root: a file's or directory's name, the roots, types. */
    private static final Set<String> NAMING_PROPERTIES = Set.of(PsiTreeChangeEvent.PROP_FILE_NAME,
            PsiTreeChangeEvent.PROP_DIRECTORY_NAME, PsiTreeChangeEvent.PROP_ROOTS, PsiTreeChangeEvent.PROP_FILE_TYPES);

    private final SimpleModificationTracker changes = new SimpleModificationTracker();

    /**
     * The Java files whose precise changes were judged since their last summary, in the write action under way: a
     * summary of one of them adds nothing, while one of a file with no precise changes is all there is to judge. A
     * file's precise changes and their summary come in one write action, so the marks go when it ends: one left by
     * precise changes with no summary can hide no later summary, which then counts.
     */
    private final Set<PsiFile> judged = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public JavaGlueModificationTracker(@NotNull Project project) {
        ApplicationManager.getApplication().addApplicationListener(new ApplicationListener() {
            @Override
            public void afterWriteActionFinished(@NotNull Object action) {
                judged.clear();
            }
        }, this);
        PsiManager.getInstance(project).addPsiTreeChangeListener(new PsiTreeChangeAdapter() {
            @Override
            public void childAdded(@NotNull PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childRemoved(@NotNull PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childReplaced(@NotNull PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childrenChanged(@NotNull PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childMoved(@NotNull PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void propertyChanged(@NotNull PsiTreeChangeEvent event) {
                if (NAMING_PROPERTIES.contains(event.getPropertyName())
                        || PsiTreeChangeEvent.PROP_UNLOADED_PSI.equals(event.getPropertyName())) {
                    changes.incModificationCount();
                }
            }
        }, this);
    }

    public static @NotNull JavaGlueModificationTracker getInstance(@NotNull Project project) {
        return project.getService(JavaGlueModificationTracker.class);
    }

    @Override
    public long getModificationCount() {
        return changes.getModificationCount();
    }

    private void changed(PsiTreeChangeEvent event) {
        PsiFile file = event.getFile();
        if (event instanceof PsiTreeChangeEventImpl impl && impl.isGenericChange()) {
            // the summary sent after a file's precise changes, which were judged already; alone, the only news
            if (file instanceof PsiJavaFile && !judged.remove(file)) {
                changes.incModificationCount();
            }
            return;
        }
        if (file instanceof PsiJavaFile) {
            judged.add(file);
        }
        if (file == null ? touchesJava(event) : file instanceof PsiJavaFile && !withinBody(event)) {
            changes.incModificationCount();
        }
    }

    /**
     * @return whether a change no file holds, such as a file added to or removed from a directory, may change Java
     *         code: it is not only of files of other languages
     */
    private static boolean touchesJava(PsiTreeChangeEvent event) {
        PsiElement[] changed = changedElements(event);
        return changed.length == 0
                || Arrays.stream(changed).anyMatch(element -> !(element instanceof PsiFile) || element instanceof PsiJavaFile);
    }

    private static PsiElement[] changedElements(PsiTreeChangeEvent event) {
        return Arrays.stream(new PsiElement[] {event.getChild(), event.getOldChild(), event.getNewChild()})
                .filter(Objects::nonNull)
                .toArray(PsiElement[]::new);
    }

    /**
     * @return whether the change is inside a body: its parent is in one, or what changed is a whole body, as when a
     *         body is parsed again
     */
    private static boolean withinBody(PsiTreeChangeEvent event) {
        if (inBody(event.getParent())) {
            return true;
        }
        PsiElement[] changed = changedElements(event);
        return changed.length > 0 && Arrays.stream(changed).allMatch(element -> element instanceof PsiCodeBlock);
    }

    private static boolean inBody(@Nullable PsiElement element) {
        return element != null && PsiTreeUtil.getParentOfType(element, PsiCodeBlock.class, false) != null;
    }

    @Override
    public void dispose() {
    }
}
