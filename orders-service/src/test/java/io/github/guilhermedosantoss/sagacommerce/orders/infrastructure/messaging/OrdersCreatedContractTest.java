package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderPlaced;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ProductId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Quantity;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The produced orders.created v1 message matches contracts/events/orders.created/v1.schema.json. */
public class OrdersCreatedContractTest {

    public static final Path SCHEMA = Path.of("..", "contracts", "events", "orders.created", "v1.schema.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void producedEnvelopeSatisfiesTheSchemaAndTheIdentityRules() {
        OutboxWriter writer = mock(OutboxWriter.class);
        UUID order = UUID.randomUUID();
        UUID product = UUID.randomUUID();
        new OutboxOrderEventPublisher(writer, new EnvelopeSerializer(JSON), new UuidV7Generator())
                .record(
                        new OrderPlaced(
                                new OrderId(order),
                                new CustomerId("demo-customer-001"),
                                new ProductId(product),
                                new Quantity(2),
                                PaymentType.CREDIT_CARD,
                                Instant.parse("2026-12-14T10:00:00.123456Z")),
                        null);

        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(writer).append(captor.capture());
        OutboxMessage message = captor.getValue();
        JsonNode envelope = JSON.readTree(message.payload());

        assertThat(violations(envelope)).isEmpty();
        assertThat(envelope.get("eventId").asString())
                .isEqualTo(message.eventId().toString());
        assertThat(envelope.get("aggregateId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("correlationId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("payload").get("orderId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("occurredAt").asString()).isEqualTo("2026-12-14T10:00:00.123456Z");
        assertThat(message.topic()).isEqualTo("orders.created");
        assertThat(message.messageKey()).as("Kafka key = orderId").isEqualTo(order.toString());
        assertThat(message.aggregateId()).isEqualTo(order);
        assertThat(message.eventId().version()).isEqualTo(7);
    }

    @Test
    void schemaRejectsContractViolations() {
        ObjectNode valid = (ObjectNode) JSON.readTree("""
                {"eventId":"0194b9a6-0000-7000-8000-000000000001","eventType":"orders.created","schemaVersion":1,
                 "producer":"orders-service","aggregateType":"Order","aggregateId":"0194b9a6-0000-7000-8000-000000000002",
                 "correlationId":"0194b9a6-0000-7000-8000-000000000002","causationId":null,
                 "occurredAt":"2026-12-14T10:00:00Z",
                 "payload":{"orderId":"0194b9a6-0000-7000-8000-000000000002","customerId":"demo-customer-001",
                            "productId":"0194b9a6-0000-7000-8000-000000000003","quantity":2,"paymentType":"PIX"}}""");
        assertThat(violations(valid)).isEmpty();

        assertThat(violations(withPayload(valid, "quantity", 0))).isNotEmpty();
        assertThat(violations(withPayload(valid, "paymentType", "BOLETO"))).isNotEmpty();
        ObjectNode noCustomer = valid.deepCopy();
        ((ObjectNode) noCustomer.get("payload")).remove("customerId");
        assertThat(violations(noCustomer)).isNotEmpty();
        ObjectNode wrongVersion = valid.deepCopy();
        wrongVersion.put("schemaVersion", 2);
        assertThat(violations(wrongVersion)).isNotEmpty();
        ObjectNode unknownField = valid.deepCopy();
        unknownField.put("futureField", "ignored by consumers");
        assertThat(violations(unknownField))
                .as("forward compatible: unknown fields allowed")
                .isEmpty();
    }

    /** Validates a message against the orders.created v1 schema; shared with the integration tests. */
    public static java.util.List<String> violations(JsonNode message) {
        return schema().validate(message).stream().map(Object::toString).toList();
    }

    private static Schema schema() {
        try (InputStream in = Files.newInputStream(SCHEMA)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(in);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + SCHEMA.toAbsolutePath(), ex);
        }
    }

    private static ObjectNode withPayload(ObjectNode valid, String field, Object value) {
        ObjectNode copy = valid.deepCopy();
        ObjectNode payload = (ObjectNode) copy.get("payload");
        if (value instanceof Integer i) {
            payload.put(field, i);
        } else {
            payload.put(field, value.toString());
        }
        return copy;
    }
}
