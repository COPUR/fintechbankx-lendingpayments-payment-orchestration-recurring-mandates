# Repos: COPUR/fintechbankx-openfinance-consent-auth-service (api/openapi/consent-authorization-service.yaml)
#        COPUR/fintechbankx-openfinance-retail-data-personal-financial (api/openapi/personal-financial-data-service.yaml)
#        COPUR/fintechbankx-lendingpayments-payment-orchestration-recurring-mandates
# Events: evt.of.consent.v1
# Kaneo: OPF-43 ([MVP2-OPF] OF-J2-REVOKE), OPF-33
# Steps v1.1 (STEP-CHANGES-v1.1.md): real HTTP + OIDC/DPoP + Postgres + Redis + Kafka
@mvp @mvp2 @OF-J2-REVOKE @opf @UC-OF-01 @UC-OF-02 @UC-OF-03
Feature: Open Finance AIS consent revocation, permission enforcement, and DPoP verification
  As a retail customer using a licensed TPP agent
  I want revoking an AIS consent to halt data access immediately while unusable consents, scope overreach, and invalid DPoP proofs are refused
  So that my Open Finance account data is strictly protected under Al Tareq and FAPI 2.0

  Background:
    Given the "OPF" acceptance stack is running
    And TPP "tpp-agent-1" is registered with role "BDSP" and bound DPoP key
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @p0 @e2e @mvp-v0.2
  Scenario: Customer revokes an authorised AIS consent and stops TPP access immediately
    # API: POST /consents -> POST /consents/{ConsentId}/authorise -> GET /accounts (200) -> PATCH /consents/{ConsentId}/revoke (200) -> GET /accounts (403)
    Given TPP "tpp-agent-1" has requested AIS consent "C-AIS-J2-1" for "ReadAccounts,ReadBalances,ReadTransactions" valid for 90 days
    And customer "cust-001" has authorised AIS consent "C-AIS-J2-1"
    And the TPP agent has read the accounts under AIS consent "C-AIS-J2-1" with valid DPoP
    When customer "cust-001" revokes AIS consent "C-AIS-J2-1" for reason "CustomerRevoked"
    Then AIS consent "C-AIS-J2-1" has status "Revoked" with a populated "revokedAt" timestamp
    And the emitted AIS event "evt.of.consent.v1" for "C-AIS-J2-1" has "status" set to "Revoked"
    And no cached account data remains in Redis for AIS consent "C-AIS-J2-1"
    And a subsequent account read under AIS consent "C-AIS-J2-1" is forbidden with reason "consent-revoked"

  @p0 @regression @mvp-v0.2
  Scenario Outline: Unusable AIS consent is refused on account read
    Given AIS consent "<consent>" is persisted in state "<state>"
    When the TPP agent reads the accounts under AIS consent "<consent>" with valid DPoP
    Then the request is forbidden
    And the refusal reason is "<problem>"

    Examples:
      | consent    | state                 | problem          |
      | C-AIS-J2-2 | Expired               | consent-expired  |
      | C-AIS-J2-3 | Rejected              | consent-rejected |
      | C-AIS-J2-4 | AwaitingAuthorisation | consent-pending  |

  @p0 @regression @mvp-v0.2
  Scenario: Consent permissions limit what AIS data can be read
    # API: GET /accounts/{AccountId}/transactions with ReadAccounts-only consent
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-5" for "ReadAccounts" only
    When the TPP agent reads the transactions of account "ACC-1" under AIS consent "C-AIS-J2-5" with valid DPoP
    Then the request is forbidden
    And the refusal reason is "insufficient-permissions"

  @p0 @regression @mvp-v0.2
  Scenario: DPoP proof key mismatch against access token cnf.jkt is refused
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-6" for "ReadAccounts" only
    When the TPP agent reads the accounts under AIS consent "C-AIS-J2-6" with a DPoP proof signed by an unbound key
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_cnf_jkt_mismatch"

  @p0 @regression @mvp-v0.2
  Scenario Outline: DPoP proof htm or htu mismatch is refused
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-7" for "ReadAccounts" only
    When the TPP agent reads the accounts under AIS consent "C-AIS-J2-7" with a DPoP proof whose "<claim>" claim mismatches
    Then the request is unauthenticated
    And the DPoP failure code is "<error>"

    Examples:
      | claim | error             |
      | htm   | dpop_htm_mismatch |
      | htu   | dpop_htu_mismatch |

  @p0 @regression @mvp-v0.2
  Scenario: Replayed DPoP proof jti is refused
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-8" for "ReadAccounts" only
    And the TPP agent has read the accounts under AIS consent "C-AIS-J2-8" using DPoP jti "JTI-J2-1"
    When the TPP agent reads the accounts under AIS consent "C-AIS-J2-8" replaying DPoP jti "JTI-J2-1"
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_replay_detected"

  @p0 @regression @mvp-v0.2
  Scenario: DPoP proof ath mismatch is refused
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-9" for "ReadAccounts" only
    When the TPP agent reads the accounts under AIS consent "C-AIS-J2-9" with a DPoP proof whose "ath" mismatches the access token
    Then the request is unauthenticated
    And the DPoP failure code is "dpop_ath_mismatch"

  @p0 @regression @mvp-v0.2
  Scenario Outline: Missing DPoP proof or non-DPoP Bearer token is refused
    Given customer "cust-001" has authorised AIS consent "C-AIS-J2-10" for "ReadAccounts" only
    When the TPP agent reads the accounts under AIS consent "C-AIS-J2-10" with "<auth_mode>"
    Then the request is unauthenticated
    And the DPoP failure code is "<error>"

    Examples:
      | auth_mode                            | error                     |
      | missing DPoP proof header            | dpop_missing              |
      | non-DPoP Bearer authorization scheme | dpop_auth_scheme_required |
