package io.github.pickleflow.intellij.java.execution;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.pom.Navigatable;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.GlobalSearchScope;
import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where in the project's code a failure happened: the first frame of its stack trace in the project's own sources, as a
 * JVM writes it, such as the step definition's line that asserted; frames of libraries, the JDK and PickleFlow are
 * passed over.
 */
final class FailureSource {

    /** A frame, {@code at module/a.b.Class$Inner.method(File.java:12)}: its class, file and line. */
    private static final Pattern FRAME = Pattern.compile(
            "^\\s*at\\s+(?:\\S*/)?([\\p{L}\\p{N}_$.]+)\\.[^.(\\s]+\\(([^:()]+):(\\d+)\\)");

    private FailureSource() {
    }

    /** Where the failure with stack trace {@code trace} happened in {@code project}'s code, or {@code null}. */
    static @Nullable Navigatable of(Project project, @Nullable String trace) {
        if (trace == null || trace.isBlank() || DumbService.isDumb(project)) {
            return null;
        }
        return ReadAction.compute(() -> {
            if (project.isDisposed() || DumbService.isDumb(project)) {
                return null;
            }
            GlobalSearchScope sources = GlobalSearchScope.projectScope(project);
            for (String line : trace.lines().toList()) {
                Matcher frame = FRAME.matcher(line);
                if (!frame.find()) {
                    continue;
                }
                VirtualFile file = sourceOf(project, frame.group(1), frame.group(2), sources);
                if (file != null) {
                    return new OpenFileDescriptor(project, file, Integer.parseInt(frame.group(3)) - 1, 0);
                }
            }
            return null;
        });
    }

    /** The project source file declaring {@code className}, named {@code fileName}, or {@code null}. */
    private static @Nullable VirtualFile sourceOf(Project project, String className, String fileName,
                                                 GlobalSearchScope sources) {
        int nested = className.indexOf('$');
        String outer = nested < 0 ? className : className.substring(0, nested);
        PsiClass type = JavaPsiFacade.getInstance(project).findClass(outer, sources);
        PsiFile file = type == null ? null : type.getContainingFile();
        VirtualFile virtualFile = file == null ? null : file.getVirtualFile();
        return virtualFile != null && virtualFile.getName().equals(fileName) ? virtualFile : null;
    }
}
