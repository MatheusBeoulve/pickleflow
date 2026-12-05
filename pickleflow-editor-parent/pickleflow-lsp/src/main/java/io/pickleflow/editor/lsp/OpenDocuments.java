package io.pickleflow.editor.lsp;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** The text of each document the editor has open, by its URI, as the editor last sent it. */
final class OpenDocuments {

    private final Map<String, String> texts = new ConcurrentHashMap<>();

    void open(String uri, String text) {
        texts.put(Objects.requireNonNull(uri, "uri"), Objects.requireNonNull(text, "text"));
    }

    void change(String uri, String text) {
        texts.computeIfPresent(Objects.requireNonNull(uri, "uri"), (key, old) -> Objects.requireNonNull(text, "text"));
    }

    void close(String uri) {
        texts.remove(Objects.requireNonNull(uri, "uri"));
    }

    @Nullable String text(String uri) {
        return texts.get(uri);
    }

    List<String> uris() {
        return List.copyOf(texts.keySet());
    }
}
