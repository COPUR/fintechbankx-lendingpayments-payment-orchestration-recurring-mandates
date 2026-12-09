# Repos: COPUR/fintechbankx-lendingpayments-payment-orchestration-recurring-mandates
#   api/openapi/recurring-mandates-service.yaml (POST /payment-consents, POST /payments)
#   api/openapi/defined-schedule-consents-v1.yaml (OF-08, merged OPF-28 #15 @93ef3492)
# Topics: evt.pay.mandate.v1, evt.pay.payment.v1, evt.pay.payment.failed.v1, evt.of.consent.v1
# Kaneo: OPF-33, OPF-34, OPF-32 (productionise InMemoryVrpIdempotencyAdapter), OPF-44, OPF-45 (09_of_j3_cop_pay_journey.feature), OPF-36, OPF-46/OPF-47 (10_of_j4_dash_ui.feature)
# Steps v1.1 (STEP-CHANGES-v1.1.md)
@mvp @opf @OF-J2 @UC-OF-06 @UC-OF-07
Feature: Bills and top-ups under a variable recurring payment consent
  As a customer's AI agent
  I want to pay recurring bills inside per-payment and per-period caps
  So that routine payments need no re-authorisation but never exceed what I allowed

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" has authorised VRP consent "C-VRP-1" with a per-payment cap of 300.00 AED and a monthly cap of 1000.00 AED

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Payment within the caps executes without re-authorisation
    # API: POST /payments
    When the TPP agent pays 200.00 AED under consent "C-VRP-1" as payment "V-1"
    Then the request is accepted
    And an event "evt.pay.payment.v1" is emitted

  @p0 @regression @mvp-v0.2
  Scenario Outline: Caps are enforced server-side
    Given payments totalling <already> AED have been made under consent "C-VRP-1" this month
    When the TPP agent pays <amount> AED under consent "C-VRP-1" as payment "<key>"
    Then the request is <outcome>

    Examples:
      | already | amount | key | outcome  |
      | 0.00    | 350.00 | V-2 | rejected |
      | 900.00  | 200.00 | V-3 | rejected |
      | 700.00  | 300.00 | V-4 | accepted |

  @p0 @regression @mvp-v0.2
  Scenario: Revoked VRP consent blocks further payments
    Given consent "C-VRP-1" is in state "Revoked"
    When the TPP agent pays 50.00 AED under consent "C-VRP-1" as payment "V-5"
    Then the request is forbidden
    And no event "evt.pay.payment.v1" is emitted

  @p1 @e2e @mvp-v0.3 @UC-OF-08
  Scenario: Defined-schedule consent collects only on the agreed dates
    # API: POST /defined-schedule-consents ; POST /defined-schedule-consents/{consentId}/payments
    Given customer "cust-001" has authorised defined-schedule consent "C-DS-1" with instalments due on "2027-01-05,2027-02-05"
    When the creditor collects under consent "C-DS-1" on "2027-01-20"
    Then the request is rejected
