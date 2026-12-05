# Repos: COPUR/fintechbankx-openfinance-retail-data-personal-financial (api/openapi/personal-financial-data-service.yaml)
# Cache: RedisAisCacheAdapter (consent-scoped TTL)
# Steps v1.1 (STEP-CHANGES-v1.1.md)
@mvp @opf @OF-J1 @UC-OF-01
Feature: Aggregated account information under consent
  As a customer's AI agent
  I want to read accounts, balances and transactions under an authorised consent
  So that the customer sees one aggregated financial view

  Background:
    Given the "OPF" acceptance stack is running
    And customer "cust-001" has authorised consent "C-AIS-1"

  @p0 @e2e @smoke @mvp-v0.1
  Scenario: Agent reads accounts, balances and transactions
    # API: GET /accounts ; GET /accounts/{AccountId}/balances ; GET /accounts/{AccountId}/transactions
    Given the TPP agent has read the accounts under consent "C-AIS-1"
    When the TPP agent reads the balance of account "ACC-1" under consent "C-AIS-1"
    Then the account list includes account "ACC-1"
    And the available balance of account "ACC-1" is reported in "AED"

  @p0 @regression @mvp-v0.2
  Scenario: Permissions limit what can be read
    Given customer "cust-001" has authorised consent "C-AIS-6" for "ReadAccounts" only
    When the TPP agent reads the transactions of account "ACC-1" under consent "C-AIS-6"
    Then the request is forbidden

  @p1 @regression @mvp-v0.3
  Scenario: Revocation evicts cached account data
    # Cache: RedisAisCacheAdapter key per consent
    Given the TPP agent has read the accounts under consent "C-AIS-1"
    When customer "cust-001" revokes consent "C-AIS-1"
    Then no cached account data remains for consent "C-AIS-1"
