package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
import com.intellij.openapi.util.SimpleModificationTracker;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiTreeChangeAdapter;
import com.intellij.psi.PsiTreeChangeEvent;
import com.intellij.psi.impl.PsiTreeChangeEventImpl;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Changes when code that declares classes (Java, Kotlin, Groovy: any {@link PsiClassOwner} file) changes in a way that
 * can change glue: anywhere but inside a method's or initializer's body, as far as the language's tree tells a body
 * ({@link PsiCodeBlock}, Java's). Glue is read from declarations alone (annotations, their constant values,
 * signatures, records, enums, packages), so typing inside a body, which is most typing, leaves the glue and every
 * feature's analysis cached.
 *
 * <p>A change of a file declaring no classes counts not at all, nor adding or removing one; moving or renaming a
 * source file or a directory, or changing the roots, counts. So does a change of a file whose tree is not loaded, as
 * a checkout or a generator makes, which tells neither the file nor what changed, and a source file changed with no
 * precise events, as one is reloaded from disk.</p>
 */
@Service(Service.Level.PROJECT)
public final class JavaGlueModificationTracker implements ModificationTracker, Disposable {

    /** What can move a class to another package or source root: a file's or directory's name, the roots, types. */
    private static final Set<String> NAMING_PROPERTIES = Set.of(PsiTreeChangeEvent.PROP_FILE_NAME,
            PsiTreeChangeEvent.PROP_DIRECTORY_NAME, PsiTreeChangeEvent.PROP_ROOTS, PsiTreeChangeEvent.PROP_FILE_TYPES);

    private final SimpleModificationTracker changes = new SimpleModificationTracker();

    /**
     * The source files whose precise changes were judged since their last summary, in the write action under way: a
     * summary of one of them adds nothing, while one of a file with no precise changes is all there is to judge. A
     * file's precise changes and their summary come in one write action, so the marks go when it ends: one left by
     * precise changes with no summary can hide no later summary, which then counts.
     */
    private final Set<PsiFile> judged = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public JavaGlueModificationTracker(Project project) {
        ApplicationManager.getApplication().addApplicationListener(new ApplicationListener() {
            @Override
            public void afterWriteActionFinished(Object action) {
                judged.clear();
            }
        }, this);
        PsiManager.getInstance(project).addPsiTreeChangeListener(new PsiTreeChangeAdapter() {
            @Override
            public void childAdded(PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childRemoved(PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childReplaced(PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childrenChanged(PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void childMoved(PsiTreeChangeEvent event) {
                changed(event);
            }

            @Override
            public void propertyChanged(PsiTreeChangeEvent event) {
                if (NAMING_PROPERTIES.contains(event.getPropertyName())
                        || PsiTreeChangeEvent.PROP_UNLOADED_PSI.equals(event.getPropertyName())) {
                    changes.incModificationCount();
                }
            }
        }, this);
    }

    public static JavaGlueModificationTracker getInstance(Project project) {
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
            if (declaresClasses(file) && !judged.remove(file)) {
                changes.incModificationCount();
            }
            return;
        }
        if (declaresClasses(file)) {
            judged.add(file);
        }
        if (file == null ? touchesCode(event) : declaresClasses(file) && !withinBody(event)) {
            changes.incModificationCount();
        }
    }

    /** @return whether {@code file} is source code declaring classes, glue among them perhaps */
    private static boolean declaresClasses(@Nullable PsiFile file) {
        return file instanceof PsiClassOwner;
    }

    /**
     * @return whether a change no file holds, such as a file added to or removed from a directory, may change code
     *         declaring classes: it is not only of files declaring none
     */
    private static boolean touchesCode(PsiTreeChangeEvent event) {
        PsiElement[] changed = changedElements(event);
        return changed.length == 0
                || Arrays.stream(changed).anyMatch(element -> !(element instanceof PsiFile file) || declaresClasses(file));
    }

    private static PsiElement[] changedElements(PsiTreeChangeEvent event) {
        return Arrays.stream(new @Nullable PsiElement[] {event.getChild(), event.getOldChild(), event.getNewChild()})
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
