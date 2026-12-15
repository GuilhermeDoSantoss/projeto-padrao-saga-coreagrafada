package io.github.guilhermedosantoss.sagacommerce.orders;

import java.nio.ByteBuffer;
import java.util.UUID;

/** UUIDs as MySQL {@code BINARY(16)}, as the service stores them (ADR-003), for the integration tests' SQL. */
final class BinaryUuids {

    private BinaryUuids() {}

    static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    static UUID uuid(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
