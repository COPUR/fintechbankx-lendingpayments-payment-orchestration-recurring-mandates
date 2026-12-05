package com.enterprise.openfinance.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Cucumber step definitions executing OF-J1..J5 end-to-end journeys
 * through the Al Tareq conformance harness (OPF-31 + OPF-37).
 */
public class AlTareqConformanceSteps {

    private final OpfScenarioState state;
    private final AlTareqConformanceHarness harness = new AlTareqConformanceHarness();

    public AlTareqConformanceSteps(OpfScenarioState state) {
        this.state = Objects.requireNonNull(state);
    }

    @Given("the Al Tareq conformance harness is active for profile {string}")
    public void theAlTareqConformanceHarnessIsActiveForProfile(String profile) {
        assertTrue(harness.supportsProfile(profile), "Unsupported Al Tareq profile: " + profile);
    }

    @When("the Al Tareq harness runs OF-J1 AIS consent lifecycle and account aggregation for {string}")
    public void runOfJ1(String customerId) {
        harness.runOfJ1(state, customerId);
    }

    @When("the Al Tareq harness runs OF-J2 recurring payment {string} of {bigdecimal} AED and revokes consent {string}")
    public void runOfJ2(String paymentAlias, BigDecimal amount, String consentAlias) {
        harness.runOfJ2(state, consentAlias, paymentAlias, amount);
    }

    @When("the Al Tareq harness runs OF-J3 Confirmation of Payee for {string} and supplier batch payment of {bigdecimal} AED")
    public void runOfJ3(String payeeName, BigDecimal amount) {
        harness.runOfJ3(state, payeeName, amount);
    }

    @When("the Al Tareq harness runs OF-J4 insurance comparison and quote acceptance for customer {string}")
    public void runOfJ4(String customerId) {
        harness.runOfJ4(state, customerId);
    }

    @When("the Al Tareq harness runs OF-J5 FX quote and remittance of {bigdecimal} AED to {string}")
    public void runOfJ5(BigDecimal amount, String targetCurrency) {
        harness.runOfJ5(state, amount, targetCurrency);
    }

    @Then("the Al Tareq conformance check for {string} passes with FAPI headers and CloudEvents")
    public void conformanceCheckPasses(String journeyId) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult(journeyId);
        assertNotNull(result, "Missing Al Tareq conformance result for " + journeyId);
        assertEquals("PASSED", result.status(), "Journey conformance failed: " + result);
        assertTrue(result.cloudEventsVerified() > 0, "Expected verified CloudEvents for " + journeyId);
    }

    @Then("revocation of consent {string} blocks subsequent account access with {int}")
    public void revocationBlocksAccess(String ignoredConsentAlias, int expectedStatus) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult("OF-J1");
        assertNotNull(result);
        assertEquals(expectedStatus, result.lastVerificationStatus());
    }

    @Then("subsequent VRP payment after revocation of {string} is refused")
    public void subsequentVrpPaymentRefused(String ignoredConsentAlias) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult("OF-J2");
        assertNotNull(result);
        assertEquals(403, result.lastVerificationStatus());
    }

    @Then("the payee verification result conforms to {string}")
    public void payeeVerificationResultConforms(String expectedMatch) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult("OF-J3");
        assertNotNull(result);
        assertEquals(expectedMatch, result.outcomeDetail());
    }

    @Then("the issued insurance policy status conforms to {string}")
    public void issuedInsurancePolicyConforms(String expectedStatus) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult("OF-J4");
        assertNotNull(result);
        assertEquals(expectedStatus, result.outcomeDetail());
    }

    @Then("the FX remittance settlement status conforms to {string}")
    public void fxRemittanceSettlementConforms(String expectedStatus) {
        AlTareqConformanceHarness.JourneyConformanceResult result = harness.getResult("OF-J5");
        assertNotNull(result);
        assertEquals(expectedStatus, result.outcomeDetail());
    }
}
