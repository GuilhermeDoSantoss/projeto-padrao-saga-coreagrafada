package io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * SHA-256 (lowercase hex) of the canonical form of a request. Components are validated values joined by
 * {@code |} after their length, so no component can be confused with another ({@code "a|b"} + {@code "c"}
 * never equals {@code "a"} + {@code "b|c"}).
 */
public record RequestFingerprint(String value) {

    private static final Pattern FORMAT = Pattern.compile("[0-9a-f]{64}");

    public RequestFingerprint {
        if (value == null || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("fingerprint must be 64 lowercase hex characters");
        }
    }

    public static RequestFingerprint of(String... components) {
        StringBuilder canonical = new StringBuilder();
        for (String component : components) {
            canonical.append(component.length()).append(':').append(component).append('|');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return new RequestFingerprint(HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is mandatory on every Java platform", ex);
        }
    }
}
