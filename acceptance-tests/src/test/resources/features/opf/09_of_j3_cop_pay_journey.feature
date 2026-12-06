# Repos: COPUR/fintechbankx-lendingpayments-payment-orchestration-recurring-mandates (:18400 API, :18401 OIDC/DPoP issuer; CoP port + defined-schedule consents)
#        COPUR/fintechbankx-openfinance-payee-metadata-payee-verification (api/openapi/confirmation-of-payee-service.yaml; may be a dry-run adapter behind a typed port)
# MVP-3 OF-J3-COP-PAY (v0.3, "Split A" of orders/mvp3-OPF-draft.md): API-only through the real OIDC + DPoP path; browser UI (OPF-36) moves to MVP-4
# Events: evt.pay.payment.v1, evt.of.consent.v1
# Builds on (must stay green): @mvp OF-J1 (19/19) and @mvp2 OF-J2-REVOKE (8/8 live + 12/12 Gherkin, 7/7 DPoP matrix)
# Kaneo: OPF-31, OPF-28 (defined-schedule, merged #15), OPF-37, epic [MVP3-OPF]
# LOCKED by the Engineering Lead (chmod 444 + orders/mvp3-OPF.eval.sha256). Never edit; any diff = instant revert.
@mvp @mvp3 @OF-J3-COP-PAY @opf @UC-OF-08 @UC-OF-14
Feature: Payee-verified payment and defined-schedule collection guard
  As a retail customer using a licensed TPP agent
  I want payments to go only to payees whose name matches and instalments collected only on the agreed dates
  So that money is never sent to the wrong person or at the wrong time

  Background:
    Given the "OPF" acceptance stack is running
    And TPP "tpp-agent-1" is registered with role "PISP" and bound DPoP key
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @p0 @e2e @mvp-v0.3
  Scenario Outline: Confirmation of Payee gates payment execution
    Given customer "cust-001" has authorised VRP consent "C-VRP-J3-2" with per-payment cap 500.00 AED and monthly cap 1000.00 AED
    When the TPP agent pays 200.00 AED to "<payee_name>" at IBAN "AE070331234567890123456" under consent "C-VRP-J3-2" with valid DPoP and human confirmation "<hitl_action>"
    Then the payee check result is "<cop_result>"
    And the payment outcome is "<outcome>" with status <http_status>
    And payment event "evt.pay.payment.v1" is "<event_emitted>"

    Examples:
      | payee_name      | hitl_action | cop_result | outcome   | http_status | event_emitted |
      | Fatima Al Zahra | not-needed  | match      | accepted  | 201         | emitted       |
      | Fatima Alzahra  | confirm     | close      | accepted  | 201         | emitted       |
      | Fatima Alzahra  | cancel      | close      | cancelled | 409         | not emitted   |
      | John Smith      | not-needed  | no         | refused   | 422         | not emitted   |

  @p0 @e2e @mvp-v0.3
  Scenario Outline: Defined-schedule consent allows collection only on agreed instalment dates
    Given customer "cust-001" has authorised defined-schedule consent "C-DS-J3-1" with instalments due on "2027-01-05,2027-02-05" for 250.00 AED
    When the creditor collects 250.00 AED under defined-schedule consent "C-DS-J3-1" on "<collection_date>" with valid DPoP
    Then the collection outcome is "<outcome>" with status <http_status>

    Examples:
      | collection_date | outcome  | http_status |
      | 2027-01-05      | accepted | 201         |
      | 2027-01-20      | rejected | 422         |

  @p0 @regression @mvp-v0.3
  Scenario: A defined-schedule instalment cannot be collected twice
    Given customer "cust-001" has authorised defined-schedule consent "C-DS-J3-2" with instalments due on "2027-01-05" for 250.00 AED
    And the creditor has collected 250.00 AED under "C-DS-J3-2" on "2027-01-05" with valid DPoP
    When the creditor collects 250.00 AED under defined-schedule consent "C-DS-J3-2" on "2027-01-05" with valid DPoP again
    Then the collection outcome is "rejected" with status 409

  @p0 @regression @mvp-v0.3
  Scenario: Al Tareq OF-J3 conformance passes against the live payee check and payment
    When the Al Tareq conformance harness runs OF-J3 Confirmation of Payee and payment against the live SUT
    Then the Al Tareq conformance check for "OF-J3" passes with FAPI headers, DPoP proofs, and CloudEvents
    And mismatched payee verification refuses unverified execution with 422
