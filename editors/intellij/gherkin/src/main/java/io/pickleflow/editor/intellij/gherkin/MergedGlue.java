package io.pickleflow.editor.intellij.gherkin;

import com.intellij.psi.PsiElement;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueSnapshot;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/** The glue every contributor gives a feature, as one snapshot. */
final class MergedGlue {

    private MergedGlue() {}

    /**
     * @param vocabulary the contributors' vocabularies, merged
     * @return {@code snapshots} as one: their unavailable glue, hooks and configurers together, and each resolver asking them in
     *         turn until one finds a target
     */
    static @NotNull GherkinGlueSnapshot of(@NotNull GherkinVocabulary vocabulary,
                                           @NotNull List<GherkinGlueSnapshot> snapshots) {
        return GherkinGlueSnapshot.builder(vocabulary)
                .unavailableSteps(snapshots.stream().flatMap(s -> s.unavailableSteps().stream()).toList())
                .unavailableDocStringTypes(snapshots.stream().flatMap(s -> s.unavailableDocStringTypes().stream()).toList())
                .hooks(snapshots.stream().flatMap(s -> s.hooks().stream()).toList())
                .configurers(snapshots.stream().flatMap(s -> s.configurers().stream()).toList())
                .stepResolver(id -> first(snapshots, s -> s.stepResolver().apply(id)))
                .tagResolver(id -> first(snapshots, s -> s.tagResolver().apply(id)))
                .attributeResolver((tag, name) -> first(snapshots, s -> s.attributeResolver().apply(tag, name)))
                .attributeValueResolver((tag, name, value) ->
                        first(snapshots, s -> s.attributeValueResolver().resolve(tag, name, value)))
                .parameterTypeResolver((step, placeholder) ->
                        first(snapshots, s -> s.parameterTypeResolver().apply(step, placeholder)))
                .docStringTypeResolver((step, contentType) ->
                        first(snapshots, s -> s.docStringTypeResolver().apply(step, contentType)))
                .dataTableTypeResolver(step -> first(snapshots, s -> s.dataTableTypeResolver().apply(step)))
                .hookResolver(id -> first(snapshots, s -> s.hookResolver().apply(id)))
                .configurerResolver(id -> first(snapshots, s -> s.configurerResolver().apply(id)))
                .build();
    }

    private static @Nullable PsiElement first(List<GherkinGlueSnapshot> snapshots,
                                              Function<GherkinGlueSnapshot, @Nullable PsiElement> lookup) {
        for (GherkinGlueSnapshot snapshot : snapshots) {
            PsiElement target = lookup.apply(snapshot);
            if (target != null) {
                return target;
            }
        }
        return null;
    }
}
