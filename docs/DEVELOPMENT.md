# Hospital development and verification

## Local setup

Use the [root setup](../../README.md#getting-started) for Compose. From a standalone Hospital repository view, use the [integration repository](https://github.com/phat-dat-ag/springboot-project) to obtain Compose and the root-owned migrations. The Hospital Dockerfile builds with the root as context. The Java source target is 17 and the Dockerfile uses Java 21 images.

For a host JVM run, inject `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` for PostgreSQL and supply `JWT_ISSUER`, `JWT_JWK_SET_URI`, and `CLINIC_TIME_ZONE` as appropriate. Use reachable User and JWKS URLs and the [internal service-token settings](../INTERNAL-JWT.md) for live doctor verification. The [service template](../.env.example) describes the runtime variables. The application packages the root SQL and runs Spring Flyway. Starting it against an unmigrated database can apply migrations. See the [database reference](DATABASE.md#migration-source-and-ordering).

## Tests and what they establish

From the Hospital directory in PowerShell, the wrapper command is `.\mvnw.cmd -B -ntp test`. From the integration root, `mvn -pl springboot-hospital-api test` runs the same module. The PostgreSQL suites require isolated, disposable databases:

| Gate | Database and variables | Evidence |
| --- | --- | --- |
| `CLINICAL_ENCOUNTER_TESTS=true` | `clinical_encounter_test`; `CLINICAL_ENCOUNTER_JDBC_URL`, `CLINICAL_ENCOUNTER_DB_USER`, `CLINICAL_ENCOUNTER_DB_PASSWORD` | `OutpatientRegistrationIntegrationTest` covers replay, duplicate visits, concurrency, and rollback. `EncounterStatusIntegrationTest` covers expected state, independent completion prerequisites, revision races, and audit rollback. Both use real PostgreSQL and mock User lookup. |
| `CLINICAL_REGISTRATION_TESTS=true` | `clinical_registration_test`; `CLINICAL_REGISTRATION_JDBC_URL`, `CLINICAL_REGISTRATION_DB_USER`, `CLINICAL_REGISTRATION_DB_PASSWORD` | `PatientRegistrationIntegrationTest` exercises controller/service behavior and PostgreSQL writes, including duplicate MRN and rollback. |
| `CLINICAL_SEARCH_TESTS=true` | `clinical_search_test`; `CLINICAL_SEARCH_JDBC_URL`, `CLINICAL_SEARCH_DB_USER`, `CLINICAL_SEARCH_DB_PASSWORD` | `PatientSearchIntegrationTest` checks real PostgreSQL querying, authorization fixtures, and access auditing. |
| `CLINICAL_DATABASE_TESTS=true` | Empty `clinical_schema_test`; `CLINICAL_TEST_JDBC_URL`, `CLINICAL_TEST_DB_USER`, `CLINICAL_TEST_DB_PASSWORD` | `ClinicalSchemaMigrationTest` checks the schema and DDL constraints. Set `CLINICAL_UPGRADE_JDBC_URL` for a separate empty `clinical_upgrade_test` to verify a populated V11-to-V16 upgrade with synthetic clinical and replay records. |
| `HOSPITAL_DATABASE_TESTS=true` | Configured PostgreSQL plus standard Hospital application settings | `PostgresStartupTest` checks application startup and database connectivity. |

After enabling the encounter gate, run `.\mvnw.cmd -B -ntp '-Dtest=OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest' test` from Hospital in PowerShell.

The regular suite includes controller and service tests, local User HTTP fixtures, and local JWKS JWT fixtures. The gated suites create test records, and some install test failure triggers. Use the database names enforced by the tests. Earlier results in the feature guides are historical. The Phase 0 checks are described in the outpatient data model.

### Phase 0 acceptance checks

Enable the database gates above, including `CLINICAL_UPGRADE_JDBC_URL`. Set the Hospital startup test's datasource to `clinical_db` in the disposable PostgreSQL instance. The focused run from the Hospital module is:

```powershell
.\mvnw.cmd -B -ntp '-Dtest=ClinicalSchemaMigrationTest,PostgresStartupTest,OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest,PatientRegistrationIntegrationTest,PatientSearchIntegrationTest' test
```

Run the Compose checks from the parent root. Use a fresh project name and local override that sets a distinct `networks.default.name`. Assign unused loopback ports through the existing `*_HOST_PORT` variables. The following commands use an override called `compose.phase0.local.yml`:

```powershell
$compose = @('-p', 'hospital_phase0_verify', '-f', 'docker-compose.yml', '-f', 'compose.phase0.local.yml')
docker compose @compose config --quiet
docker compose @compose build hospital-api
docker compose @compose up -d --wait hospital-api hospital-user-api hospital-jwks-api otel-collector tempo
docker compose @compose ps -a
docker compose @compose run --rm --no-deps flyway-postgres validate
curl.exe --fail --silent "http://127.0.0.1:$env:HOSPITAL_API_HOST_PORT/actuator/health/readiness"
```

Confirm the PostgreSQL initialization and both Flyway jobs exited successfully. Use synthetic accounts and data to walk through the [current HTTP workflow](OUTPATIENT-WORKFLOW.md#walk-through-a-synthetic-visit).

## Authentication and User lookup failures

Clinical actions verify User bearer claims in the filter chain before controller code. Doctor paths then resolve the JWT subject through a local `doctors.external_user_id` link and check the current account through `DoctorEligibility` and `UserServiceClient.getAccountWithValidRole`. The lookup uses `GET /internal/users/{id}` with the [separate Hospital service token](../INTERNAL-JWT.md). User returns current account data even if the account is inactive.

| Condition | Current Hospital behavior |
| --- | --- |
| User returns an inactive account or a valid non-doctor role | Registration returns `409 DOCTOR_ACCOUNT_INACTIVE` or `DOCTOR_ACCOUNT_ROLE_INVALID`. Selection omits the candidate. Assigned-doctor routes using `EncounterAccess.requireActiveDoctor` return `403 ENCOUNTER_ACCESS_DENIED`. |
| User returns 401, 403, or 404, including `USER_NOT_FOUND`; timeouts and transport exceptions | `lookupUser` maps them to `500 INTERNAL_SERVER_ERROR`. This also applies to the technical User lookup. A real User 404 does not reach the eligibility branch that skips `DOCTOR_ACCOUNT_NOT_FOUND`. |
| Upstream 200 with absent account or mismatched ID, or invalid identity fields | A bindable absent/mismatched account yields `400 USER_INVALID_RESPONSE`. Missing/invalid role or non-boolean activation in authoritative lookup yields `400 USER_INVALID_ROLE`. A response-decoding exception caught as a `RestClientException` yields `500 INTERNAL_SERVER_ERROR`. |
| Hospital eligibility lookup permits exhausted | `503 DOCTOR_ACCOUNT_UNAVAILABLE`. The eight-per-instance limit is separate from the HTTP timeouts. |
| Hospital cannot fetch a needed user verification key | Incoming authentication fails with `401`. A cached matching key can still permit verification. |
| User cannot fetch a needed internal verification key | User rejects the service bearer with `401`; Hospital maps that response to `500`. |
| Authenticated `GET /api/v1/hospital/technical/jwks` cannot fetch the keys | This diagnostic uses its own HTTP client and the generic Hospital exception handler returns `500`. |

`GET /api/v1/hospital/technical/users/{id}` and `GET /api/v1/hospital/technical/jwks` use the USER/ADMIN fallback and are diagnostic routes. The technical user lookup uses different response coercion from doctor eligibility. It does not enforce clinical record ownership. The root-pinned Hospital revision contains `GET /api/v1/hospital/technical/authentication`. The working-tree revision removes it. Use a permitted clinical endpoint to check STAFF/DOCTOR authentication.

**Source versus OpenAPI and tests.** OpenAPI annotations advertise `502/503` for some malformed or unavailable User responses. `UserServiceClientTest` methods `differentiatesAuthoritativeMissingAccountFromOtherDependencyFailures`, `classifiesEligibilityTimeoutAsUnavailable`, and `doesNotCoerceAnActivationStringForEligibility` assert classifications the current client does not produce. `OutpatientRegistrationIntegrationTest.refusesUnavailableOrMalformedEligibilityAndOmitsConfirmedMissingAccounts` injects those exceptions through a mock, so it proves downstream handling only. `JwtAuthenticationTest` exercises cached and uncached JWKS outage behavior with a local fixture. Live key alignment and end-to-end integration remain unverified by this review.

When diagnosing by correlation ID, check Hospital and User request completions and the matching JWKS request. See [registration validation diagnostics](TROUBLESHOOTING-REGISTRATION.md) and the [integration observability guide](../../observability/README.md).
