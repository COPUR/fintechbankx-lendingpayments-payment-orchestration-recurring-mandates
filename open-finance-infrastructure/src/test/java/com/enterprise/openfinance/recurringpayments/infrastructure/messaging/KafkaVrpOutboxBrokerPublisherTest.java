package com.enterprise.openfinance.recurringpayments.infrastructure.messaging;

import com.enterprise.openfinance.recurringpayments.domain.model.VrpOutboxEvent;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;

@Tag("unit")
class KafkaVrpOutboxBrokerPublisherTest {

    @Test
    @SuppressWarnings("unchecked")
    void shouldPublishCloudEventsHeadersAndAwaitAck() {
        ObjectProvider<KafkaTemplate<String, String>> provider = Mockito.mock(ObjectProvider.class);
        KafkaTemplate<String, String> template = Mockito.mock(KafkaTemplate.class);
        Mockito.when(provider.getIfAvailable()).thenReturn(template);
        Mockito.when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        KafkaVrpOutboxBrokerPublisher publisher = new KafkaVrpOutboxBrokerPublisher(provider, 5000);
        VrpOutboxEvent event = new VrpOutboxEvent(
                "evt-1",
                "evt.pay.payment.v1",
                "evt.pay.payment.v1",
                "CONS-1",
                "PAY-1",
                "{\"ok\":true}",
                "/open-finance/vrp-consents",
                "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
                "CONS-1",
                Instant.parse("2026-12-05T10:00:00Z"),
                "PENDING",
                0,
                null
        );

        publisher.publishAndAwaitAck(event);

        ProducerRecord<String, String> record = KafkaVrpOutboxBrokerPublisher.toProducerRecord(event);
        assertThat(record.topic()).isEqualTo("evt.pay.payment.v1");
        assertThat(record.key()).isEqualTo("CONS-1");
        assertThat(new String(record.headers().lastHeader("ce_id").value(), StandardCharsets.UTF_8)).isEqualTo("evt-1");
        assertThat(new String(record.headers().lastHeader("ce_type").value(), StandardCharsets.UTF_8)).isEqualTo("evt.pay.payment.v1");
        assertThat(new String(record.headers().lastHeader("ce_specversion").value(), StandardCharsets.UTF_8)).isEqualTo("1.0");
        assertThat(new String(record.headers().lastHeader("ce_source").value(), StandardCharsets.UTF_8)).isEqualTo("/open-finance/vrp-consents");
        assertThat(new String(record.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8))
                .isEqualTo("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
        assertThat(new String(record.headers().lastHeader("mandateid").value(), StandardCharsets.UTF_8)).isEqualTo("CONS-1");

        CompletableFuture failedFuture = CompletableFuture.failedFuture(new RuntimeException("broker error"));
        Mockito.when(template.send(any(ProducerRecord.class))).thenReturn(failedFuture);
        assertThatThrownBy(() -> publisher.publishAndAwaitAck(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Kafka broker ACK failed");

        ObjectProvider<KafkaTemplate<String, String>> emptyProvider = Mockito.mock(ObjectProvider.class);
        KafkaVrpOutboxBrokerPublisher unconfigured = new KafkaVrpOutboxBrokerPublisher(emptyProvider, 1000);
        assertThatThrownBy(() -> unconfigured.publishAndAwaitAck(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KafkaTemplate bean is not configured");
    }
}
