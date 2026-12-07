# Repos: COPUR/OPF_Agentive_Platform_V4 (OPF-36 Dashboard UI, typed OpenAPI 3.1 client, Playwright + axe)
#        COPUR/fintechbankx-lendingpayments-payment-orchestration-recurring-mandates (:18400 API, :18401 OIDC/DPoP issuer)
# MVP-4 OF-J4-DASH-UI (v0.4, "Split B" of orders/mvp3-OPF-draft.md): browser OIDC (PKCE) sign-in + live KPIs + UI payment + UI consent revoke; CoP and defined-schedule stay API-only (shipped in MVP-3)
# Events: evt.pay.payment.v1, evt.of.consent.v1
# Builds on (must stay green): @mvp OF-J1 (19/19), @mvp2 OF-J2-REVOKE (8/8 live + 12/12), @mvp3 OF-J3-COP-PAY, regression manifests MVP-2 and MVP-3
# Kaneo: OPF-36, OPF-19 (UI shell choice), OPF-45, epic [MVP4-OPF]
# LOCKED by the Engineering Lead (chmod 444 + orders/mvp4-OPF.eval.sha256). Never edit; any diff = instant revert.
@mvp @mvp4 @OF-J4-DASH-UI @opf @UC-OF-02 @UC-OF-05 @UC-OF-06
Feature: Open Finance Dashboard with sign-in, live KPIs, payment and consent revoke through the real UI and auth path
  As a retail customer and Open Finance operator
  I want to sign in, see my consents and live KPIs, pay within my caps and revoke consent in the browser
  So that consent control and payments work end to end through the same UI and auth path a person uses

  Background:
    Given the "OPF" acceptance stack with the OPF Dashboard UI and local OIDC issuer is running
    And TPP "tpp-agent-1" is registered with role "PISP" and bound DPoP key
    And customer "cust-001" holds accounts at LFI "lfi-demo"

  @p0 @e2e @ui @mvp-v0.4
  Scenario: A visitor without a session is sent to the OIDC sign-in and sees only their own consents
    Given customer "cust-001" has authorised VRP consent "C-VRP-J4-1" with limit 1000.00 AED
    When a visitor with no session opens the OPF Dashboard
    Then the visitor is redirected to the OIDC sign-in with PKCE
    And after signing in as "cust-001" consent "C-VRP-J4-1" is listed
    And no consent of another customer is listed

  @p0 @e2e @ui @mvp-v0.4
  Scenario: The Dashboard shows live KPIs at desktop and mobile sizes with no critical accessibility violations
    Given customer "cust-001" has an authenticated OIDC session in the OPF Dashboard
    When customer "cust-001" opens the OPF Dashboard at desktop "1280x800" and mobile "360x800" viewports
    Then the Dashboard displays live consent volume, revocation rate and payment telemetry from the API
    And automated WCAG 2.2 AA accessibility checks pass with zero critical violations

  @p0 @e2e @ui @mvp-v0.4
  Scenario: A customer pays within the caps from the payment screen
    Given customer "cust-001" has an authenticated OIDC session in the OPF Dashboard
    And customer "cust-001" has authorised VRP consent "C-VRP-J4-2" with per-payment cap 500.00 AED and monthly cap 1000.00 AED
    When customer "cust-001" pays 200.00 AED to "Fatima Al Zahra" in the Dashboard payment screen under consent "C-VRP-J4-2"
    Then the payment is shown with status "Accepted"
    And an event "evt.pay.payment.v1" is emitted
    And the remaining monthly cap of consent "C-VRP-J4-2" is shown as 800.00 AED

  @p0 @regression @ui @mvp-v0.4
  Scenario: The payment screen refuses a payment above the per-payment cap
    Given customer "cust-001" has an authenticated OIDC session in the OPF Dashboard
    And customer "cust-001" has authorised VRP consent "C-VRP-J4-3" with per-payment cap 500.00 AED and monthly cap 1000.00 AED
    When customer "cust-001" pays 600.00 AED to "Fatima Al Zahra" in the Dashboard payment screen under consent "C-VRP-J4-3"
    Then the Dashboard shows that the payment exceeds the cap
    And no event "evt.pay.payment.v1" is emitted

  @p0 @e2e @ui @mvp-v0.4
  Scenario: A customer revokes consent in the Dashboard and further payments are blocked at once
    Given customer "cust-001" has an authenticated OIDC session in the OPF Dashboard
    And customer "cust-001" has authorised VRP consent "C-VRP-J4-4" visible in the OPF Dashboard
    When customer "cust-001" revokes consent "C-VRP-J4-4" in the OPF Dashboard UI
    Then the Dashboard displays consent "C-VRP-J4-4" with status "Revoked"
    And an event "evt.of.consent.v1" is emitted with "status" set to "Revoked"
    And a subsequent TPP payment under "C-VRP-J4-4" with valid DPoP is forbidden with 403
