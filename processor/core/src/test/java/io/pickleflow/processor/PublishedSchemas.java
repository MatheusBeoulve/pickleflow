package io.pickleflow.processor;

import com.networknt.schema.Error;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Checks what the processor writes against the published interchange schemas, as every producer must. */
final class PublishedSchemas {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PublishedSchemas() {}

    /**
     * @param owner    a class of the module publishing the schema
     * @param resource the schema, as a resource of {@code owner}
     * @param file     a file the processor wrote
     * @return how it breaks the schema; empty when it conforms
     */
    static List<Error> errors(Class<?> owner, String resource, Path file) {
        try (InputStream schema = Objects.requireNonNull(owner.getResourceAsStream(resource), resource)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema)
                    .validate(JSON.readTree(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
