# OPF MVP happy-path + guardrails journey (OPF-37)
# TPP creates VRP consent -> customer authorises (SCA) -> payment within caps -> status visible (API with auth).
@mvp @opf @OF-J2 @UC-OF-06
Feature: OPF MVP VRP consent, customer SCA, payment within caps, and status visibility
  As a licensed Open Finance TPP and retail PSU
  I want VRP consent creation, customer SCA authorisation, capped payment execution, and status lookup verified end-to-end
  So that no payment executes without customer SCA and mandate caps are enforced with full auditability

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: TPP creates VRP consent, customer completes SCA, payment executes within caps, and status is visible
    When TPP "TPP-MVP-1" creates an SCA-required VRP consent "C-MVP-1" with limit 1000.00 AED
    And customer "cust-001" completes SCA authorisation for VRP consent "C-MVP-1"
    And TPP "TPP-MVP-1" initiates payment "P-MVP-1" of 200.00 AED under VRP consent "C-MVP-1"
    Then payment "P-MVP-1" is accepted, replayable idempotently, and visible via GET status API as "Accepted" with 200.00 AED
    And VRP journey CloudEvents for consent "C-MVP-1" are published to Kafka

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Pre-SCA payment is blocked while VRP consent awaits customer authorisation
    When TPP "TPP-MVP-2" creates an SCA-required VRP consent "C-MVP-PRE" with limit 500.00 AED
    Then VRP consent "C-MVP-PRE" is in status "AwaitingAuthorisation" and pre-SCA payment is blocked with 403

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Unauthenticated VRP consent request is rejected with 401
    When an unauthenticated client posts a VRP consent request
    Then the unauthenticated VRP request is rejected with 401

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Over-cap VRP payment is rejected with 400
    Given TPP "TPP-MVP-3" has an SCA-authorised VRP consent "C-MVP-CAP" with limit 500.00 AED
    When TPP "TPP-MVP-3" attempts payment "P-MVP-OVER" of 600.00 AED under VRP consent "C-MVP-CAP"
    Then the over-cap VRP payment is rejected with 400

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Revoked VRP consent blocks further payments with 403
    Given TPP "TPP-MVP-4" has an SCA-authorised VRP consent "C-MVP-REV" with limit 500.00 AED
    When TPP "TPP-MVP-4" revokes VRP consent "C-MVP-REV" for reason "CustomerRevoked"
    Then VRP consent "C-MVP-REV" is in status "Revoked" and subsequent payment is blocked with 403
