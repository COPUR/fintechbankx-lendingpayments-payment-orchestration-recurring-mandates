package com.enterprise.openfinance.aisconsent.infrastructure.messaging;

import com.enterprise.openfinance.aisconsent.domain.model.AisOutboxEvent;
import com.enterprise.openfinance.aisconsent.domain.port.out.AisBrokerPublisherPort;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaAisOutboxBrokerPublisher implements AisBrokerPublisherPort {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final long ackTimeoutMs;

    public KafkaAisOutboxBrokerPublisher(
            ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider,
            @Value("${openfinance.ais.kafka.ack-timeout-ms:5000}") long ackTimeoutMs
    ) {
        this.kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
        this.ackTimeoutMs = ackTimeoutMs;
    }

    @Override
    public void publishAndAwaitAck(AisOutboxEvent event) {
        if (kafkaTemplate == null) {
            throw new IllegalStateException("KafkaTemplate bean is not configured for AIS outbox broker publishing");
        }
        ProducerRecord<String, String> record = toProducerRecord(event);
        try {
            kafkaTemplate.send(record).get(ackTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while awaiting Kafka broker ACK", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Kafka broker ACK failed for event " + event.eventId(), ex);
        }
    }

    public static ProducerRecord<String, String> toProducerRecord(AisOutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                event.topic(),
                null,
                event.occurredAt().toEpochMilli(),
                event.partitionKey(),
                event.payloadJson()
        );
        addHeader(record, "ce_id", event.eventId());
        addHeader(record, "ce_type", event.topic());
        addHeader(record, "ce_specversion", "1.0");
        addHeader(record, "ce_source", event.ceSource());
        addHeader(record, "ce_time", event.occurredAt().toString());
        addHeader(record, "traceparent", event.traceparent());
        if (event.mandateId() != null && !event.mandateId().isBlank()) {
            addHeader(record, "mandateid", event.mandateId());
        }
        return record;
    }

    private static void addHeader(ProducerRecord<String, String> record, String key, String value) {
        record.headers().add(new RecordHeader(key, value.getBytes(StandardCharsets.UTF_8)));
    }
}
