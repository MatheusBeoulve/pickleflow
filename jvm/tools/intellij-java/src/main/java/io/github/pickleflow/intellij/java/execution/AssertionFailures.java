package io.github.pickleflow.intellij.java.execution;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.InheritanceUtil;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Tells a failed assertion from an error by the stack trace a failure carries, as a JVM writes it: a failure is an
 * assertion's when what was thrown is a {@link AssertionError}, as the assertion libraries' are (JUnit's, AssertJ's,
 * Hamcrest's, opentest4j's), and an error otherwise, such as an exception the code under test threw.
 *
 * <p>What was thrown is looked up in the project; while indexing, or when the project does not hold it, its name
 * decides.</p>
 */
final class AssertionFailures {

    private static final String ASSERTION_ERROR = "java.lang.AssertionError";
    /** A thrown class's name, as the first line of a stack trace starts with it. */
    private static final Pattern CLASS_NAME = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*(\\.[\\p{L}_$][\\p{L}\\p{N}_$]*)*");

    private final Project project;
    private final Map<String, Boolean> assertions = new ConcurrentHashMap<>();

    AssertionFailures(Project project) {
        this.project = project;
    }

    /** Whether the failure with stack trace {@code trace} is a failed assertion: {@code false} without a trace. */
    boolean isAssertion(@Nullable String trace) {
        String thrown = thrownClass(trace);
        if (thrown == null) {
            return false;
        }
        Boolean known = assertions.get(thrown);
        if (known != null) {
            return known;
        }
        Boolean resolved = resolve(thrown);
        if (resolved == null) {
            return byName(thrown); // not remembered: once indexed, the project may tell
        }
        assertions.put(thrown, resolved);
        return resolved;
    }

    /** The class named on the first line of {@code trace}, {@code a.b.Thrown: message}, or {@code null}. */
    static @Nullable String thrownClass(@Nullable String trace) {
        if (trace == null) {
            return null;
        }
        String first = trace.strip().lines().findFirst().orElse("");
        int colon = first.indexOf(':');
        String name = (colon < 0 ? first : first.substring(0, colon)).strip();
        return CLASS_NAME.matcher(name).matches() ? name : null;
    }

    /** Whether the project's {@code thrown} is an assertion error, or {@code null} when the project cannot tell. */
    private @Nullable Boolean resolve(String thrown) {
        if (project.isDisposed() || DumbService.isDumb(project)) {
            return null;
        }
        return ReadAction.compute(() -> {
            if (project.isDisposed() || DumbService.isDumb(project)) {
                return null;
            }
            PsiClass type = JavaPsiFacade.getInstance(project)
                    .findClass(thrown.replace('$', '.'), GlobalSearchScope.allScope(project));
            return type == null ? null : InheritanceUtil.isInheritor(type, ASSERTION_ERROR);
        });
    }

    /** Whether {@code thrown} is named as the assertion libraries name their failures. */
    static boolean byName(String thrown) {
        String simple = thrown.substring(thrown.lastIndexOf('.') + 1);
        simple = simple.substring(simple.lastIndexOf('$') + 1);
        return simple.endsWith("AssertionError") || simple.endsWith("AssertionFailedError")
                || simple.equals("ComparisonFailure") || simple.endsWith("MultipleFailuresError");
    }
}
