# Repos: COPUR/fintechbankx-openfinance-payee-metadata-payee-verification (api/openapi/confirmation-of-payee-service.yaml)
# Steps v1.1 (STEP-CHANGES-v1.1.md) — MVP-3 OPF-44/OPF-45 live VRP CoP gate in 09_of_j3_cop_pay_journey.feature
@mvp @opf @OF-J3 @UC-OF-14
Feature: Confirmation of Payee before the first payment
  As a payer's agent
  I want the payee name checked against the account
  So that money is not sent to the wrong person

  Background:
    Given the "OPF" acceptance stack is running

  @p1 @regression @mvp-v0.2
  Scenario Outline: Name match result is returned
    # API: POST /confirmation-of-payee/confirmation
    When the TPP agent checks payee "<name>" for IBAN "AE070331234567890123456"
    Then the payee check result is "<result>"

    Examples:
      | name            | result |
      | Fatima Al Zahra | match  |
      | Fatima Alzahra  | close  |
      | John Smith      | no     |
