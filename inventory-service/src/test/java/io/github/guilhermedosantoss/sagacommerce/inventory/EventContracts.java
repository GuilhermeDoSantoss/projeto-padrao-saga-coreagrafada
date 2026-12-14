package io.github.guilhermedosantoss.sagacommerce.inventory;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Validates messages against {@code contracts/events/<topic>/v1.schema.json} (ADR-013). */
public final class EventContracts {

    private EventContracts() {}

    public static List<String> violations(String topic, JsonNode message) {
        return schema(topic).validate(message).stream().map(Object::toString).toList();
    }

    private static Schema schema(String topic) {
        Path path = Path.of("..", "contracts", "events", topic, "v1.schema.json");
        try (InputStream in = Files.newInputStream(path)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(in);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + path.toAbsolutePath(), ex);
        }
    }
}
