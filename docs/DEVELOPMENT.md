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
| `CLINICAL_DATABASE_TESTS=true` | Empty `clinical_schema_test`; `CLINICAL_TEST_JDBC_URL`, `CLINICAL_TEST_DB_USER`, `CLINICAL_TEST_DB_PASSWORD` | `ClinicalSchemaMigrationTest` exercises the schema, constraints and populated V25-to-V27 upgrade. Set `CLINICAL_UPGRADE_JDBC_URL` for a separate empty `clinical_upgrade_test` to verify a populated V11-to-V20 upgrade. |
| `CLINICAL_SETTLEMENT_TESTS=true` | Dedicated `clinical_settlement_test` with `CLINICAL_SETTLEMENT_JDBC_URL`, `CLINICAL_SETTLEMENT_DB_USER`, and `CLINICAL_SETTLEMENT_DB_PASSWORD` | `OutpatientSettlementIntegrationTest` verifies prices, approval, agreed deposits, refusal, clinical and administrative closure, and cashier settlement using synthetic data. |
| `CLINICAL_PHARMACY_TESTS=true` | Dedicated `clinical_pharmacy_test` with `CLINICAL_PHARMACY_JDBC_URL`, `CLINICAL_PHARMACY_DB_USER`, and `CLINICAL_PHARMACY_DB_PASSWORD` | `PharmacyPurchaseIntegrationTest` covers pharmacy assignment, receipts, full dispensing, stock competition, rollback, and the unchanged outpatient settlement. |
| `CLINICAL_INTAKE_TESTS=true` | Fresh `clinical_intake_test`; `CLINICAL_INTAKE_JDBC_URL`, `CLINICAL_INTAKE_DB_USER`, `CLINICAL_INTAKE_DB_PASSWORD` | `OutpatientIntakeIntegrationTest` uses the real Hospital routes, JWT authority conversion and PostgreSQL, with a test JWT decoder and controllable clinic clock. |
| `CLINICAL_ROOM_TESTS=true` | Fresh `clinical_room_test`; `CLINICAL_ROOM_JDBC_URL`, `CLINICAL_ROOM_DB_USER`, `CLINICAL_ROOM_DB_PASSWORD` | `ManagedRoomCareIntegrationTest` uses the real intake and room API routes, PostgreSQL, a test JWT decoder, and a stub for User account eligibility. |
| `CLINICAL_ANCILLARY_TESTS=true` | Fresh `clinical_ancillary_test`; `CLINICAL_ANCILLARY_JDBC_URL`, `CLINICAL_ANCILLARY_DB_USER`, `CLINICAL_ANCILLARY_DB_PASSWORD` | `AncillaryWorkflowIntegrationTest` exercises paid intake through verified ancillary work on real PostgreSQL, with a test JWT decoder and User eligibility stub. |
| `CLINICAL_FINALIZATION_TESTS=true` | Fresh `clinical_finalization_test`; `CLINICAL_FINALIZATION_JDBC_URL`, `CLINICAL_FINALIZATION_DB_USER`, `CLINICAL_FINALIZATION_DB_PASSWORD` | `OutpatientFinalizationIntegrationTest` exercises paid intake, room prescriptions, last-room skip, clinical review, signing, and finalized history through MockMvc and PostgreSQL. |
| `HOSPITAL_DATABASE_TESTS=true` | Configured PostgreSQL plus standard Hospital application settings | `PostgresStartupTest` checks application startup and database connectivity. |

After enabling the encounter gate, run `.\mvnw.cmd -B -ntp '-Dtest=OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest' test` from Hospital in PowerShell.

The regular suite includes controller and service tests, local User HTTP fixtures, and local JWKS JWT fixtures. The gated suites create test records, and some install test failure triggers. Use the database names enforced by the tests. Earlier results in the feature guides are historical. The Phase 0 checks are described in the outpatient data model.

## Investigate a Hospital request at INFO

Keep the application at `INFO`. Copy `X-Correlation-ID` from the Hospital
response. Hospital accepts one opaque ID of up to 64 ASCII letters, digits,
periods, underscores, or hyphens, starting with a letter or digit. Missing,
duplicate, or invalid IDs are replaced with a UUID. Use a fresh value for each
request. The ID is caller-controlled and carries no identity or access rights.

In OpenSearch Dashboards, open **Discover**, select `springboot-*-logs*`,
choose the incident's time range, and search for
`service: "hospital-api" AND correlationId: "fixture-logging-write"`.
Sort by `@timestamp` ascending. Remove the service filter to see matching User
and JWKS events. When `traceId` is present, use it in Grafana Tempo to inspect
exported spans. Trace sampling can leave an INFO trail without a stored trace.
The rolling JSON files under `${APP_LOG_DIR}/spool` and console output use the
same schema. The parent project's [OpenSearch guide](../../observability/opensearch/README.md)
describes the deployment-specific ports and saved search.

The filter logs `http.request.started` before security and
`http.request.completed` once with the final status and total `durationMs`.
`UNMATCHED` is the start-stage fallback before Spring MVC selects a handler.
`http.request.matched` supplies the route template and handler name once
available. Early authentication and authorization failures are classified by
status even when the handler never runs. A 5xx can also emit the distinct
`http.request.server_error` alert with one bounded, message-free application
stack. Use the INFO completion to find the failure stage and error code.

| Event | How to read it |
| --- | --- |
| `http.request.body_parsed` | The body decoded. A few operations expose only controlled enum values, flags, or collection sizes. Validation can still fail afterward. |
| `http.request.validation_failed` | Up to eight schema-owned field and rule labels. Unreadable enums can also expose their server-defined allowed values on completion. |
| `hospital.workflow.decision` | A named business decision such as `replayed`, `queue_empty`, `no_patient_due`, `existing_balance`, or `funded`. Check the final response and transaction outcome before treating the action as successful. |
| `hospital.database.operation` | Repository or named operation, read/write/lock classification, elapsed milliseconds, and known outcome. `returned` means the call returned. Spring Data writes can still be pending flush. Counts are from materialized results or existing update return values. Failures can include exception class and SQLSTATE. |
| `hospital.transaction.completed` | Spring's observed `committed`, `rolled_back`, or `unknown` result for a transaction seen at a database call. `durationMs` spans the first observed operation through transaction completion. A committed replay can be read-only or leave existing records intact. |
| `hospital.dependency.completed` | User account lookup, JWKS adapter lookup, or JWT key refresh. The event records the HTTP result or transport failure before payload decoding. Existing error mapping and cache behavior still apply. |
| `http.response.prepared` | A Hospital success envelope was prepared. Read the operation and any allowlisted state or count. HTTP delivery is confirmed separately by the final status. |

Database events represent repository calls, which can encompass several SQL
statements. They are deduplicated by operation for each request, with up to 32
distinct successful calls and four failures. `database.eventsOmitted` counts
repeats and events over the cap. The first call's result is shown for any
repeated operation. A missing count means the application did not already
have one. The logs omit bind values, SQL text, raw exception messages, request
and response bodies, credentials, idempotency values, patient identifiers,
clinical content, and payment instrument details. Existing structured caller
metadata is bounded and self-reported. Clinical audits and financial ledgers
remain the authoritative records for clinical access and money movements.

### Successful reception ticket

A staff request to `POST /api/v1/hospital/outpatient/reception/tickets` creates
a waiting ticket. These abbreviated synthetic events show the safe input,
statement, commit, and HTTP result. Search for `fixture-logging-write`.

```jsonl
{"level":"INFO","correlationId":"fixture-logging-write","event":"http.request.started","http.request.method":"POST","http.route":"UNMATCHED"}
{"level":"INFO","correlationId":"fixture-logging-write","event":"http.request.body_parsed","operation":"OutpatientIntakeController.issue","queue.category":"BHYT"}
{"level":"INFO","correlationId":"fixture-logging-write","event":"hospital.database.operation","operation":"ReceptionQueueStore.issue","database.operationType":"write","outcome":"returned","durationMs":4}
{"level":"INFO","correlationId":"fixture-logging-write","event":"hospital.transaction.completed","operation":"ReceptionService.issue","outcome":"committed","durationMs":11}
{"level":"INFO","correlationId":"fixture-logging-write","event":"http.request.completed","http.route":"/api/v1/hospital/outpatient/reception/tickets","http.response.status_code":201,"durationMs":18,"outcome":"success"}
```

### Rejected ticket retry

The same request ID with a different queue produces `409`. Search for
`fixture-logging-conflict`. The lookup found a ticket and the transaction
rolled back. The completion locates the rejection at the business stage.
The request ID used to detect the conflict stays out of the log.

```jsonl
{"level":"INFO","correlationId":"fixture-logging-conflict","event":"hospital.database.operation","operation":"ReceptionQueueStore.find","database.operationType":"read","outcome":"found","durationMs":1}
{"level":"INFO","correlationId":"fixture-logging-conflict","event":"hospital.transaction.completed","operation":"ReceptionService.issue","outcome":"rolled_back","durationMs":4}
{"level":"INFO","correlationId":"fixture-logging-conflict","event":"http.request.completed","http.route":"/api/v1/hospital/outpatient/reception/tickets","http.response.status_code":409,"errorCode":"OUTPATIENT_REQUEST_CONFLICT","stage":"business","durationMs":8}
```

### INFO logging checklist

1. Use the existing correlation ID and framework-owned W3C trace context.
   Preserve the same context through errors, permitted dispatches, and managed
   dependency clients.
2. Record meaningful success, rejection, and failure stages at INFO. Reuse
   request completion, repository observation, and transaction callbacks.
   Name a business decision explicitly when callers otherwise cannot tell
   which branch ran. Keep server error alerts distinct from completion.
3. Define explicit allowlists for request, query, and response summaries. Use
   server-defined labels, enum values, stable repository methods, and counts
   already available. Add approved structured fields to `StructuredJsonEncoder`.
4. Omit sensitive values, raw exception messages, additional database reads,
   duplicate events, and per-row diagnostics. Preserve audit and ledger
   obligations. Distinguish a returned write from a committed transaction.
5. Verify production JSON with synthetic markers when adding or changing an
   event. Check correlation, routing, level, duration, outcomes, and the
   absence of sensitive values. Exercise the failure path as well as success.

Run the logging and dependency tests from Hospital in PowerShell.

```powershell
.\mvnw.cmd -B -ntp '-Dtest=RequestLoggingFilterTest,RequestLoggingServletTest,StructuredJsonEncoderTest,TracingIntegrationTest,UserServiceClientTest,JwksServiceClientTest' test
```

Set `CLINICAL_INTAKE_TESTS=true` with the dedicated database variables above
to verify the PostgreSQL-backed write, read count, conflict rollback, and
replay. Use a fresh synthetic `clinical_intake_test` database.

```powershell
.\mvnw.cmd -B -ntp '-Dtest=OutpatientIntakeIntegrationTest' test
```

### Verify generated API documentation

After starting Hospital with disposable dependencies, fetch the current
contract and confirm Swagger UI is available. Adjust the origin for the host
port selected in Compose.

```powershell
$hospitalOrigin = 'http://127.0.0.1:8081'
$spec = Invoke-RestMethod "$hospitalOrigin/v3/api-docs"
($spec.paths.PSObject.Properties).Count
Invoke-WebRequest "$hospitalOrigin/swagger-ui/index.html" -UseBasicParsing
```

Compare each method and path, operation ID, bearer requirement, parameters,
success status, and referenced schema with the corresponding controller and
service. Check documented failure conditions against `ErrorCode` and the
exception handler. When an isolated server is unavailable, generate OpenAPI
through the existing MockMvc suite using the Maven wrapper:

```powershell
.\mvnw.cmd -B -ntp '-Dtest=OpenApiDocumentationTest' '-Dhospital.openapi.snapshot=target/hospital-openapi.json' test
```

See the [response notes](API-INDEX.md#generated-openapi-response-notes)
and the [maintenance checklist](java-code-style.md#http-api-documentation-checklist).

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

### Phase 1 intake verification

Run the integration suite with a fresh disposable PostgreSQL database. It
creates its own synthetic rooms, users' Hospital assignments, patients and rates.
The example password only applies to the disposable loopback database.

```powershell
docker run -d --name hospital-intake-test -p 127.0.0.1:55436:5432 -e POSTGRES_PASSWORD=intake_local_fixture -e POSTGRES_DB=clinical_intake_test --tmpfs /var/lib/postgresql/data postgres:17.6
docker exec hospital-intake-test pg_isready -U postgres -d clinical_intake_test
$env:CLINICAL_INTAKE_TESTS = 'true'
$env:CLINICAL_INTAKE_JDBC_URL = 'jdbc:postgresql://127.0.0.1:55436/clinical_intake_test'
$env:CLINICAL_INTAKE_DB_USER = 'postgres'
$env:CLINICAL_INTAKE_DB_PASSWORD = 'intake_local_fixture'
.\mvnw.cmd -B -ntp '-Dtest=OutpatientIntakeIntegrationTest' test
```

Use the additional gates in the test table to run migration and legacy suites
against their own disposable databases. For a live smoke check, follow the
Compose steps above with a new project name, network and loopback ports. Set
`services.hospital-api.image` to a distinct local image tag in the override.
Use the normal User registration and login endpoints to get synthetic bearers.
Activate the synthetic accounts and assign roles only in the isolated User
database. Apply the following in the isolated Hospital database with `psql`.
Supply the STAFF cashier and ADMIN User UUIDs as `cashier_id` and `admin_id`
psql variables. Granting and ending cashier assignments requires an authorized
Hospital database operator. There is no public grant endpoint.

```sql
INSERT INTO outpatient_rooms(id, code, name)
VALUES ('20000000-0000-4000-8000-000000000001', 'DEMO-1', 'Synthetic room 1'),
       ('20000000-0000-4000-8000-000000000002', 'DEMO-2', 'Synthetic room 2'),
       ('20000000-0000-4000-8000-000000000003', 'DEMO-3', 'Synthetic room 3'),
       ('20000000-0000-4000-8000-000000000004', 'DEMO-4', 'Synthetic room 4'),
       ('20000000-0000-4000-8000-000000000005', 'DEMO-5', 'Synthetic room 5');

INSERT INTO outpatient_cashier_assignments(staff_user_id, assigned_by_user_id)
VALUES (:'cashier_id'::uuid, :'admin_id'::uuid);
```

When ending an assignment, set `ended_at` and `ended_by_user_id` on its active
row. Both changes are required together. A new grant creates a new history row.
Schedule the synthetic BHYT and service rates through the ADMIN endpoint and
follow the [authenticated HTTP sequence](API10-MANAGED-OUTPATIENT-INTAKE.md#synthetic-http-sequence).

### Phase 2 room verification

Create a fresh disposable PostgreSQL 17 database named `clinical_room_test`
and set the variables from the test table. Run these commands from Hospital:

```powershell
.\mvnw.cmd -B -ntp '-Dtest=ManagedRoomCareIntegrationTest' test
# Enable the remaining gates on separate disposable databases for this command.
.\mvnw.cmd -B -ntp '-Dtest=ManagedRoomCareIntegrationTest,OutpatientIntakeIntegrationTest,ClinicalSchemaMigrationTest,PostgresStartupTest,OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest,PatientRegistrationIntegrationTest,PatientSearchIntegrationTest' test
```

For live verification, use a fresh Compose project, distinct default network
and loopback ports, and a distinct local Hospital image tag. Check Hospital
readiness and run Flyway validation. Obtain separate User-issued reception
STAFF, cashier STAFF, room STAFF, DOCTOR and ADMIN bearers. Add the following
to the Phase 1 fixtures in the isolated Hospital database.

```sql
INSERT INTO outpatient_room_operator_assignments(room_id, staff_user_id, assigned_by_user_id)
VALUES (:'room_id'::uuid, :'room_staff_user_id'::uuid, :'admin_id'::uuid);

INSERT INTO doctors(external_user_id, license_authority, license_number, given_name)
VALUES (:'doctor_user_id'::uuid, 'SYNTHETIC', 'PHASE2-DEMO', 'Synthetic doctor')
RETURNING id;

INSERT INTO diagnosis_codes(coding_system, system_version, code, description)
VALUES ('SYNTHETIC', '1', 'PHASE2-DEMO', 'Synthetic diagnosis')
RETURNING id;
```

A database operator provisions room grants and can revoke one by setting
both `ended_by_user_id` and `ended_at` on the active row. Use the returned
physician and diagnosis UUIDs in the [Phase 2 HTTP scenario](API11-MANAGED-ROOM-CARE.md#synthetic-checkout).

### Phase 3 ancillary verification

Use a new disposable PostgreSQL 17 database named `clinical_ancillary_test`.
For example, on an unused loopback port:

```powershell
docker run -d --name hospital-ancillary-test -p 127.0.0.1:55441:5432 -e POSTGRES_PASSWORD=ancillary_local_fixture -e POSTGRES_DB=clinical_ancillary_test --tmpfs /var/lib/postgresql/data postgres:17.6
docker exec hospital-ancillary-test pg_isready -U postgres -d clinical_ancillary_test
$env:CLINICAL_ANCILLARY_TESTS = 'true'
$env:CLINICAL_ANCILLARY_JDBC_URL = 'jdbc:postgresql://127.0.0.1:55441/clinical_ancillary_test'
$env:CLINICAL_ANCILLARY_DB_USER = 'postgres'
$env:CLINICAL_ANCILLARY_DB_PASSWORD = 'ancillary_local_fixture'
.\mvnw.cmd -B -ntp '-Dtest=AncillaryWorkflowIntegrationTest' test
```

To include all focused database suites, provision fresh distinct databases
for the other gates in the test table and run:

```powershell
.\mvnw.cmd -B -ntp '-Dtest=AncillaryWorkflowIntegrationTest,ManagedRoomCareIntegrationTest,OutpatientIntakeIntegrationTest,ClinicalSchemaMigrationTest,PostgresStartupTest,OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest,PatientRegistrationIntegrationTest,PatientSearchIntegrationTest' test
```

Use a new isolated Compose project with a separate default network, Hospital
image tag, and unused loopback ports for live testing. Rebuild Hospital, wait
for readiness and run Compose Flyway validation as above. Provision the
synthetic reception, cashier, room staff and physician principals from the
preceding phases. Create two distinct STAFF accounts to perform and verify
ancillary work. An authorized Hospital database operator sets the tariff and
optional BHYT estimate in the existing service catalog and provisions service
grants. Use the following with psql variables for the synthetic account UUIDs:

```sql
INSERT INTO ancillary_services(code, name, service_kind, price_vnd)
VALUES ('SYN-BLOOD', 'Synthetic hemoglobin', 'lab', 60000),
       ('SYN-XRAY', 'Synthetic X-ray', 'imaging', 90000);

INSERT INTO ancillary_staff_assignments(service_id, staff_user_id, can_verify, assigned_by_user_id)
SELECT s.id, grant_row.staff_id, grant_row.can_verify, :'admin_id'::uuid
FROM ancillary_services s
CROSS JOIN (VALUES (:'performer_id'::uuid, false), (:'verifier_id'::uuid, true))
    AS grant_row(staff_id, can_verify)
WHERE s.code IN ('SYN-BLOOD', 'SYN-XRAY');
```

Revoke a grant by setting `ended_by_user_id` and `ended_at` on its active row.
Changes to catalog prices apply to future orders. Keep prior clinical and
financial evidence through the recorded order and approval values.
Follow the [authenticated two-room scenario](API12-MANAGED-ANCILLARY-SERVICES.md#synthetic-two-room-example).

## Phase 4 prescription and finalization verification

Enable the finalization and regression gates using separate disposable
databases. The finalization suite provisions its own synthetic catalog,
physicians, room operator grants, and cashier assignment. For a manual run,
use the prior phase fixtures and add an active medication to that disposable
database:

```sql
WITH category AS (
    INSERT INTO medication_categories(code, name)
    VALUES ('SYNTHETIC-RX', 'Synthetic fixture') RETURNING id
)
INSERT INTO medications(category_id, code, generic_name, dosage_form, strength)
SELECT id, 'SYNTHETIC-DEMO', 'Synthetic demo medication', 'Demo form', 'Demo strength'
FROM category;
```

From the Hospital module, run the gated integration suite and capture Spring's
generated OpenAPI with the application test fixture:

```powershell
.\mvnw.cmd -B -ntp '-Dtest=OutpatientFinalizationIntegrationTest,AncillaryWorkflowIntegrationTest,ManagedRoomCareIntegrationTest,OutpatientIntakeIntegrationTest,ClinicalSchemaMigrationTest,PostgresStartupTest,OutpatientRegistrationIntegrationTest,EncounterStatusIntegrationTest,OpenApiDocumentationTest' '-Dhospital.openapi.snapshot=target/hospital-openapi.json' test
```

Follow the [synthetic Phase 4 sequence](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md#synthetic-sequence)
for an authenticated manual check. The Maven resource path and Compose
Flyway mount both use the parent Hospital migration directory.

### Phase 4.2 verification

Use separate empty PostgreSQL 17 databases `clinical_phase42_test`,
`clinical_intake_test`, and `clinical_schema_test`. For the Phase 4.2 suite,
set `CLINICAL_PHASE42_TESTS=true` and configure `CLINICAL_PHASE42_JDBC_URL`,
`CLINICAL_PHASE42_DB_USER`, and `CLINICAL_PHASE42_DB_PASSWORD`. Enable the
existing intake and database gates above. The schema suite creates synthetic
V20 records before exercising the upgrade through V23. The Phase 4.2 suite
starts with the full migration chain and uses MockMvc with a test JWT decoder
and a User lookup stub.

```powershell
mvn -B -ntp '-Dtest=Phase42IntegrationTest,OutpatientIntakeIntegrationTest,ClinicalSchemaMigrationTest,OpenApiDocumentationTest' '-Dhospital.openapi.snapshot=target/phase42-openapi.json' test
```

For an HTTP walkthrough, reuse the [Phase 1 fixtures](#phase-1-intake-verification).
Configure departments and shifts as ADMIN, then use existing room and doctor
UUIDs with the [Phase 4.2 API guide](API14-RECEPTION-IDENTITY-AND-SCHEDULING.md).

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

`GET /api/v1/hospital/technical/users/{id}` and `GET /api/v1/hospital/technical/jwks` use the USER/ADMIN fallback and are diagnostic routes. The technical user lookup uses different response coercion from doctor eligibility. It has no clinical record ownership check. The current Hospital checkout has no `/api/v1/hospital/technical/authentication` controller. Use a permitted clinical endpoint to check STAFF/DOCTOR authentication. [Technical route inventory](API-INDEX.md#technical-and-operational-discovery)

**Source versus test expectations.** The legacy status OpenAPI documents 503 for saturation of the eight local doctor lookup permits. `UserServiceClientTest.differentiatesAuthoritativeMissingAccountFromOtherDependencyFailures` expects a domain-specific missing-account error, `classifiesEligibilityTimeoutAsUnavailable` expects a 503 classification, and `doesNotCoerceAnActivationStringForEligibility` expects a 502 classification. The actual mappings are in the table above. `OutpatientRegistrationIntegrationTest.refusesUnavailableOrMalformedEligibilityAndOmitsConfirmedMissingAccounts` injects those exceptions through a mock and verifies downstream handling. [Generated response notes](API-INDEX.md#generated-openapi-response-notes)

When diagnosing by correlation ID, check Hospital and User request completions and the matching JWKS request. See [registration validation diagnostics](TROUBLESHOOTING-REGISTRATION.md) and the [integration observability guide](../../observability/README.md).
