package io.pickleflow.editor.intellij.java;

import com.intellij.icons.AllIcons;
import com.intellij.ide.util.EditSourceUtil;
import com.intellij.lang.documentation.DocumentationMarkup;
import com.intellij.lang.documentation.DocumentationSettings;
import com.intellij.model.Pointer;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.richcopy.HtmlSyntaxInfoUtil;
import com.intellij.openapi.util.Segment;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.platform.backend.documentation.DocumentationResult;
import com.intellij.platform.backend.documentation.DocumentationTarget;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiFileRange;
import com.intellij.psi.presentation.java.SymbolPresentationUtil;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Documentation for a parameter placeholder (such as {@code {shopname}}) inside a Java step annotation pattern:
 * shows its type, description, accepted regular expressions, example, and a link to its {@code @ParameterType}
 * declaration.
 */
@SuppressWarnings("UnstableApiUsage") // experimental Platform docs APIs are the only ones; Plugin Verifier passes
final class JavaStepPatternDocTarget implements DocumentationTarget {

    private static final Pattern PARAGRAPHS = Pattern.compile("\\n\\s*\\n");

    private final PsiFile file;
    private final TextRange range;
    private final ParameterTypeSchema schema;
    private final @Nullable PsiMethod method;
    private final @Nullable String outOfReachReason;

    private JavaStepPatternDocTarget(@NotNull PsiFile file,
                                     @NotNull TextRange range,
                                     @NotNull ParameterTypeSchema schema,
                                     @Nullable PsiMethod method,
                                     @Nullable String outOfReachReason) {
        this.file = file;
        this.range = range;
        this.schema = schema;
        this.method = method;
        this.outOfReachReason = outOfReachReason;
    }

    /** @return documentation for the parameter placeholder at {@code offset} in {@code file}, or {@code null} */
    static @Nullable JavaStepPatternDocTarget at(@NotNull PsiFile file, int offset) {
        if (!(file instanceof PsiJavaFile) || !file.isValid() || offset < 0 || offset > file.getTextLength()) {
            return null;
        }
        PsiLiteralExpression literal = literalAt(file, offset);
        if (literal == null || literal.isTextBlock()) {
            return null;
        }
        if (PsiTreeUtil.getParentOfType(literal, PsiAnnotation.class, true,
                PsiCodeBlock.class, PsiStatement.class) == null) {
            return null;
        }
        JavaAnnotationStrings.StepPatternTarget stepTarget = JavaAnnotationStrings.resolveStepPattern(literal);
        if (stepTarget == null || stepTarget.patternKind() != StepType.PatternKind.EXPRESSION) {
            return null;
        }
        String literalText = literal.getText();
        int literalStart = literal.getTextRange().getStartOffset();
        Match matched = matchAt(stepTarget, literalText, literalStart, offset);
        if (matched == null) {
            return null;
        }
        ParameterTypeSchema schema = stepTarget.findSchema(matched.placeholder());
        if (schema == null) {
            return null;
        }
        PsiMethod method = stepTarget.findMethod(matched.placeholder());
        JavaAnnotationStrings.OutOfReachParameter outOfReach = stepTarget.findOutOfReach(matched.placeholder());
        return new JavaStepPatternDocTarget(file, matched.range(), schema, method,
                outOfReach != null ? outOfReach.reason() : null);
    }

    private record Match(@NotNull TextRange range, @NotNull String placeholder) {}

    private static @Nullable Match matchAt(JavaAnnotationStrings.StepPatternTarget stepTarget,
                                           String literalText,
                                           int literalStart,
                                           int offset) {
        Match boundary = null;
        for (StepExpressionAnalysis.Highlight h : StepExpressionAnalysis.highlights(
                stepTarget.pattern(), stepTarget.patternKind(), stepTarget.readWith())) {
            TextRange rel = JavaAnnotationStrings.mapRangeInLiteral(literalText, h.offset(), h.end());
            if (rel == null) {
                continue;
            }
            TextRange docRange = rel.shiftRight(literalStart);
            boolean inside = offset >= docRange.getStartOffset() && offset < docRange.getEndOffset();
            boolean atEnd = offset == docRange.getEndOffset() && boundary == null;
            if (!inside && !atEnd) {
                continue;
            }
            Match match = new Match(docRange, stepTarget.pattern().substring(h.offset(), h.end()));
            if (inside) {
                return match;
            }
            boundary = match;
        }
        return boundary;
    }

    private static @Nullable PsiLiteralExpression literalAt(PsiFile file, int offset) {
        PsiLiteralExpression direct = PsiTreeUtil.getParentOfType(
                file.findElementAt(offset), PsiLiteralExpression.class, false);
        if (direct != null) {
            return direct;
        }
        return offset > 0
                ? PsiTreeUtil.getParentOfType(file.findElementAt(offset - 1), PsiLiteralExpression.class, false)
                : null;
    }

    @NotNull PsiFile file() {
        return file;
    }

    @Nullable PsiMethod method() {
        return method;
    }

    @Override
    public @NotNull Pointer<JavaStepPatternDocTarget> createPointer() {
        SmartPsiFileRange pointerRange = SmartPointerManager.getInstance(file.getProject())
                .createSmartPsiFileRangePointer(file, range);
        return pointer(pointerRange);
    }

    private static Pointer<JavaStepPatternDocTarget> pointer(SmartPsiFileRange range) {
        return () -> {
            PsiFile current = range.getElement();
            Segment segment = range.getRange();
            if (current == null || !current.isValid() || segment == null) {
                return null;
            }
            return at(current, segment.getStartOffset());
        };
    }

    @Override
    public @NotNull TargetPresentation computePresentation() {
        return TargetPresentation.builder(schema.placeholder())
                .icon(AllIcons.Nodes.Parameter)
                .locationText(file.getName(), file.isValid() ? file.getIcon(0) : null)
                .presentation();
    }

    @Override
    public @Nullable Navigatable getNavigatable() {
        return method != null && method.isValid() ? EditSourceUtil.getDescriptor(method) : null;
    }

    @Override
    public @Nullable String computeDocumentationHint() {
        if (!file.isValid()) {
            return null;
        }
        String hint;
        if (method != null && method.isValid()) {
            String presentable = SymbolPresentationUtil.getSymbolPresentableText(method);
            String container = SymbolPresentationUtil.getSymbolContainerText(method);
            hint = container != null && !container.isBlank()
                    ? schema.placeholder() + " — " + presentable + " " + container
                    : schema.placeholder() + " — " + presentable;
        } else if (!schema.type().isEmpty() && !ParameterTypeSchema.ANY.equals(schema.type())) {
            hint = schema.placeholder() + " : " + schema.type();
        } else {
            hint = schema.placeholder();
        }
        return StringUtil.escapeXmlEntities(hint);
    }

    @Override
    public @Nullable DocumentationResult computeDocumentation() {
        if (!file.isValid()) {
            return null;
        }
        List<HtmlChunk> parts = new ArrayList<>();
        parts.add(DocumentationMarkup.DEFINITION_ELEMENT.child(
                DocumentationMarkup.PRE_ELEMENT.child(definitionChunk())));

        List<HtmlChunk> content = contentChunks();
        if (!content.isEmpty()) {
            parts.add(DocumentationMarkup.CONTENT_ELEMENT.children(content));
        }

        List<HtmlChunk> sections = sectionRows();
        if (!sections.isEmpty()) {
            parts.add(DocumentationMarkup.SECTIONS_TABLE.children(sections));
        }

        parts.add(DocumentationMarkup.BOTTOM_ELEMENT.child(
                DocumentationMarkup.GRAYED_ELEMENT.addText(file.getName())));

        return DocumentationResult.documentation(HtmlChunk.fragment(parts.toArray(HtmlChunk[]::new)).toString());
    }

    private HtmlChunk definitionChunk() {
        HtmlChunk placeholder = HtmlChunk.raw(HtmlSyntaxInfoUtil.appendStyledSpan(
                new StringBuilder(),
                DefaultLanguageHighlighterColors.PARAMETER,
                StringUtil.escapeXmlEntities(schema.placeholder()),
                DocumentationSettings.getHighlightingSaturation(false)).toString());
        if (schema.type().isEmpty() || ParameterTypeSchema.ANY.equals(schema.type())) {
            return placeholder;
        }
        return HtmlChunk.fragment(placeholder, HtmlChunk.text(" : "), HtmlChunk.tag("code").addText(schema.type()));
    }

    private List<HtmlChunk> contentChunks() {
        List<HtmlChunk> content = new ArrayList<>();
        for (String paragraph : PARAGRAPHS.split(schema.description().strip(), -1)) {
            if (!paragraph.isBlank()) {
                content.add(HtmlChunk.p().addText(paragraph.strip().replaceAll("\\s*\\n\\s*", " ")));
            }
        }
        if (outOfReachReason != null) {
            content.add(HtmlChunk.p().child(HtmlChunk.tag("b").addText(outOfReachReason)));
        }
        return content;
    }

    private List<HtmlChunk> sectionRows() {
        List<HtmlChunk> sections = new ArrayList<>();
        List<HtmlChunk> matches = new ArrayList<>();
        for (String regexp : schema.regexps()) {
            if (!matches.isEmpty()) {
                matches.add(HtmlChunk.br());
            }
            matches.add(HtmlChunk.tag("code").addText(regexp));
        }
        if (!matches.isEmpty()) {
            addSection(sections, PickleFlowJavaBundle.message("doc.section.matches"),
                    HtmlChunk.fragment(matches.toArray(HtmlChunk[]::new)));
        }
        if (!schema.example().isEmpty()) {
            addSection(sections, PickleFlowJavaBundle.message("doc.section.example"),
                    HtmlChunk.tag("code").addText(schema.example()));
        }
        if (method != null && method.isValid()) {
            String presentable = SymbolPresentationUtil.getSymbolPresentableText(method);
            String container = SymbolPresentationUtil.getSymbolContainerText(method);
            HtmlChunk link = HtmlChunk.link(JavaStepPatternDocLinks.parameterType(range.getStartOffset()),
                    HtmlChunk.tag("code").addText(presentable));
            HtmlChunk value = container == null || container.isBlank()
                    ? link
                    : HtmlChunk.fragment(link, DocumentationMarkup.GRAYED_ELEMENT.addText(" " + container));
            addSection(sections, PickleFlowJavaBundle.message("doc.section.declared.by"), value);
        }
        return sections;
    }

    private static void addSection(List<HtmlChunk> sections, String label, HtmlChunk value) {
        sections.add(HtmlChunk.tag("tr").children(
                DocumentationMarkup.SECTION_HEADER_CELL.child(HtmlChunk.text(label + ":")),
                DocumentationMarkup.SECTION_CONTENT_CELL.child(value)));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof JavaStepPatternDocTarget that
                && file.equals(that.file)
                && range.equals(that.range)
                && schema.placeholder().equals(that.schema.placeholder());
    }

    @Override
    public int hashCode() {
        return Objects.hash(file, range, schema.placeholder());
    }
}
