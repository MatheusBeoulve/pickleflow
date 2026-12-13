package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.Language;
import com.intellij.lang.injection.MultiHostInjector;
import com.intellij.lang.injection.MultiHostRegistrar;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.syntax.DocStringInjection;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Injects native IntelliJ languages matching Gherkin DocString content types ({@code json}, {@code xml}, {@code sql},
 * {@code yaml}, {@code html}, etc.) into {@link ExtendedGherkinDocStringElement} hosts.
 */
public final class ExtendedGherkinDocStringInjector implements MultiHostInjector {

    private static final String JSON_ID = "JSON";
    private static final String JSON_PLACEHOLDER_LITERAL = "0";

    private record ContentSpan(int start, int end, String placeholder) {}

    private record Piece(int startRel, int endRel, int contentStart, int contentEnd) {}

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("json", "JSON"),
            Map.entry("application/json", "JSON"),
            Map.entry("xml", "XML"),
            Map.entry("application/xml", "XML"),
            Map.entry("text/xml", "XML"),
            Map.entry("html", "HTML"),
            Map.entry("text/html", "HTML"),
            Map.entry("yaml", "yaml"),
            Map.entry("yml", "yaml"),
            Map.entry("application/yaml", "yaml"),
            Map.entry("sql", "SQL"),
            Map.entry("application/sql", "SQL"),
            Map.entry("js", "JavaScript"),
            Map.entry("javascript", "JavaScript"),
            Map.entry("ts", "TypeScript"),
            Map.entry("typescript", "TypeScript"),
            Map.entry("java", "JAVA"),
            Map.entry("md", "Markdown"),
            Map.entry("markdown", "Markdown"),
            Map.entry("css", "CSS"));

    @Override
    public void getLanguagesToInject(@NotNull MultiHostRegistrar registrar, @NotNull PsiElement context) {
        if (!(context instanceof ExtendedGherkinDocStringElement host) || !host.isValidHost()) {
            return;
        }
        DocStringInjection injection = host.docStringInjection();
        if (injection == null) {
            return;
        }
        List<DocStringInjection.Range> ranges = injection.ranges();
        if (ranges.isEmpty()) {
            return;
        }
        Language language = resolveLanguage(host.contentType());
        if (language == null) {
            return;
        }
        int hostStart = host.getTextRange().getStartOffset();
        int hostLen = host.getTextLength();
        String content = injection.content();
        List<ContentSpan> maskedSpans = JSON_ID.equals(language.getID())
                ? jsonMaskedSpans(host, content)
                : List.of();
        List<Piece> pieces = buildPieces(ranges, hostStart, hostLen, maskedSpans);
        if (pieces.isEmpty()) {
            return;
        }

        registrar.startInjecting(language);
        int prevContentEnd = 0;
        for (int i = 0; i < pieces.size(); i++) {
            Piece piece = pieces.get(i);
            String prefix = renderGap(content, prevContentEnd, piece.contentStart(), maskedSpans);
            String suffix = i == pieces.size() - 1
                    ? renderGap(content, piece.contentEnd(), content.length(), maskedSpans)
                    : null;
            registrar.addPlace(prefix, suffix, host, TextRange.create(piece.startRel(), piece.endRel()));
            prevContentEnd = piece.contentEnd();
        }
        registrar.doneInjecting();
    }

    private static List<Piece> buildPieces(List<DocStringInjection.Range> ranges,
                                           int hostStart,
                                           int hostLen,
                                           List<ContentSpan> maskedSpans) {
        List<Piece> pieces = new ArrayList<>(ranges.size());
        int spanIdx = 0;
        for (DocStringInjection.Range r : ranges) {
            int startRel = Math.max(0, Math.min(hostLen, r.offset() - hostStart));
            int endRel = Math.max(startRel, Math.min(hostLen, r.end() - hostStart));
            if (endRel <= startRel) {
                continue;
            }
            int curContent = r.contentOffset();
            int len = endRel - startRel;
            int rangeEndContent = curContent + len;
            int curRel = startRel;
            while (spanIdx < maskedSpans.size() && maskedSpans.get(spanIdx).end() <= curContent) {
                spanIdx++;
            }
            while (curContent < rangeEndContent && spanIdx < maskedSpans.size()) {
                ContentSpan span = maskedSpans.get(spanIdx);
                if (span.start() >= rangeEndContent) {
                    break;
                }
                if (span.start() > curContent) {
                    int segLen = span.start() - curContent;
                    pieces.add(new Piece(curRel, curRel + segLen, curContent, span.start()));
                }
                int skipTo = Math.min(rangeEndContent, span.end());
                curRel += skipTo - curContent;
                curContent = skipTo;
                if (span.end() <= rangeEndContent) {
                    spanIdx++;
                }
            }
            if (curContent < rangeEndContent) {
                pieces.add(new Piece(curRel, endRel, curContent, rangeEndContent));
            }
        }
        return pieces;
    }

    private static @Nullable String renderGap(String content,
                                              int from,
                                              int to,
                                              List<ContentSpan> maskedSpans) {
        if (from >= to) {
            return null;
        }
        if (maskedSpans.isEmpty()) {
            return content.substring(from, to);
        }
        StringBuilder sb = new StringBuilder();
        int cursor = from;
        for (ContentSpan span : maskedSpans) {
            if (span.end() <= cursor) {
                continue;
            }
            if (span.start() >= to) {
                break;
            }
            if (span.start() > cursor) {
                sb.append(content, cursor, span.start());
            }
            if (span.start() >= from) {
                sb.append(span.placeholder());
            }
            cursor = Math.min(to, span.end());
        }
        if (cursor < to) {
            sb.append(content, cursor, to);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static List<ContentSpan> jsonMaskedSpans(ExtendedGherkinDocStringElement host, String content) {
        ValueSyntax syntax = ValueSyntax.DEFAULT;
        List<ValueSpan> valueSpans = syntax.find(content);
        List<OutlineParameter> outlineParams = isInsideOutline(host) ? OutlineParameter.find(content) : List.of();
        if (valueSpans.isEmpty() && outlineParams.isEmpty()) {
            return List.of();
        }
        boolean[] quoted = doubleQuotedMask(content);
        List<ContentSpan> result = new ArrayList<>();
        for (ValueSpan span : valueSpans) {
            if (span.start() < quoted.length && !quoted[span.start()]) {
                result.add(new ContentSpan(span.start(), span.end(), JSON_PLACEHOLDER_LITERAL));
            }
        }
        for (OutlineParameter param : outlineParams) {
            if (param.offset() < quoted.length && !quoted[param.offset()] && !overlaps(result, param.offset(), param.end())) {
                result.add(new ContentSpan(param.offset(), param.end(), JSON_PLACEHOLDER_LITERAL));
            }
        }
        result.sort(Comparator.comparingInt(ContentSpan::start));
        return result;
    }

    private static boolean overlaps(List<ContentSpan> existing, int start, int end) {
        for (ContentSpan span : existing) {
            if (start < span.end() && end > span.start()) {
                return true;
            }
        }
        return false;
    }

    private static boolean[] doubleQuotedMask(String content) {
        boolean[] quoted = new boolean[content.length()];
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            quoted[i] = inString;
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            }
        }
        return quoted;
    }

    private static boolean isInsideOutline(ExtendedGherkinDocStringElement host) {
        PsiFile file = host.getContainingFile();
        if (file == null) {
            return false;
        }
        int hostStart = host.getTextRange().getStartOffset();
        SyntaxTree tree = ExtendedGherkinLanguageService.parseSyntaxOnly(file);
        List<SyntaxNode> path = tree.nodesAt(hostStart);
        for (int i = path.size() - 1; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.SCENARIO) {
                return node.node(NodeKind.EXAMPLES) != null
                        || node.token(TokenKind.SCENARIO_OUTLINE_KEYWORD) != null;
            }
        }
        return false;
    }

    @Override
    public @NotNull List<? extends Class<? extends PsiElement>> elementsToInjectIn() {
        return List.of(ExtendedGherkinDocStringElement.class);
    }

    static @Nullable Language resolveLanguage(@NotNull String contentType) {
        String raw = contentType.strip();
        int semi = raw.indexOf(';');
        if (semi >= 0) {
            raw = raw.substring(0, semi).strip();
        }
        if (raw.isEmpty()) {
            return null;
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        String mappedId = ALIASES.get(lower);
        if (mappedId != null) {
            Language aliased = Language.findLanguageByID(mappedId);
            if (aliased != null) {
                return aliased;
            }
        }
        Language direct = Language.findLanguageByID(raw);
        if (direct != null) {
            return direct;
        }
        for (String mime : List.of(lower, "application/" + lower, "text/" + lower)) {
            Collection<Language> byMime = Language.findInstancesByMimeType(mime);
            if (!byMime.isEmpty()) {
                return byMime.iterator().next();
            }
        }
        for (Language candidate : Language.getRegisteredLanguages()) {
            if (!Language.ANY.equals(candidate) && candidate.getID().equalsIgnoreCase(raw)) {
                return candidate;
            }
        }
        return null;
    }
}
