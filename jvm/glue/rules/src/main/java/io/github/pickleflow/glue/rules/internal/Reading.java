package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.DialectContext;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.GlueProblem;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.glue.rules.JvmProblems;
import io.github.pickleflow.glue.rules.Reaches;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * One read of glue, as the readers of its parts share it: the backend and the dialects in use, the problems found so
 * far, the methods already claimed as glue, and what is read once of a class or a method.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class Reading<C, M, A> {

    private final GlueBackend<C, M, A> backend;
    private final List<GlueDialect> dialects;
    private final IdentityHashMap<GlueDialect, DialectContext<C, M, A>> dialectContexts = new IdentityHashMap<>();
    private final List<GlueProblem<C, M>> problems = new ArrayList<>();
    private final Map<String, @Nullable TagType> tagTypesByName = new HashMap<>();
    private final Map<String, Reach> reachCache = new HashMap<>();
    private final Set<M> claimed = new HashSet<>();
    /** What the dialects declare of each method, read once: a dialect reports a problem as it reads. */
    private final Map<M, Contribution> contributions = new HashMap<>();
    /** While above zero, problems are not reported: a step is being tried. */
    private int quiet;

    /**
     * @param backend  what reads the host's code
     * @param dialects the dialects that may be in use; those whose marker does not resolve are not
     */
    public Reading(GlueBackend<C, M, A> backend, List<GlueDialect> dialects) {
        // annotations in one order whatever the host, so what is read of them is the same everywhere
        this.backend = new OrderedBackend<>(Objects.requireNonNull(backend, "backend"));
        List<GlueDialect> inUse = new ArrayList<>();
        for (GlueDialect dialect : dialects) {
            if (backend.resolve(dialect.marker()) != null) {
                inUse.add(dialect);
                dialectContexts.put(dialect, context(dialect.problemCodes()));
            }
        }
        this.dialects = List.copyOf(inUse);
    }

    public GlueBackend<C, M, A> backend() {
        return backend;
    }

    public List<GlueDialect> dialects() {
        return dialects;
    }

    /** The problems reported so far. */
    public List<GlueProblem<C, M>> problems() {
        return problems;
    }

    void report(JvmProblem problem, @Nullable C owner, @Nullable M method, String message) {
        report(problem, owner, method, message, Map.of());
    }

    /** Reports a problem with the arguments {@link JvmProblems#catalog()} declares for its code. */
    void report(JvmProblem problem, @Nullable C owner, @Nullable M method, String message,
                Map<String, String> arguments) {
        if (quiet > 0) {
            return;
        }
        problems.add(new GlueProblem<>(problem, problem.code(), owner, method, message, arguments, Map.of()));
    }

    /** Runs {@code read} with no problem reported. */
    <T> @Nullable T quietly(Supplier<@Nullable T> read) {
        quiet++;
        try {
            return read.get();
        } finally {
            quiet--;
        }
    }

    /** Claims {@code method} as glue of one kind. */
    void claim(M method) {
        claimed.add(method);
    }

    /** Whether {@code method} is glue of no kind yet, reporting it when it is. */
    boolean onlyOneKind(C owner, M method) {
        if (claimed.contains(method)) {
            report(JvmProblem.GLUE_METHOD_ROLES, owner, method,
                    "a glue method is a converter, a step, an around or an observer, not more than one");
            return false;
        }
        return true;
    }

    /** The tag a class declares with {@code @Meta}, or {@code null}; read once, reporting a {@code @Meta} unread. */
    @Nullable TagType tagType(C type) {
        String name = backend.binaryName(type);
        if (tagTypesByName.containsKey(name)) {
            return tagTypesByName.get(name);
        }
        TagType read = null;
        try {
            read = backend.tagType(type);
        } catch (IllegalArgumentException e) {
            report(JvmProblem.META_UNREADABLE, type, null, "its @Meta cannot be read: " + e.getMessage());
        }
        tagTypesByName.put(name, read);
        return read;
    }

    /** What the glue a class declares reaches, read once. */
    Reach reach(C owner) {
        String ownerName = backend.binaryName(owner);
        Reach cached = reachCache.get(ownerName);
        if (cached != null) {
            return cached;
        }
        Reach reach = Reaches.of(backend, owner);
        reachCache.put(ownerName, reach);
        return reach;
    }

    /** Glue of another build module applies only when it is library glue, or a dialect's. */
    boolean visible(C type) {
        return backend.origin(type) != GlueBackend.Origin.EXTERNAL
                || reach(type).visibility() == Visibility.LIBRARY
                || declaredByDialect(type);
    }

    private boolean declaredByDialect(C type) {
        for (GlueDialect dialect : dialects) {
            if (dialect.declaresGlue(context(dialect), type)) {
                return true;
            }
        }
        return false;
    }

    /** What the dialects in use declare of a method, read once. */
    Contribution contribution(C owner, M method) {
        if (dialects.isEmpty()) {
            return Contribution.EMPTY;
        }
        Contribution read = contributions.get(method);
        if (read == null) {
            read = readContribution(owner, method);
            contributions.put(method, read);
        }
        return read;
    }

    private Contribution readContribution(C owner, M method) {
        List<Contribution.StepDeclaration> steps = new ArrayList<>();
        List<Contribution.HookDeclaration> hooks = new ArrayList<>();
        List<Contribution.ConverterDeclaration> converters = new ArrayList<>();
        for (GlueDialect dialect : dialects) {
            Contribution part = dialect.read(context(dialect), owner, method);
            steps.addAll(part.steps());
            hooks.addAll(part.hooks());
            converters.addAll(part.converters());
        }
        return steps.isEmpty() && hooks.isEmpty() && converters.isEmpty()
                ? Contribution.EMPTY : new Contribution(steps, hooks, converters);
    }

    /** Whether a dialect in use reads a parameter of a method as a transposed table. */
    boolean isTransposed(M method, int parameter) {
        for (GlueDialect dialect : dialects) {
            if (dialect.isTransposed(context(dialect), method, parameter)) {
                return true;
            }
        }
        return false;
    }

    /** How the first dialect in use that adapts tables to {@code type} does, or {@code null}. */
    @Nullable TypeAdapter dataTableAdapter(JvmType type) {
        for (GlueDialect dialect : dialects) {
            TypeAdapter adapter = dialect.dataTableAdapter(type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    /** How the first dialect in use that adapts DocStrings to {@code type} does, or {@code null}. */
    @Nullable TypeAdapter docStringAdapter(JvmType type) {
        for (GlueDialect dialect : dialects) {
            TypeAdapter adapter = dialect.docStringAdapter(type);
            if (adapter != null) {
                return adapter;
            }
        }
        return null;
    }

    /** What {@code dialect} reads with. */
    DialectContext<C, M, A> context(GlueDialect dialect) {
        return Objects.requireNonNull(dialectContexts.get(dialect));
    }

    private DialectContext<C, M, A> context(@Nullable CodeCatalog catalog) {
        return new DialectContext<>() {
            @Override
            public GlueBackend<C, M, A> backend() {
                return backend;
            }

            @Override
            public void report(C owner, @Nullable M method, String code, String message,
                               Map<String, String> arguments, Map<String, List<String>> lists) {
                if (catalog == null || catalog.code(code).isEmpty()) {
                    throw new IllegalArgumentException("a glue dialect reported " + code + ", none of its codes");
                }
                problems.add(new GlueProblem<>(JvmProblem.GLUE_SOURCE_ERROR, catalog.owner() + "/" + code, owner,
                        method, message, arguments, lists));
            }
        };
    }
}
