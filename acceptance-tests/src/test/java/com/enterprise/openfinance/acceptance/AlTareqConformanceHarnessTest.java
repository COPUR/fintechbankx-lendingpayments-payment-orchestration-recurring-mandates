package com.enterprise.openfinance.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("unit")
class AlTareqConformanceHarnessTest {

    @Test
    void loadsAlTareqProfileAndWritesStructuredReport(@TempDir Path tempDir) throws Exception {
        Path report = tempDir.resolve("al-tareq-conformance-report.json");
        AlTareqConformanceHarness harness = new AlTareqConformanceHarness(report);

        assertThat(harness.profileVersion()).isEqualTo("v2.1");
        assertThat(harness.supportsProfile("v2.1")).isTrue();
        assertThat(harness.supportsProfile("v9.9")).isFalse();

        harness.recordResult("OF-J1", true, 2, 403, "Revoked");
        assertThat(Files.isRegularFile(report)).isTrue();
        String json = Files.readString(report);
        assertThat(json)
                .contains("\"profile\" : \"v2.1\"")
                .contains("\"journeyId\" : \"OF-J1\"")
                .contains("\"status\" : \"PASSED\"");
    }
}
