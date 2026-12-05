# TOGAF ADM iteration 1 (v0.1/v0.2 transition architectures): Phase B (business rules, roles, events) and Phase C (data and application).
# Repos: COPUR/fintechbankx-openfinance-consent-auth-service (api/openapi/consent-authorization-service.yaml)
#        COPUR/fintechbankx-openfinance-retail-data-personal-financial (api/openapi/personal-financial-data-service.yaml)
#        COPUR/fintechbankx-lendingpayments-payment-orchestration-initiation-settlement (api/openapi/payment-context.yaml)
# Topics: evt.of.consent.v1, openfinance.command.payment-execution.v1. CloudEvents headers per business-choreography/opf.md (ce_id, ce_type, traceparent).
@mvp @opf @OF-J1
Feature: OPF ADM layer rules for consent, data access and payments
  As the Open Finance product owner
  I want the business rules and data and application contracts behind the MVP journeys tested
  So that the MVP is shippable without hidden rule or data breaches

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @adm-b @p0 @regression @mvp-v0.2 @UC-OF-05
  Scenario: A TPP with only the data-sharing role cannot initiate a payment
    # Trust-framework role rule (BDSP = data only); API: POST /api/v1/payments
    Given TPP "tpp-agent-1" is registered with role "BDSP"
    And customer "cust-001" has authorised payment consent "C-PIS-9" with a limit of 1000.00 AED
    When the TPP agent pays 100.00 AED under consent "C-PIS-9" as payment "K-R1"
    Then the request is forbidden
    And no event "openfinance.command.payment-execution.v1" is emitted

  @adm-b @p0 @regression @mvp-v0.2 @UC-OF-02
  Scenario: Consent expires at the end of its validity period
    # Verify: the expiry transition publishes evt.of.consent.v1 (no AsyncAPI on consent-auth-service yet)
    Given customer "cust-001" has authorised consent "C-AIS-7"
    And the validity period of consent "C-AIS-7" has ended
    When the TPP agent reads the accounts under consent "C-AIS-7"
    Then the request is forbidden
    And consent "C-AIS-7" has status "Expired"
    And the emitted event "evt.of.consent.v1" has "status" set to "Expired"

  @adm-c @p0 @regression @mvp-v0.2 @UC-OF-01
  Scenario: Data access is scoped to the accounts the consent covers
    # API: GET /accounts/{AccountId}/transactions
    Given customer "cust-001" has authorised consent "C-AIS-8" covering only account "ACC-1"
    When the TPP agent reads the transactions of account "ACC-2" under consent "C-AIS-8"
    Then the request is forbidden

  @adm-c @p1 @regression @mvp-v0.2 @UC-OF-05
  Scenario: Payer identity is masked in OPF logs and events
    Given customer "cust-001" has authorised payment consent "C-PIS-1" with a limit of 1000.00 AED
    When the TPP agent pays 250.00 AED under consent "C-PIS-1" as payment "K-M1"
    Then personal data "IBAN,account holder name" is masked in logs and events

  @adm-c @p0 @regression @mvp-v0.2 @UC-OF-02 @gap
  Scenario: Consent events use the CloudEvents envelope
    # GAP: consent-auth-service publishes no AsyncAPI contract for evt.of.consent.v1
    Given the TPP agent has requested consent "C-AIS-1" for "ReadAccounts" valid for 90 days
    When customer "cust-001" authorises consent "C-AIS-1"
    Then every emitted event carries the CloudEvents attributes "ce_id,ce_type,traceparent"
