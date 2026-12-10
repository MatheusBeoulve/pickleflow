package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.NonBlockingReadAction;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiAnchor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNamedElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.editor.intellij.gherkin.api.GherkinHook;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUse;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.PropertyKey;
import org.jetbrains.annotations.TestOnly;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What of the feature files a glue declaration leads to: the one value its gutter icon and its Code Vision hint both
 * show, so the two read and lead the same. The first of the two to ask works it out; it is kept until a feature file or
 * the glue changes.
 *
 * <ul>
 *   <li>{@link #of} gives the value to draw: its {@link #label()} and {@link #popupTitle()}.</li>
 *   <li>{@link #readTargets} reads what a click leads to: the uses as they are when clicked.</li>
 * </ul>
 *
 * <p>The uses are kept by anchor, a file and a range, so keeping them keeps no feature's tree in memory.</p>
 */
final class GlueFeatureUses {

    private static final Key<CachedValue<GlueFeatureUses>> KEY = Key.create("pickleflow.glue.feature.uses");
    private static final AtomicLong COMPUTATIONS = new AtomicLong();

    private final @Nls String label;
    private final @Nls String popupTitle;
    private final List<PsiAnchor> uses;

    private GlueFeatureUses(@Nls String label, @Nls String popupTitle, List<PsiAnchor> uses) {
        this.label = label;
        this.popupTitle = popupTitle;
        this.uses = uses;
    }

    /**
     * Requires a read action.
     *
     * @param declaration a method or class
     * @return what of the feature files it leads to; {@code null} when it is no glue, nothing in a feature uses it, or
     *         the IDE is indexing
     */
    static @Nullable GlueFeatureUses of(@NotNull PsiElement declaration) {
        Project project = declaration.getProject();
        if (DumbService.isDumb(project) || !declaration.isValid()) {
            return null;
        }
        GherkinFeatureUsages usages = project.getService(GherkinFeatureUsages.class);
        return CachedValuesManager.getManager(project).getCachedValue(declaration, KEY,
                () -> CachedValueProvider.Result.create(compute(declaration), usages.modificationTracker()), false);
    }

    /**
     * What a click on {@code declaration}'s gutter icon or Code Vision hint leads to: its uses as they are when clicked,
     * which may be later than when the icon or hint was drawn. The read waits for indexing to end, so run it off the UI
     * thread: synchronously from a background thread, or submitted.
     *
     * @return the read of the feature elements; none when the declaration is gone or nothing uses it any more
     */
    static @NotNull NonBlockingReadAction<List<PsiElement>> readTargets(@NotNull PsiElement declaration) {
        return ReadAction.nonBlocking(() -> {
            GlueFeatureUses current = of(declaration);
            return current != null ? current.elements() : List.<PsiElement>of();
        }).inSmartMode(declaration.getProject());
    }

    /** @return what a click says when nothing uses the declaration any more, the same from the icon and the hint */
    static @NotNull @Nls String noTargetsText() {
        return PickleFlowJavaBundle.message("glue.uses.none");
    }

    /** @return what the uses are, by kind and count, such as {@code 3 feature steps, 1 Examples value} */
    @NotNull @Nls String label() {
        return label;
    }

    /** @return the title of the popup listing the uses */
    @NotNull @Nls String popupTitle() {
        return popupTitle;
    }

    /** @return how many times a declaration's uses have been worked out, for tests to tell it from a kept one */
    @TestOnly
    static long computations() {
        return COMPUTATIONS.get();
    }

    private @NotNull List<PsiElement> elements() {
        List<PsiElement> elements = new ArrayList<>(uses.size());
        for (PsiAnchor anchor : uses) {
            PsiElement element = anchor.retrieve();
            if (element != null && element.isValid()) {
                elements.add(element);
            }
        }
        return elements;
    }

    private static @Nullable GlueFeatureUses compute(PsiElement declaration) {
        GlueKind kind = GlueKind.of(declaration);
        if (kind == null) {
            return null;
        }
        COMPUTATIONS.incrementAndGet();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(declaration.getProject());
        Tally tally = new Tally();
        if (kind == GlueKind.HOOKS) {
            JavaGlueUsages.processWrapped((PsiMethod) declaration, scope,
                    node -> tally.add(node.node(), Counted.of(node.kind())));
        } else {
            for (PsiElement target : referredToAs(declaration)) {
                JavaGlueUsages.processUses(target, scope, use -> tally.add(use.element(), Counted.of(use.part())));
            }
        }
        if (tally.isEmpty()) {
            return null;
        }
        String counts = tally.text();
        String label = kind == GlueKind.HOOKS ? PickleFlowJavaBundle.message("glue.uses.wraps", counts) : counts;
        String name = Objects.toString(((PsiNamedElement) declaration).getName(), "");
        return new GlueFeatureUses(label, kind.popupTitle(name), tally.anchors());
    }

    /** @return what the features refer to for {@code declaration}: for a policy, the tag types given it; else itself */
    private static List<? extends PsiElement> referredToAs(PsiElement declaration) {
        return declaration instanceof PsiClass psiClass && !JavaGlueDeclarations.isMetaAnnotation(psiClass)
                ? JavaGlueUsages.tagTypesOfPolicy(psiClass)
                : List.of(declaration);
    }

    /** What a use is counted as, in the order a label lists them. */
    private enum Counted {
        STEP("glue.uses.count.step"),
        EXAMPLES_VALUE("glue.uses.count.examples.value"),
        TAG("glue.uses.count.tag"),
        FEATURE("glue.uses.count.feature"),
        RULE("glue.uses.count.rule"),
        SCENARIO("glue.uses.count.scenario");

        private final String key;

        Counted(@PropertyKey(resourceBundle = PickleFlowJavaBundle.PATH) String key) {
            this.key = key;
        }

        static Counted of(GherkinUse.Part part) {
            return switch (part) {
                case STEP -> STEP;
                case EXAMPLES_VALUE -> EXAMPLES_VALUE;
                case TAG -> TAG;
            };
        }

        static Counted of(GherkinHook.Wraps wraps) {
            return switch (wraps) {
                case FEATURE -> FEATURE;
                case RULE -> RULE;
                case SCENARIO -> SCENARIO;
            };
        }
    }

    /** The uses found, each element once, and how many of each kind. */
    private static final class Tally {

        private final Set<PsiElement> found = new LinkedHashSet<>();
        private final Map<Counted, Integer> counts = new EnumMap<>(Counted.class);

        /**
         * Counts {@code element} once, however often it is found.
         *
         * @return {@code true}, to keep looking
         */
        boolean add(PsiElement element, Counted counted) {
            if (found.add(element)) {
                counts.merge(counted, 1, Integer::sum);
            }
            return true;
        }

        boolean isEmpty() {
            return found.isEmpty();
        }

        /** @return the counts, such as {@code 3 feature steps, 1 Examples value} */
        String text() {
            List<String> parts = new ArrayList<>(counts.size());
            counts.forEach((counted, count) -> parts.add(PickleFlowJavaBundle.message(counted.key, count)));
            return String.join(", ", parts);
        }

        List<PsiAnchor> anchors() {
            List<PsiAnchor> anchors = new ArrayList<>(found.size());
            for (PsiElement element : found) {
                anchors.add(PsiAnchor.create(element));
            }
            return List.copyOf(anchors);
        }
    }
}
