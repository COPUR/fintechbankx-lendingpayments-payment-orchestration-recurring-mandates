# ADR-0001: Standardize `recurring-mandates` on Java 21 LTS Toolchain

- **Status:** Accepted (`2026-12-05`)
- **Owner:** Technology Architect (`technology-architect`)
- **Story:** `OPF-41` (`[OPF-ADR]`)

## Context

The pre-existing `main` baseline (`611340e2`) configured `JavaLanguageVersion.of(23)` in root `build.gradle` and Eclipse Temurin `23` in GitHub Actions workflows (`.github/workflows/required-gates.yml`, `.github/workflows/regression.yml`) without a repository-scoped Architecture Decision Record (ADR).

Key architectural and operational forces:
1. **Runtime Support & Security Lifecycle (`SEC02`, `OPS05`, `REL02`):** Java 23 was a 6-month non-LTS feature release (September 2024) that reached End-of-Support in March 2025 with no further upstream CVE security updates. Running regulated Open Finance / CBUAE VRP workloads on an unpatched non-LTS JDK creates avoidable operational and compliance risk.
2. **Framework & Tooling Compatibility:** This repository uses Spring Boot `3.3.6` (`org.springframework.boot:spring-boot-dependencies:3.3.6`), JaCoCo `0.8.14`, Testcontainers `2.0.5`, Flyway, and Cucumber-JVM `7.20.1`. Spring Boot 3.3 targets Java 17–23 with Java 21 LTS as its primary supported LTS baseline.
3. **Portfolio Standardization:** Sibling FinTechBankX repositories (`fintechbankx-openfinance-consent-auth-service`, `MasruFi_Framework`, `enhanced-loan-management`) already standardize on Java 21 LTS for Spring Boot 3.x services, while Java 26 adoption in newer services is paired with Spring Boot 4.1.x and JaCoCo 0.8.16 under dedicated ADRs.

## Alternatives Considered

| Option | Summary | Assessment |
|---|---|---|
| **A. Align to Java 21 LTS (Selected)** | Set Gradle toolchain & CI runners to Temurin `21` with `Spring Boot 3.3.6` and `JaCoCo 0.8.14`. | Active LTS security patches, zero source incompatibility, native Spring Boot 3.3.x & JaCoCo 0.8.14 support, aligns with portfolio LTS baseline. |
| B. Retain Java 23 with exception ADR | Document Java 23 in an ADR without changing build/CI. | Retains an EOL non-LTS runtime (no upstream security fixes since March 2025) without any Java 23 language feature dependency. |
| C. Upgrade to Java 26 + Spring Boot 4.1.x | Bump Gradle, Spring Boot 3.3 -> 4.1, and JaCoCo 0.8.14 -> 0.8.16. | Large multi-module framework migration outside `OPF-41` scope; deferred to a dedicated Spring Boot 4 upgrade story. |

## Decision

We will standardize `fintechbankx-lendingpayments-payment-orchestration-recurring-mandates` on **Java 21 LTS** (`JavaLanguageVersion.of(21)` in `build.gradle` and Temurin `21` in `.github/workflows/required-gates.yml` and `.github/workflows/regression.yml`).

- All subprojects (`open-finance-domain`, `open-finance-application`, `open-finance-infrastructure`, `acceptance-tests`) compile and execute under JDK 21 LTS.
- Future migration to **Java 25 LTS** or **Java 26+** must happen in a dedicated backlog story paired with compatible Spring Boot (`4.x`) and JaCoCo (`>= 0.8.16`) baselines and must supersede this ADR.

## Consequences

- **Positive:** Eliminates EOL JDK 23 exposure in CI and container/runtime targets; eliminates JDK mismatch risk across Spring Boot 3.3.6 / JaCoCo 0.8.14 / Gradle 8.14.2–9.x; preserves virtual-thread compatibility introduced in Java 21 LTS.
- **Trade-off:** Disallows Java 22/23 preview or post-21 language features (none are used in the codebase).
- **CI Impact:** `.github/workflows/required-gates.yml` (`ci/build`, `ci/test`) and `.github/workflows/regression.yml` run Temurin `'21'`.

## Compliance (Executable Fitness Function)

1. `JavaToolchainFitnessTest#enforcesJava21LtsToolchainAndRepoAdrRecord` (`open-finance-domain`) asserts at test runtime that `Runtime.version().feature() == 21`, `build.gradle` declares `JavaLanguageVersion.of(21)`, and `docs/adr/ADR-0001-java-21-lts-toolchain.md` exists in `Status: Accepted`.
2. `gradle --no-daemon clean check jacocoTestReport` enforces full 4-module compilation, Testcontainers integration/acceptance execution, and `>= 85%` JaCoCo `LINE` coverage on Java 21 LTS.
