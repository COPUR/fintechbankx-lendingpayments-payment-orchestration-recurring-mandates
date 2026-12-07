# Al Tareq conformance & buddy-testing journey suite (OPF-31 + OPF-37 + OPF-45 + OPF-47)
# Covers Open Finance agent journeys OF-J1..J5 against live SUT (OF-J2, OF-J3) and Al Tareq buddy stubs (OF-J1, OF-J4 insurance @UC-OF-15, OF-J5). Customer Dashboard UI journey is OPF-47 OF-J4-DASH-UI in 10_of_j4_dash_ui.feature.
@mvp @opf
Feature: Al Tareq Open Finance OF-J1..J5 conformance journey suite
  As an Open Finance licensed TPP agent
  I want all five Open Finance journeys validated end-to-end through the Al Tareq conformance harness
  So that consent, AIS, VRP/PIS, cap limits, HITL checks, and revocation conform before release

  Background:
    Given the "OPF" acceptance stack is running
    And the Al Tareq conformance harness is active for profile "v2.1"

  @p0 @e2e @smoke @mvp-v0.1 @OF-J1 @UC-OF-02
  Scenario: OF-J1 agent onboarding, AIS data aggregation, and instant consent revocation
    Given TPP "tpp-agent-1" is registered with role "BDSP"
    And customer "cust-001" holds accounts at LFI "lfi-demo"
    When the Al Tareq harness runs OF-J1 AIS consent lifecycle and account aggregation for "cust-001"
    Then the Al Tareq conformance check for "OF-J1" passes with FAPI headers and CloudEvents
    And revocation of consent "OF-J1-AIS" blocks subsequent account access with 403

  @p0 @e2e @smoke @mvp-v0.1 @OF-J2 @UC-OF-06
  Scenario: OF-J2 recurring bills under VRP consent with caps and mandate revocation
    Given customer "cust-001" has authorised VRP consent "C-VRP-J2" with a per-payment cap of 300.00 AED and a monthly cap of 1000.00 AED
    When the Al Tareq harness runs OF-J2 recurring payment "V-J2-1" of 200.00 AED and revokes consent "C-VRP-J2"
    Then the Al Tareq conformance check for "OF-J2" passes with FAPI headers and CloudEvents
    And the OF-J2 cap-breach check for "C-VRP-J2" was refused with 400
    And subsequent VRP payment after revocation of "C-VRP-J2" is refused

  @p0 @e2e @smoke @mvp-v0.1 @OF-J3 @UC-OF-14
  Scenario: OF-J3 corporate payroll batch with Confirmation of Payee and supplier payment
    When the Al Tareq harness runs OF-J3 Confirmation of Payee for "Fatima Al Zahra" and supplier batch payment of 500.00 AED
    Then the Al Tareq conformance check for "OF-J3" passes with FAPI headers and CloudEvents
    And the payee verification result conforms to "match"
    And mismatched payee verification refuses unverified batch execution with 422

  @p0 @e2e @smoke @mvp-v0.1 @OF-J4 @UC-OF-15
  Scenario: OF-J4 consented insurance policy read, quote comparison, and issuance webhook
    When the Al Tareq harness runs OF-J4 insurance comparison and quote acceptance for customer "cust-001"
    Then the Al Tareq conformance check for "OF-J4" passes with FAPI headers and CloudEvents
    And the issued insurance policy status conforms to "Active"

  @p0 @e2e @smoke @mvp-v0.1 @OF-J5 @UC-OF-17
  Scenario: OF-J5 FX quote and HITL-guarded remittance under Nebras v2.2
    When the Al Tareq harness runs OF-J5 FX quote and remittance of 1000.00 AED to "USD"
    Then the Al Tareq conformance check for "OF-J5" passes with FAPI headers and CloudEvents
    And unapproved above-threshold FX remittance is refused with 403
    And the FX remittance settlement status conforms to "Settled"
