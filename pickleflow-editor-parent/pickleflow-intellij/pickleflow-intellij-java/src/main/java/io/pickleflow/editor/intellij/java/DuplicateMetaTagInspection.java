package io.pickleflow.editor.intellij.java;

import com.intellij.codeInspection.AbstractBaseJavaLocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.DumbService;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reports conflicting {@code @Meta} tag names or aliases across annotation types in the current Java module scope.
 */
public final class DuplicateMetaTagInspection extends AbstractBaseJavaLocalInspectionTool {

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            @Override
            public void visitClass(@NotNull PsiClass aClass) {
                if (!aClass.isAnnotationType() || DumbService.isDumb(aClass.getProject())) {
                    return;
                }
                GherkinVocabulary vocabulary =
                        JavaPsiGlueContributor.snapshotFor(aClass.getProject(), aClass.getContainingFile()).vocabulary();
                TagType thisTag = vocabulary.tagType(JavaPsiMetaTagReader.classId(aClass)).orElse(null);
                if (thisTag == null) {
                    return;
                }
                Set<String> reportedNames = new HashSet<>();
                for (String name : thisTag.names()) {
                    if (!reportedNames.add(name.toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    List<TagType> matching = vocabulary.tagTypes(name);
                    if (matching.size() > 1) {
                        List<String> others = matching.stream()
                                .map(TagType::id)
                                .filter(id -> !id.equals(thisTag.id()))
                                .toList();
                        if (!others.isEmpty()) {
                            PsiElement anchor = aClass.getNameIdentifier() != null ? aClass.getNameIdentifier() : aClass;
                            holder.registerProblem(
                                    anchor,
                                    "Duplicate @Meta tag name '@" + name + "'; also declared by "
                                            + String.join(", ", others),
                                    ProblemHighlightType.GENERIC_ERROR);
                        }
                    }
                }
            }
        };
    }
}
