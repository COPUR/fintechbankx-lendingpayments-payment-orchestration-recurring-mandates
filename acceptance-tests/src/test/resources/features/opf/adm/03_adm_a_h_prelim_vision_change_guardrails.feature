# TOGAF ADM: Preliminary (principles as guardrails), Phase A (vision and stakeholder concerns), Phase H (change management).
# Principles: bounded journeys per family (the owner t65u), consent checks fail closed (business-choreography/opf.md NFRs).
# Backward compatibility: breaking changes detected with oasdiff (business-architecture-mandate.md, ASP section).
@mvp @opf @OF-J1
Feature: OPF ADM guardrails, vision outcomes and change rules
  As the Open Finance business architect
  I want principles, stakeholder outcomes and change rules tested as scenarios
  So that every MVP increment stays inside the architecture we agreed

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" has authorised consent "C-AIS-1"

  @adm-prelim @p0 @regression @mvp-v0.2 @UC-OF-01
  Scenario: Open Finance journeys stay inside the product family
    When the TPP agent reads the accounts under consent "C-AIS-1"
    Then no call leaves the "OPF" product family

  @adm-prelim @p0 @regression @mvp-v0.2 @UC-OF-01
  Scenario: OPF consent checks fail closed when the consent store is unavailable
    Given the "consent store" is unavailable
    When the TPP agent reads the accounts under consent "C-AIS-1"
    Then no account data is returned

  @adm-a @p1 @e2e @mvp-v0.3 @UC-OF-02 @gap
  Scenario: The customer sees every consent they gave in one place
    # Stakeholder concern: customer control. GAP: OF-02 consent dashboard has no operation in consent-authorization-service.yaml
    Given customer "cust-001" has authorised payment consent "C-PIS-1" with a limit of 1000.00 AED
    When customer "cust-001" opens the consent dashboard
    Then the consent dashboard lists consents "C-AIS-1,C-PIS-1" with their status

  @adm-h @p1 @regression @mvp-v0.2
  Scenario Outline: OPF contract changes stay backward compatible
    Given contract "<contract>" of repository "<repo>" at its last release is the compatibility baseline
    When the candidate contract on the main branch is compared with the baseline
    Then no breaking change is reported

    @UC-OF-02
    Examples: consent
      | repo                                          | contract                                       |
      | fintechbankx-openfinance-consent-auth-service | api/openapi/consent-authorization-service.yaml |

    @UC-OF-05
    Examples: payments
      | repo                                                                     | contract                         |
      | fintechbankx-lendingpayments-payment-orchestration-initiation-settlement | api/openapi/payment-context.yaml |

  @adm-h @p1 @regression @mvp-v0.3 @UC-OF-08 @gap
  Scenario: Defined-schedule collection stays dark until its release toggle is on
    # GAP: no release-toggle mechanism found in the OPF repos; toggle named after the use case id
    Given customer "cust-001" has authorised defined-schedule consent "C-DS-1" with instalments due on "2027-01-05,2027-02-05"
    And the release toggle for use case "UC-OF-08" is off
    When the creditor collects under consent "C-DS-1" on "2027-01-05"
    Then the request is forbidden
