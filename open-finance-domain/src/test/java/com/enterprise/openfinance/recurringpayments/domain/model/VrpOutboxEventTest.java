package com.enterprise.openfinance.recurringpayments.domain.model;

import com.enterprise.openfinance.recurringpayments.domain.port.out.VrpOutboxPort;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class VrpOutboxEventTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    void shouldCreateValidOutboxEventAndSupportNoOpPort() {
        VrpOutboxEvent event = new VrpOutboxEvent(
                "evt-1",
                "evt.pay.payment.v1",
                "evt.pay.payment.v1",
                "CONS-1",
                "PAY-1",
                "{}",
                "/open-finance/vrp-consents",
                "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
                "CONS-1",
                NOW,
                "PENDING",
                0,
                null
        );

        VrpOutboxPort noOp = VrpOutboxPort.noOp();
        assertThat(noOp.enqueue(event)).isEqualTo(event);
        assertThat(noOp.findPendingBatch(10)).isEmpty();
        noOp.markDispatched("evt-1");
        noOp.markFailed("evt-1", "ignored");
    }

    @Test
    void shouldRejectInvalidOutboxFields() {
        assertThatThrownBy(() -> new VrpOutboxEvent(
                " ", "evt", "topic", "pk", "agg", "{}", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", " ", "topic", "pk", "agg", "{}", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", " ", "pk", "agg", "{}", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", " ", "agg", "{}", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", " ", "{}", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", " ", "/src", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", "{}", " ", "tp", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", "{}", "/src", " ", "m", NOW, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", "{}", "/src", "tp", "m", null, "PENDING", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", "{}", "/src", "tp", "m", NOW, " ", 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VrpOutboxEvent(
                "evt-1", "evt", "topic", "pk", "agg", "{}", "/src", "tp", "m", NOW, "PENDING", -1, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
