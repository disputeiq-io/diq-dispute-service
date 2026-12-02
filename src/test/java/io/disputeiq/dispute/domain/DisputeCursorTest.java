package io.disputeiq.dispute.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DisputeCursorTest {

    @Test
    void encodesAndDecodesRoundTripWithPrecision() {
        Instant createdAt = Instant.parse("2026-12-02T09:51:11.123456789Z");
        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        DisputeCursor cursor = new DisputeCursor(createdAt, id);

        String encoded = cursor.encode();

        assertThat(encoded).isNotBlank();
        assertThat(encoded).doesNotContain("=");
        assertThat(encoded).doesNotContain("+");
        assertThat(encoded).doesNotContain("/");

        DisputeCursor decoded = DisputeCursor.decode(encoded);
        assertThat(decoded).isEqualTo(cursor);
        assertThat(decoded.createdAt()).isEqualTo(createdAt);
        assertThat(decoded.id()).isEqualTo(id);
    }

    @Test
    void rejectsNullAndBlankCursors() {
        assertThatThrownBy(() -> DisputeCursor.decode(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DisputeCursor.decode(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DisputeCursor.decode("   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidBase64() {
        assertThatThrownBy(() -> DisputeCursor.decode("not!valid!base64==="))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMalformedPayloadsWithoutOrWithExtraDelimiters() {
        String missingSeparator =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString("2026-12-02T09:51:11Z".getBytes(StandardCharsets.UTF_8));
        String extraSeparator =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "2026-12-02T09:51:11Z|123e4567-e89b-12d3-a456-426614174000|extra"
                                        .getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> DisputeCursor.decode(missingSeparator))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DisputeCursor.decode(extraSeparator))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBadTimestampAndBadUuid() {
        String badTimestamp =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "not-an-instant|123e4567-e89b-12d3-a456-426614174000"
                                        .getBytes(StandardCharsets.UTF_8));
        String badUuid =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(
                                "2026-12-02T09:51:11Z|not-a-uuid".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> DisputeCursor.decode(badTimestamp))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DisputeCursor.decode(badUuid))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
