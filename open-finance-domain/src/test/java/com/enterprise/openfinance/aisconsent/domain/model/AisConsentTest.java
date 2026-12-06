package com.enterprise.openfinance.aisconsent.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.enterprise.openfinance.aisconsent.domain.exception.AisConsentForbiddenException;
import com.enterprise.openfinance.aisconsent.domain.exception.AisRuleViolationException;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class AisConsentTest {

    private static final Instant NOW = Instant.parse("2026-12-06T09:00:00Z");
    private static final Instant FUTURE = Instant.parse("2027-01-06T09:00:00Z");
    private static final Instant PAST = Instant.parse("2026-12-05T09:00:00Z");

    @Test
    void enforcesLifecycleTransitionsAndRefusalCodesDeterministically() {
        AisConsent created = new AisConsent(
                "CONSENT-1", "tpp-1", "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS, AisPermission.READ_BALANCES),
                Set.of("ACC-1"),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, FUTURE,
                null, null, null, null, null, 0L
        );
        assertThat(created.belongsToTpp(" tpp-1 ")).isTrue();
        assertThat(created.belongsToTpp("other-tpp")).isFalse();
        assertThat(created.belongsToTpp(null)).isFalse();
        assertThat(created.effectiveStatus(NOW)).isEqualTo(AisConsentStatus.AWAITING_AUTHORISATION);

        assertThatThrownBy(() -> created.ensureUsableForRead(AisPermission.READ_ACCOUNTS, null, NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-pending");

        AisConsent authorised = created.authorise(Set.of("ACC-1"), NOW);
        assertThat(authorised.status()).isEqualTo(AisConsentStatus.AUTHORISED);
        assertThat(authorised.status().isUsable()).isTrue();
        assertThat(authorised.authorise(Set.of("ACC-1"), NOW)).isSameAs(authorised);
        authorised.ensureUsableForRead(AisPermission.READ_ACCOUNTS, "ACC-1", NOW);

        assertThatThrownBy(() -> authorised.ensureUsableForRead(AisPermission.READ_TRANSACTIONS, "ACC-1", NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("insufficient-permissions");

        assertThatThrownBy(() -> authorised.ensureUsableForRead(AisPermission.READ_ACCOUNTS, "ACC-OTHER", NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("insufficient-permissions");

        assertThat(authorised.effectiveStatus(FUTURE)).isEqualTo(AisConsentStatus.EXPIRED);
        assertThatThrownBy(() -> authorised.ensureUsableForRead(AisPermission.READ_ACCOUNTS, "ACC-1", FUTURE))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-expired");

        AisConsent revoked = authorised.revoke("CustomerRevoked", NOW);
        assertThat(revoked.status()).isEqualTo(AisConsentStatus.REVOKED);
        assertThat(revoked.status().isTerminal()).isTrue();
        assertThat(revoked.revoke("again", NOW)).isSameAs(revoked);
        assertThatThrownBy(() -> revoked.ensureUsableForRead(AisPermission.READ_ACCOUNTS, "ACC-1", NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-revoked");
        assertThatThrownBy(() -> revoked.authorise(Set.of("ACC-1"), NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-revoked");
    }

    @Test
    void validatesRejectAndTerminalGuardsAndPermissions() {
        AisConsent pending = new AisConsent(
                "CONSENT-2", "tpp-1", "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, FUTURE,
                null, null, null, null, null, 0L
        );
        AisConsent rejected = pending.reject("", NOW);
        assertThat(rejected.status()).isEqualTo(AisConsentStatus.REJECTED);
        assertThat(rejected.rejectionReason()).isEqualTo("CustomerRejected");
        assertThat(rejected.reject("other", NOW)).isSameAs(rejected);
        assertThatThrownBy(() -> rejected.ensureUsableForRead(AisPermission.READ_ACCOUNTS, null, NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-rejected");
        assertThatThrownBy(() -> rejected.authorise(Set.of(), NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-rejected");

        AisConsent expired = new AisConsent(
                "CONSENT-3", "tpp-1", "cust-001",
                Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.EXPIRED, PAST.minusSeconds(60), PAST,
                null, null, null, null, null, 0L
        );
        assertThatThrownBy(() -> expired.authorise(Set.of(), NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-expired");
        assertThatThrownBy(() -> expired.reject("late", NOW))
                .isInstanceOf(AisConsentForbiddenException.class)
                .extracting("errorCode").isEqualTo("consent-expired");

        AisConsent authorised = pending.authorise(null, NOW);
        assertThatThrownBy(() -> authorised.reject("bad", NOW))
                .isInstanceOf(AisRuleViolationException.class);
        assertThat(authorised.revoke(null, NOW).revocationReason()).isEqualTo("CustomerRevoked");

        assertThat(AisPermission.fromApiValue("readbalances")).isEqualTo(AisPermission.READ_BALANCES);
        assertThat(AisPermission.fromApiValue("READ_TRANSACTIONS")).isEqualTo(AisPermission.READ_TRANSACTIONS);
        assertThatThrownBy(() -> AisPermission.fromApiValue(" "))
                .isInstanceOf(AisRuleViolationException.class);
        assertThatThrownBy(() -> AisPermission.fromApiValue("Unknown"))
                .isInstanceOf(AisRuleViolationException.class);
        assertThatThrownBy(() -> new AisConsent(
                " ", "tpp", "psu", Set.of(AisPermission.READ_ACCOUNTS), Set.of(),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, FUTURE, null, null, null, null, null, 0L))
                .isInstanceOf(AisRuleViolationException.class);
        assertThatThrownBy(() -> new AisConsent(
                "c1", "tpp", "psu", Set.of(), Set.of(),
                AisConsentStatus.AWAITING_AUTHORISATION, NOW, FUTURE, null, null, null, null, null, 0L))
                .isInstanceOf(AisRuleViolationException.class);
        assertThat(AisSettings.defaults().revocationFenceTtl()).isPositive();
    }
}
