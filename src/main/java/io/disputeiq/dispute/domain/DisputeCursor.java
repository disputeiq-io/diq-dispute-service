package io.disputeiq.dispute.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/** Opaque keyset pagination cursor encoding {@code (createdAt, id)} as URL-safe Base64. */
public record DisputeCursor(Instant createdAt, UUID id) {

    public DisputeCursor {
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(id, "id must not be null");
    }

    public String encode() {
        String payload = createdAt.toString() + "|" + id.toString();
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public static DisputeCursor decode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("cursor must not be blank");
        }
        byte[] bytes = Base64.getUrlDecoder().decode(raw.strip());
        String payload = new String(bytes, StandardCharsets.UTF_8);
        int separatorIndex = payload.indexOf('|');
        if (separatorIndex <= 0
                || separatorIndex >= payload.length() - 1
                || payload.indexOf('|', separatorIndex + 1) != -1) {
            throw new IllegalArgumentException("Invalid cursor format");
        }
        String timestampPart = payload.substring(0, separatorIndex);
        String uuidPart = payload.substring(separatorIndex + 1);
        Instant parsedCreatedAt;
        try {
            parsedCreatedAt = Instant.parse(timestampPart);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Invalid cursor timestamp", ex);
        }
        UUID parsedId = UUID.fromString(uuidPart);
        return new DisputeCursor(parsedCreatedAt, parsedId);
    }
}
