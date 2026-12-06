package com.enterprise.openfinance.recurringpayments.domain.command;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthoriseVrpConsentCommandTest {

    @Test
    void shouldNormalizeAndValidateFields() {
        AuthoriseVrpConsentCommand cmd = new AuthoriseVrpConsentCommand(
                " CONS-1 ",
                " TPP-1 ",
                " PSU-1 ",
                " SCA-1 ",
                " ix-1 "
        );

        assertThat(cmd.consentId()).isEqualTo("CONS-1");
        assertThat(cmd.tppId()).isEqualTo("TPP-1");
        assertThat(cmd.psuId()).isEqualTo("PSU-1");
        assertThat(cmd.scaAuthReference()).isEqualTo("SCA-1");
        assertThat(cmd.interactionId()).isEqualTo("ix-1");
    }

    @Test
    void shouldRejectBlankFields() {
        assertThatThrownBy(() -> new AuthoriseVrpConsentCommand(" ", "TPP", "PSU", "SCA", "ix"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthoriseVrpConsentCommand("CONS", " ", "PSU", "SCA", "ix"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthoriseVrpConsentCommand("CONS", "TPP", " ", "SCA", "ix"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthoriseVrpConsentCommand("CONS", "TPP", "PSU", " ", "ix"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AuthoriseVrpConsentCommand("CONS", "TPP", "PSU", "SCA", " "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
