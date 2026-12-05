# Repos: COPUR/fintechbankx-lendingpayments-payment-orchestration-initiation-settlement (api/openapi/payment-context.yaml)
#        COPUR/enterprise-loan-management-system (paymentinitiation, RedisBackedPaymentIdempotencyAdapter)
# Topics: openfinance.command.payment-execution.v1 (+ .retry.1m, .retry.15m, .dlt), evt.pay.payment.failed.v1
# Kaneo: OPF-33, ELMS-11 (contract tests consent/payment)
# Steps v1.1 (STEP-CHANGES-v1.1.md): "as payment <ref>" = the Idempotency-Key header
@mvp @opf @UC-OF-05
Feature: Single instant payment with idempotency and saga compensation
  As a customer's AI agent with a payment consent
  I want to pay a known amount once and see its final status
  So that bills are paid exactly once and failures are compensated

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" has authorised payment consent "C-PIS-1" with a limit of 1000.00 AED

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Payment is executed and settled
    # API: POST /api/v1/payments ; GET /api/v1/payments/{paymentId}
    When the TPP agent pays 250.00 AED under consent "C-PIS-1" as payment "K-1"
    Then the request is accepted
    And an event "openfinance.command.payment-execution.v1" is emitted
    And payment "K-1" has status "Settled"

  @p0 @regression @mvp-v0.1
  Scenario: Replayed payment request does not pay twice
    Given the TPP agent has paid 250.00 AED under consent "C-PIS-1" as payment "K-2"
    When the same request is retried
    Then the retry returns the original outcome without a second side effect
    And exactly one event "openfinance.command.payment-execution.v1" is emitted for "K-2"

  @p0 @regression @mvp-v0.2
  Scenario Outline: Payment rules are enforced before execution
    Given consent "C-PIS-1" is in state "<state>"
    When the TPP agent pays <amount> AED under consent "C-PIS-1" as payment "<key>"
    Then the request is <outcome>
    And no event "openfinance.command.payment-execution.v1" is emitted

    Examples:
      | state      | amount  | key | outcome   |
      | Authorised | 1500.00 | K-3 | rejected  |
      | Revoked    | 100.00  | K-4 | forbidden |
      | Expired    | 100.00  | K-5 | forbidden |

  @p0 @e2e @mvp-v0.3
  Scenario: LFI rejection is retried, dead-lettered and compensated
    # Topics: openfinance.command.payment-execution.v1.retry.1m, .retry.15m, .dlt
    Given the LFI rejects every execution attempt
    When the TPP agent pays 250.00 AED under consent "C-PIS-1" as payment "K-6"
    Then the payment command is retried after 1 and after 15 minutes
    And the payment command is dead-lettered
    And an event "evt.pay.payment.failed.v1" is emitted
    And the reserved consent limit is released

  @p1 @regression @mvp-v0.3
  Scenario: Settled payment can be refunded to the payer
    # API: POST /api/v1/payments/{paymentId}/refund
    Given payment "K-1" is in state "Settled"
    When the creditor refunds payment "K-1"
    Then payment "K-1" has status "Refunded"
