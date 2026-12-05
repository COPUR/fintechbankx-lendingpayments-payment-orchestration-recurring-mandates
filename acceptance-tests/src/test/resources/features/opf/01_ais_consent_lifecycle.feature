# Repos: COPUR/fintechbankx-openfinance-consent-auth-service (api/openapi/consent-authorization-service.yaml)
# Events: evt.of.consent.v1 (declared in recurring-mandates asyncapi; consent-auth-service has no AsyncAPI yet -> GAP)
# Kaneo: OPF-33 (epic), OPF-34 (mandate), OPF-31 (conformance harness)
# Steps v1.1 (STEP-CHANGES-v1.1.md): outcomes map to HTTP in step code (accepted=2xx, unauthenticated=401, declined=402, forbidden=403, "rejected as a conflict"=409, rejected=422)
@mvp @opf @OF-J1 @UC-OF-02 @UC-OF-03
Feature: Open Finance consent lifecycle on Al Tareq
  As a customer using a licensed TPP agent
  I want to grant, inspect and revoke data-sharing consent at my bank
  So that my data is only shared while I explicitly allow it

  Background:
    # Stack: Testcontainers (Postgres, Kafka, Redis, Keycloak) for the OPF family
    Given the "OPF" acceptance stack is running
    And TPP "tpp-agent-1" is registered with role "BDSP"
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Customer authorises an account-information consent
    # API: POST /consents ; POST /consents/{ConsentId}/authorize ; GET /consents/{ConsentId}
    Given the TPP agent has requested consent "C-AIS-1" for "ReadAccounts,ReadBalances,ReadTransactions" valid for 90 days
    When customer "cust-001" authorises consent "C-AIS-1"
    Then consent "C-AIS-1" has status "Authorised"
    And an event "evt.of.consent.v1" is emitted
    And the emitted event "evt.of.consent.v1" has "status" set to "Authorised"

  @p0 @e2e @mvp-v0.2
  Scenario: Revoked consent stops data access immediately
    # API: PATCH /consents/{ConsentId}/revoke
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When customer "cust-001" revokes consent "C-AIS-1"
    Then consent "C-AIS-1" has status "Revoked"
    And the emitted event "evt.of.consent.v1" has "status" set to "Revoked"
    And data access under consent "C-AIS-1" is forbidden

  @p0 @regression @mvp-v0.2
  Scenario Outline: Consent that is not usable is refused
    Given consent "<consent>" is in state "<state>"
    When the TPP agent reads the accounts under consent "<consent>"
    Then the request is forbidden
    And the refusal reason is "<problem>"

    Examples:
      | consent | state        | problem          |
      | C-AIS-2 | Expired      | consent-expired  |
      | C-AIS-3 | Rejected     | consent-rejected |
      | C-AIS-4 | AwaitingAuth | consent-pending  |

  @p1 @regression @mvp-v0.3
  Scenario: Consent request is idempotent on retry
    # Idempotency-Key = consent reference ("C-AIS-5")
    Given the TPP agent has requested consent "C-AIS-5" for "ReadAccounts" valid for 30 days
    When the same request is retried
    Then the retry returns the original outcome without a second side effect

  @p1 @regression @mvp-v0.3
  Scenario: Tokens must be sender-constrained under FAPI 2.0
    # GAP: DPoP not yet enforced (ELMS ST-004..006); mTLS at Kong per OPF4-T01
    When the TPP agent presents an access token that is not sender-constrained
    Then the request is unauthenticated
