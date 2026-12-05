package com.enterprise.openfinance.recurringpayments.domain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Architectural fitness function verifying ADR-0001: recurring-mandates builds and executes on Java 21 LTS.
 */
class JavaToolchainFitnessTest {

    @Test
    void enforcesJava21LtsToolchainAndRepoAdrRecord() throws IOException {
        assertThat(Runtime.version().feature())
                .as("Gradle Java toolchain must execute tests on Java 21 LTS (ADR-0001)")
                .isEqualTo(21);

        Path repoRoot = locateRepoRoot();
        String rootBuild = Files.readString(repoRoot.resolve("build.gradle"), StandardCharsets.UTF_8);
        assertThat(rootBuild).contains("JavaLanguageVersion.of(21)");

        Path adr = repoRoot.resolve("docs/adr/ADR-0001-java-21-lts-toolchain.md");
        assertThat(Files.isRegularFile(adr))
                .as("Repo-scoped toolchain ADR must exist at %s", adr)
                .isTrue();
        String adrText = Files.readString(adr, StandardCharsets.UTF_8);
        assertThat(adrText)
                .contains("Status: Accepted")
                .contains("Java 21 LTS")
                .contains("JavaLanguageVersion.of(21)");
    }

    private static Path locateRepoRoot() throws IOException {
        for (Path candidate : List.of(Path.of("."), Path.of(".."), Path.of("../.."))) {
            if (Files.exists(candidate.resolve("settings.gradle"))) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        throw new IOException("Unable to locate repository root containing settings.gradle");
    }
}
