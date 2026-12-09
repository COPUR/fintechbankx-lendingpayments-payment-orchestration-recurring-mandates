package com.enterprise.openfinance.acceptance;

import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.IncludeTags;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

/**
 * JUnit 5 Platform Suite executing OPF MVP Cucumber scenarios against Testcontainers
 * and emitting Cucumber JSON + JUnit XML for tools/score.py.
 */
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features/opf")
@IncludeTags({"mvp", "mvp2", "mvp3", "mvp4"})
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.enterprise.openfinance.acceptance")
@ConfigurationParameter(
    key = PLUGIN_PROPERTY_NAME,
    value = "pretty, json:target/cucumber.json, junit:target/cucumber-junit.xml"
)
public class RunOpfAcceptanceSuite {
}
