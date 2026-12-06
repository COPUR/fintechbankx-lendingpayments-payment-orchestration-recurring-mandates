# Repos: COPUR/fintechbankx-openfinance-consent-auth-service (api/openapi/consent-authorization-service.yaml)
# Events: evt.of.consent.v1 (declared in recurring-mandates asyncapi; consent-auth-service AsyncAPI tracked in adm/02_adm_d_g_technology_and_governance.feature)
# Kaneo: OPF-33 (epic), OPF-34 (mandate), OPF-31 (conformance harness), OPF-43 (MVP-2 OF-J2-REVOKE)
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

  @p0 @regression @mvp-v0.2
  Scenario: DPoP proof signature is verified against access token cnf.jkt
    # RFC 9449: DPoP JWK thumbprint must match access token cnf.jkt
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When the TPP agent reads the accounts under consent "C-AIS-1" with a DPoP proof signed by an unbound key
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_cnf_jkt_mismatch"

  @p0 @regression @mvp-v0.2
  Scenario Outline: DPoP proof with mismatched htm or htu is refused
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When the TPP agent reads the accounts under consent "C-AIS-1" with a DPoP proof whose "<claim>" claim mismatches
    Then the request is unauthenticated
    And the DPoP failure code is "<error>"

    Examples:
      | claim | error             |
      | htm   | dpop_htm_mismatch |
      | htu   | dpop_htu_mismatch |

  @p0 @regression @mvp-v0.2
  Scenario: Replayed DPoP proof jti is refused
    Given customer "cust-001" has authorised consent "C-AIS-1"
    And the TPP agent has read the accounts under consent "C-AIS-1" using DPoP jti "JTI-AIS-1"
    When the TPP agent reads the accounts under consent "C-AIS-1" replaying DPoP jti "JTI-AIS-1"
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_replay_detected"

  @p0 @regression @mvp-v0.2
  Scenario: DPoP proof with mismatched ath token hash is refused
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When the TPP agent reads the accounts under consent "C-AIS-1" with a DPoP proof whose "ath" mismatches the access token
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_ath_mismatch"

  @p0 @regression @mvp-v0.2
  Scenario Outline: Missing DPoP proof or non-DPoP Bearer token is refused
    Given customer "cust-001" has authorised consent "C-AIS-1"
    When the TPP agent reads the accounts under consent "C-AIS-1" with "<auth_mode>"
    Then the request is unauthenticated
    And the DPoP failure code is "<error>"

    Examples:
      | auth_mode                            | error                     |
      | missing DPoP proof header            | dpop_missing              |
      | non-DPoP Bearer authorization scheme | dpop_auth_scheme_required |
