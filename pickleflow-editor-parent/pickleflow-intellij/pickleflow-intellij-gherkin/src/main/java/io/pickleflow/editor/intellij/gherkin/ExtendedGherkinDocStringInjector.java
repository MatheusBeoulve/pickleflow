package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lang.Language;
import com.intellij.lang.injection.MultiHostInjector;
import com.intellij.lang.injection.MultiHostRegistrar;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import io.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinDocStringElement;
import io.pickleflow.gherkin.syntax.DocStringInjection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Injects native IntelliJ languages matching Gherkin DocString content types ({@code json}, {@code xml}, {@code sql},
 * {@code yaml}, {@code html}, etc.) into {@link ExtendedGherkinDocStringElement} hosts.
 */
public final class ExtendedGherkinDocStringInjector implements MultiHostInjector {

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
        registrar.startInjecting(language);
        int prevContentEnd = 0;
        for (int i = 0; i < ranges.size(); i++) {
            DocStringInjection.Range r = ranges.get(i);
            int startRel = Math.max(0, Math.min(hostLen, r.offset() - hostStart));
            int endRel = Math.max(startRel, Math.min(hostLen, r.end() - hostStart));
            String prefix = r.contentOffset() > prevContentEnd
                    ? content.substring(prevContentEnd, r.contentOffset())
                    : null;
            int nextContentEnd = r.contentOffset() + (r.end() - r.offset());
            String suffix = (i == ranges.size() - 1 && nextContentEnd < content.length())
                    ? content.substring(nextContentEnd)
                    : null;
            if (endRel > startRel) {
                registrar.addPlace(prefix, suffix, host, TextRange.create(startRel, endRel));
            }
            prevContentEnd = nextContentEnd;
        }
        registrar.doneInjecting();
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
            if (candidate != Language.ANY && candidate.getID().equalsIgnoreCase(raw)) {
                return candidate;
            }
        }
        return null;
    }
}
