package com.enterprise.openfinance.recurringpayments.infrastructure.persistence;

import com.enterprise.openfinance.recurringpayments.infrastructure.config.RecurringPaymentsPolicyProperties;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.entity.VrpOutboxEntity;
import com.enterprise.openfinance.recurringpayments.infrastructure.persistence.repository.VrpOutboxJpaRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class VrpInfrastructureSupportTest {

    @Test
    void shouldWrapSerializationErrorsAndMarkDeadLetterAfterFiveFailures() throws Exception {
        ObjectMapper brokenMapper = Mockito.mock(ObjectMapper.class);
        Mockito.when(brokenMapper.writeValueAsString(Mockito.any()))
                .thenThrow(new JsonProcessingException("boom") {
                });

        JacksonVrpPayloadSerializer serializer = new JacksonVrpPayloadSerializer(brokenMapper);
        assertThatThrownBy(() -> serializer.toJson("payload"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unable to serialize VRP payload");

        VrpOutboxJpaRepository outboxRepo = Mockito.mock(VrpOutboxJpaRepository.class);
        VrpOutboxEntity entity = new VrpOutboxEntity();
        entity.setEventId("evt-dlq");
        entity.setStatus("PENDING");
        entity.setRetryCount(4);
        Mockito.when(outboxRepo.findById("evt-dlq")).thenReturn(Optional.of(entity));

        JpaVrpOutboxAdapter outboxAdapter = new JpaVrpOutboxAdapter(outboxRepo);
        outboxAdapter.markFailed("evt-dlq", "x".repeat(600));

        assertThat(entity.getRetryCount()).isEqualTo(5);
        assertThat(entity.getStatus()).isEqualTo("DEAD_LETTER");
        assertThat(entity.getLastError()).hasSize(500);
        Mockito.verify(outboxRepo).saveAndFlush(entity);

        RecurringPaymentsPolicyProperties props = new RecurringPaymentsPolicyProperties();
        props.setLockTtl(Duration.ofSeconds(15));
        props.setLockAcquireTimeout(Duration.ofSeconds(4));
        props.setLockRetryDelay(Duration.ofMillis(25));
        assertThat(props.getLockTtl()).isEqualTo(Duration.ofSeconds(15));
        assertThat(props.getLockAcquireTimeout()).isEqualTo(Duration.ofSeconds(4));
        assertThat(props.getLockRetryDelay()).isEqualTo(Duration.ofMillis(25));
    }
}
