package io.pickleflow.editor.intellij.gherkin.api;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * A DocString content type, such as {@code json}, that glue converts but that a feature cannot use.
 *
 * @param contentType    the content type, as written after a DocString's opening fence
 * @param unavailability why it cannot be used, and the fixes
 */
public record GherkinUnavailableDocStringType(@NotNull String contentType,
                                              @NotNull GherkinGlueUnavailability unavailability) {

    public GherkinUnavailableDocStringType {
        Objects.requireNonNull(contentType, "contentType");
        Objects.requireNonNull(unavailability, "unavailability");
    }
}
