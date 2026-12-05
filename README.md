# fintechbankx-lendingpayments-payment-orchestration-recurring-mandates

Bu repository, FinTechBankX DDD/EDA dönüşümünde **svc-pay-recurring-mandates** servis yetkinliğinin kaynak kodunu, kontratlarını ve operasyonel guardrail'lerini içerir.

## 1. Point of View and value pitch

- **Point of view:** CBUAE-licensed TPP and Open Finance (`OPF`) recurring-mandate orchestration service (`svc-pay-recurring-mandates`), owned by the Recurring and Bulk Payments Squad inside the Lending & Payments Tribe. Strictly self-contained inside Open Finance with zero dependency on external lending product contexts.
- **Business value:** Enables PSUs, creditor TPPs, and mandate-governed agents to execute variable on-demand recurring payments (`OF-06`), periodic schedules (`OF-07`), and locked defined-schedule instalment consents (`OF-08` / `OPF-28`) with explicit revocation and zero unauthorised collections.
- **Product value:** Any allow-listed creditor can lock exact future due dates (`LocalDate`) and exact minor-unit instalment amounts at consent creation (`AWAITING_AUTHORISATION` -> `AUTHORISED`), enforcing single-window collection, concurrency locking against double execution, and auditable failure telemetry.

## 2. Exposed services and contracts

| Service | Interface (REST / event / MCP) | Version | Exposure (public / partner / internal) | Spec (Swagger / OpenAPI / AsyncAPI / MCP) | ASP catalog |
|---|---|---|---|---|---|
| `svc-pay-recurring-mandates` (VRP `OF-06`) | REST (`OpenAPI 3.0.3`) | `0.1.0` | partner | [`api/openapi/recurring-mandates-service.yaml`](api/openapi/recurring-mandates-service.yaml) | Registered locally in [`api-manifest.yaml`](api-manifest.yaml) |
| `svc-pay-recurring-mandates` (VRP `OF-06`) | Event (`AsyncAPI 3.0.0` / CloudEvents 1.0) | `1.0.0` | internal | [`api/asyncapi/recurring-mandates-events-v1.yaml`](api/asyncapi/recurring-mandates-events-v1.yaml) | Registered locally in [`api-manifest.yaml`](api-manifest.yaml) |
| `defined-schedule-consents` (`OF-08`) | REST (`OpenAPI 3.1.0`) | `1.0.0` | partner | [`api/openapi/defined-schedule-consents-v1.yaml`](api/openapi/defined-schedule-consents-v1.yaml) | Registered locally in [`api-manifest.yaml`](api-manifest.yaml) |
| `defined-schedule-consents` (`OF-08`) | Event (`AsyncAPI 3.0.0` / CloudEvents 1.0) | `1.0.0` | internal | [`api/asyncapi/defined-schedule-consents-v1.yaml`](api/asyncapi/defined-schedule-consents-v1.yaml) | Registered locally in [`api-manifest.yaml`](api-manifest.yaml) |

## 3. ASP registration (Api-Souq-Plus)

- **Manifest:** [`api-manifest.yaml`](api-manifest.yaml) (`apiVersion: asp.fintechbankx.io/v1alpha1`, `kind: ApiServiceManifest`, `boundedContext: openfinance.definedschedule`, `useCase: OF-08`).
- **Last registered:** Pending automated GitHub App catalog shard sync into `COPUR/Api-Souq-Plus` (no cross-repo direct push performed from feature branches).
- **How it stays current:** Push/release workflows sync `api-manifest.yaml`, OpenAPI 3.1.0 (`api/openapi/defined-schedule-consents-v1.yaml`), and AsyncAPI 3.0.0 (`api/asyncapi/defined-schedule-consents-v1.yaml`) into `COPUR/Api-Souq-Plus` per service shard idempotently.

## 4. Architecture Vision (BDAT)

- **Vision last reviewed:** `2026-12-05 Europe/Istanbul` — Business: `business-architect`; Data: `data-architect`; Application: `application-architect`; Technology: `technology-architect`. Next review due `2027-01-05`.
- **ADRs and diagrams:** [Cell-Based Architecture Plan](docs/architecture/CELL_BASED_ARCHITECTURE_IMPLEMENTATION_PLAN.md) · [Open Finance HLD](docs/hld/open-finance-capability-overview.md)

### 4.1 Business (owner: business-architect)

- **Current state:** Supports `OF-06` VRP recurring consents and `OF-08` defined-schedule payment consents for any allow-listed creditor (`OPF-28`), locking instalment due dates and exact minor-unit amounts at consent creation, validating execution date windows, and enforcing instant consent revocation.
- **Target vision:** Complete Al Tareq R2/v2.1 multi-payment conformance across VRP (`OF-06`), periodic (`OF-07`), and defined-schedule (`OF-08`) consent variants with delegated SCA (`OF-13`) and automated dispute hooks (`OF-22`).
- **Gaps:** Periodic scheduler integration (`OF-07`) and delegated SCA extension (`OF-13`) remain tracked in the `OPF` backlog.

### 4.2 Data (owner: data-architect)

- **Current state:**
  - `OF-08` (`definedschedule`): JPA entities `ds_consents`, `ds_consent_creditors`, `ds_locked_instalments` (`@Version` + `@Lock(LockModeType.PESSIMISTIC_WRITE)`), `ds_payments` (retaining `SETTLED` and `FAILED` audit rows via `@Transactional(noRollbackFor = ...)`), `ds_idempotency` (24h SHA-256 canonical fingerprint), and `ds_outbox_events`.
  - `OF-06` VRP (`recurringpayments`, `OPF-32`): Flyway-migrated PostgreSQL tables (`vrp_consents` with `@Version` + `SELECT ... FOR UPDATE`, `vrp_payments`, `vrp_idempotency`, `vrp_outbox_events`) + Redis (`StringRedisTemplate` `SET NX PX` + Lua compare-and-delete distributed lock `RedisVrpLockAdapter`, fail-closed `SET NX` + PostgreSQL durable recovery `RedisVrpIdempotencyAdapter`, volatile fail-open read-through `RedisVrpCacheAdapter`, zero Redis Pub/Sub). `InMemory*` adapters remain disabled by default and gated strictly to explicit `openfinance.recurringpayments.storage-mode=in-memory`.
  - Transactional outbox emitting CloudEvents 1.0 (`ce_id`, `ce_type`, `ce_specversion="1.0"`, `ce_source`, `ce_time`, `traceparent`, `mandateid`).
- **Target vision:** Dedicated PostgreSQL schema ownership per bounded context with outbox Kafka CDC/relay and 24-month immutable audit retention.
- **Gaps:** Production Flyway migration unification across `ds_*` and `vrp_*` tables stays coordinated with deployable-service wiring.

### 4.3 Application (owner: application-architect)

- **Current state:** Hexagonal isolation across `open-finance-domain` (`DefinedScheduleConsent`), `open-finance-application` (`DefinedScheduleConsentService`, `DefinedScheduleOutboxRelayService`), and `open-finance-infrastructure` (`DefinedScheduleConsentController`, strict `@Valid @JsonIgnoreProperties(ignoreUnknown = false)` DTOs with zero `Map<String, Object>`).
- **Target vision:** Full API-first typed clients and outbox broker delivery (`evt.of.consent.v1`, `evt.pay.mandate.v1`, `evt.pay.payment.v1`, `evt.pay.payment.failed.v1`) with awaited Kafka ACKs.
- **Gaps:** Scheduled outbox poller trigger interval tuning in live runtime environments.

### 4.4 Technology (owner: technology-architect; cicd-devsecops for the pipeline)

- **Current state:** Java 21 LTS ([ADR-0001](docs/adr/ADR-0001-java-21-lts-toolchain.md)), Spring Boot `3.3.6` BOM (`spring-boot-starter-web`, `data-jpa`, `security`, `oauth2-resource-server`, `spring-kafka`), cryptographic JWT (`RS256`/`ES256`/`PS256`) + RFC 9449 DPoP (`cnf.jkt`, `htm`, `htu`, `ath`, `jti` replay protection), `@PreAuthorize` from verified JWT claims only (no `X-RBAC-Scopes` bypasses), JaCoCo >= 85% line coverage, Redocly OpenAPI 3.1 lint, `oasdiff` breaking-change guard, `gitleaks`, and `cvedetector-scan`.
- **Target vision:** Full PostgreSQL + Strimzi KRaft runtime with FAPI 2.0 mTLS/DPoP end-to-end ingress and automated deployment gates.
- **Gaps:** Live Keycloak JWKS endpoint and Kafka broker bootstrap properties supplied per target cluster overlay.

## 5. Domain position, rules, KPIs and compliance

- **Domain position:** `OPF` (`openfinance.definedschedule`) inside `payment_recurring_mandates`; zero dependencies on lending product bounded contexts (`ELMS` / `LEND`).
- **Key business rules:**
  1. `OF-08-LOCK`: All instalment due dates (`LocalDate`), exact minor-unit amounts, and allow-listed creditors are immutable once the consent is created.
  2. `OF-08-WINDOW`: Instalments execute strictly within `[dueDate - windowBefore .. dueDate + windowAfter]` against an `AUTHORISED`, non-revoked, non-expired consent.
  3. `OF-08-ONCE`: DB pessimistic write lock + `@Version` guarantee each scheduled instalment settles at most once; rejected/failed attempts persist `FAILED` + `evt.pay.payment.failed.v1` via `@Transactional(noRollbackFor = ...)`.
  4. `OF-08-IDEM`: `Idempotency-Key` SHA-256 canonical fingerprint enforces 24h replay / `409 Conflict` parity.
- **KPIs:** `>= 85%` JaCoCo line coverage across domain/application/infrastructure, `0` duplicate instalment settlements under concurrency, `100%` CloudEvents 1.0 AsyncAPI schema conformance, `0` FAPI/DPoP bypasses, `0` `gitleaks` / `CRITICAL` CVEs.
- **Regulatory notes:** FAPI 2.0 / RFC 9449 DPoP sender-constrained tokens, CBUAE Open Finance multi-payment consent auditability, zero PII in telemetry keys.
- **Requirements:** Kaneo `OPF-28` (`[OF-08]`), Kaneo `OPF-32` (`[OF-PROD]` VRP Postgres/Redis productionisation).
- **Business-depth rating:** `4 / 5` — reviewed `2026-12-05 Europe/Istanbul` (`OPF-28`).


## Sorumluluk ve Sahiplik
| Alan | Değer |
|---|---|
| Organizasyon Modeli | Spotify Model (Tribe/Squad) |
| Tribe | Lending & Payments Tribe |
| Squad | Recurring and Bulk Payments Squad |
| Repo Kümesi (Capability) | payments |
| Service ID | svc-pay-recurring-mandates |
| Bounded Context | payment_recurring_mandates |
| Wave | 3 |
| Mimari Yaklaşım | DDD + Hexagonal + Event-Driven |

## Sorumluluk Sınırları
- Bu repo kendi bounded context domain modelinin tek yetkili sahibidir.
- Domain kuralları altyapıdan bağımsız tutulur; entegrasyonlar port/adapter katmanında yönetilir.
- API/Event kontratları geriye dönük uyumluluk kontrolleri ile korunur.
- Güvenlik guardrail'leri (mTLS, token doğrulama, idempotency, log hijyeni) CI/CD ile zorlanır.

## Kapsam
### In Scope
- payment_recurring_mandates bağlamına ait uygulama kodu, testler ve otomasyon.
- Bu servise ait OpenAPI/AsyncAPI veya şema artefaktları.
- Bu servisin çalışma zamanı operasyonları (gözlemlenebilirlik, release, rollback).

### Out of Scope
- Diğer bounded context'lerin iş kuralları ve veri sahipliği.
- Paylaşımlı DB anti-pattern'i; cross-context doğrudan tablo erişimi.
- Platform dışı gizli bilgi/anahtar yönetimi (merkezi policy dışında local hardcode).

## Mühendislik Standartları
- **TDD öncelikli** geliştirme, birim test + entegrasyon testi.
- **Clean Architecture**: Domain katmanı framework bağımsız.
- **12-Factor** ve environment-driven configuration.
- **FAPI odaklı güvenlik** (OIDC/OAuth2, mTLS, DPoP gereksinimleri ilgili servislerde).
- **PII güvenliği**: loglarda maskeleme, secret'ların source/env içine yazılmaması.

## Branching ve Release Akışı
- Uzun ömürlü branch'ler: `main`, `dev`, `staging`, `local`.
- Feature branch kuralı: `codex/<kisa-aciklama>`.
- Release yaklaşımı: PR + required status checks + tag tabanlı sürümleme.

## Dokümantasyon ve Referanslar
- [Enterprise Architecture Hub](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture)
- [Secure Microservices Architecture](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture/blob/main/docs/architecture/overview/SECURE_MICROSERVICES_ARCHITECTURE.md)
- [Service Data Ownership Matrix](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture/blob/main/docs/enterprisearchitecture/implementation-development/SERVICE_DATA_OWNERSHIP_MATRIX.md)
- [Service API Contracts Index](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture/blob/main/docs/enterprisearchitecture/implementation-development/SERVICE_API_CONTRACTS_INDEX.md)
- [Transformation Plan](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture/blob/main/docs/enterprisearchitecture/implementation-development/MICROSERVICES_TRANSFORMATION_PLAN.md)
- [Capability Map (PUML)](https://github.com/COPUR/fintechbankx-governance-architecture-enablement-enterprise-architecture/blob/main/docs/puml/service-mesh/enterprise-capability-map.puml)
- [Bu Repo Dokümantasyonu](./docs)

## Güvenlik ve Uyumluluk Notları
- Gerçek secret değerleri repo veya `.env` içinde tutulmaz.
- Secret üretim/rotasyon olayları merkezi log/SIEM'e taşınır.
- CI pipeline, anonimlik ve local-path sızıntısı kontrollerini bloklayıcı olarak çalıştırır.

## Acceptance Suite & MVP Regression Gate (OPF-39)

- **Module:** [`acceptance-tests/build.gradle`](acceptance-tests/build.gradle) — Cucumber-JVM 7 (`7.20.1`) + JUnit 5 Platform Suite (`@Suite`) backed by `@sha256:`-pinned Testcontainers (PostgreSQL 16.16-alpine, Apache Kafka KRaft 4.3.1, Redis 8.6.3-alpine, WireMock 2.32.0-alpine).
- **Features, Contracts & Gates:** Verbatim Gherkin v1.1 specs ([`STEP-CHANGES-v1.1.md`](STEP-CHANGES-v1.1.md)) in [`acceptance-tests/src/test/resources/features/opf`](acceptance-tests/src/test/resources/features/opf) and ADM iteration-1 specs in [`acceptance-tests/src/test/resources/features/opf/adm`](acceptance-tests/src/test/resources/features/opf/adm), OPF OpenAPI contract fixtures in [`acceptance-tests/src/test/resources/contracts`](acceptance-tests/src/test/resources/contracts), lint config [`.gherkin-lintrc`](.gherkin-lintrc), gates [`gates.json`](gates.json), and shippability scorer [`tools/score.py`](tools/score.py) (`--by-phase`).
- **CI Regression Workflow:** [`.github/workflows/regression.yml`](.github/workflows/regression.yml) runs `(@mvp and @smoke and @opf) or (@opf and @mvp-v0.1)` on pull requests and the full `@mvp` suite nightly at `02:00 Asia/Dubai` (`22:00 UTC`), emitting Cucumber JSON/JUnit XML, PR scorecard comments, and `reports/score.json` for `PLT-36`.
- **Al Tareq `OF-J1..J5` Conformance & Twelve-Factor Runtime (`OPF-37`):** [`06_al_tareq_conformance_journeys.feature`](acceptance-tests/src/test/resources/features/opf/06_al_tareq_conformance_journeys.feature) executes all five Open Finance journeys (`OF-J1` consent/AIS/revoke, `OF-J2` VRP/caps/revoke, `OF-J3` CoP/batch, `OF-J4` insurance quote/issuance, `OF-J5` FX quote/remittance) via `AlTareqConformanceHarness`, emitting `acceptance-tests/target/al-tareq-conformance-report.json`. Twelve-Factor deployable runtime is defined in [`Dockerfile`](Dockerfile), [`docker-compose.yml`](docker-compose.yml) (`${HOST_PORT:-18400}`), and [`.env.example`](.env.example).

## Katkı
- Katkı süreci için `CONTRIBUTING.md` ve squad runbook'ları izlenmelidir.
- PR'larda mimari kararlar ADR veya backlog referansı ile ilişkilendirilmelidir.

## Cell-Based Architecture

This repository participates in the FinTechBankX cell-based resilience program.

- Plan: \
- Backlog: \

<!-- cell-architecture-start -->
## Cell-Based Architecture

This repository participates in the FinTechBankX cell-based resilience program.

- Plan: docs/architecture/CELL_BASED_ARCHITECTURE_IMPLEMENTATION_PLAN.md
- Backlog: docs/project-management/CELL_ARCHITECTURE_BACKLOG_BOARD.md
<!-- cell-architecture-end -->
