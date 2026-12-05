# TOGAF ADM iteration 1: Phase D (technology NFRs) and Phase G (implementation governance: contract compliance).
# NFRs from business-choreography/opf.md: p95 < 300 ms for synchronous reads; outbox for every state change; OTel attributes agent.id, mandate.id, consent.id.
# mTLS at Kong per OPF4-T01. Contract files cited below are the producer repos' own OpenAPI files (integration-inventory.json).
@mvp @opf @OF-J1
Feature: OPF ADM technology objectives and contract compliance
  As the Open Finance technology architect
  I want non-functional objectives and contract compliance tested in CI
  So that the MVP stays fast, secure and true to its published contracts

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" has authorised payment consent "C-PIS-1" with a limit of 1000.00 AED

  @adm-d @p1 @regression @mvp-v0.2 @UC-OF-01
  Scenario: OPF account reads meet the 300 ms p95 objective
    # API: GET /accounts
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When the "read accounts" operation is called 200 times
    Then the p95 response time is under 300 ms

  @adm-d @p0 @regression @mvp-v0.2 @UC-OF-03
  Scenario: OPF calls without a client certificate are refused
    # mTLS at the Kong gateway (OPF4-T01)
    When a request arrives without a client certificate
    Then the request is unauthenticated

  @adm-d @p1 @regression @mvp-v0.2 @UC-OF-05 @gap
  Scenario: An accepted OPF payment survives a broker outage
    # GAP: inventory scan (5 Dec 09:30) found no outbox in initiation-settlement; NFR requires an outbox for every state change
    Given the "event broker" is unavailable
    When the TPP agent pays 250.00 AED under consent "C-PIS-1" as payment "K-O1"
    Then the request is accepted
    And an event "openfinance.command.payment-execution.v1" is emitted after the "event broker" recovers

  @adm-d @p1 @regression @mvp-v0.2 @UC-OF-05
  Scenario: The OPF payment journey is traceable and leaks no secrets
    When the TPP agent pays 250.00 AED under consent "C-PIS-1" as payment "K-T1"
    Then the trace of the journey carries the attributes "agent.id,consent.id"
    And no secret value appears in logs, events or responses

  @adm-g @p1 @regression @mvp-v0.1
  Scenario Outline: OPF providers conform to their published OpenAPI contracts
    When repository "<repo>" is verified against contract "<contract>"
    Then every documented operation conforms to the contract
    And no undocumented operation is exposed

    @UC-OF-02
    Examples: consent
      | repo                                          | contract                                       |
      | fintechbankx-openfinance-consent-auth-service | api/openapi/consent-authorization-service.yaml |

    @UC-OF-01
    Examples: account information
      | repo                                                    | contract                                         |
      | fintechbankx-openfinance-retail-data-personal-financial | api/openapi/personal-financial-data-service.yaml |

    @UC-OF-05
    Examples: payments
      | repo                                                                     | contract                         |
      | fintechbankx-lendingpayments-payment-orchestration-initiation-settlement | api/openapi/payment-context.yaml |

    @UC-OF-06
    Examples: recurring payments
      | repo                                                                  | contract                                    |
      | fintechbankx-lendingpayments-payment-orchestration-recurring-mandates | api/openapi/recurring-mandates-service.yaml |

  @adm-g @p1 @regression @mvp-v0.2 @UC-OF-02 @gap
  Scenario: The consent service publishes an event contract
    # GAP: no AsyncAPI file in consent-auth-service (integration-inventory.json)
    Then repository "fintechbankx-openfinance-consent-auth-service" publishes an event contract for "evt.of.consent.v1"
