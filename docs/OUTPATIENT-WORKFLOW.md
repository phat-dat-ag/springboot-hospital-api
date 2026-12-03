# Outpatient workflow and API index

The current backend runs an outpatient encounter with one assigned doctor. STAFF handles check-in and reception. The assigned DOCTOR starts care, records clinical information, and finalizes the encounter. Read scope and write eligibility are separate checks. See [development and troubleshooting](DEVELOPMENT.md#authentication-and-user-lookup-failures) for dependency failures and the [database reference](DATABASE.md) for ownership and constraints.

## Integrate with the current API

Use the User API to obtain an access token. Send it as an `Authorization: Bearer …` header and use `Content-Type: application/json` for requests with JSON bodies. Hospital uses the user-token JWKS owner and applies route and resource rules in addition to validating the bearer. The actor's `sub` must be a UUID. Role 3 is STAFF and role 4 is DOCTOR. ADMIN does not inherit clinical permissions. The clinical controllers return an `APIResponse` with results under `data`. Use the returned IDs for later operations. Business and validation errors normally carry a top-level `code`; Spring Security 401/403 responses can have a different format. Dev OpenAPI is at `/v3/api-docs` and Swagger UI at `/swagger-ui/index.html`. Use the linked contracts and the [failure guide](DEVELOPMENT.md#authentication-and-user-lookup-failures) when an annotation differs from source.

| Operation | HTTP path | Access | Contract and examples |
| --- | --- | --- | --- |
| Register chart | `POST /api/v1/hospital/patients` | STAFF | [Patient registration](API1-PATIENT-REGISTRATION.md) |
| Search active charts | `GET /api/v1/hospital/patients` | STAFF | [Patient search](API2-PATIENT-SEARCH.md) |
| Verify demographics | `GET /api/v1/hospital/patients/{id}` | STAFF | [Patient demographics](API4-PATIENT-DEMOGRAPHICS.md) |
| Select doctor | `GET /api/v1/hospital/doctors` | STAFF | [Doctor eligibility and pagination](API5-OUTPATIENT-REGISTRATION.md) |
| Register encounter | `POST /api/v1/hospital/encounters` | STAFF | [Encounter registration and idempotency](API5-OUTPATIENT-REGISTRATION.md) |
| Read reception queue | `GET /api/v1/hospital/encounters` | STAFF | [Workflow reads](API6-ENCOUNTER-WORKFLOW.md) |
| Read assigned queue | `GET /api/v1/hospital/encounters/assigned` | DOCTOR | [Workflow reads](API6-ENCOUNTER-WORKFLOW.md) |
| Read encounter | `GET /api/v1/hospital/encounters/{id}` | STAFF or assigned DOCTOR | [Workflow detail](API6-ENCOUNTER-WORKFLOW.md#workflow-details) |
| Arrive, start, cancel, complete | `PATCH /api/v1/hospital/encounters/{id}/status` | STAFF for arrival and pre-start cancellation, assigned DOCTOR for start and completion | [Status payload and transitions](API3-ENCOUNTER-STATUS.md) |
| Record/list vital sets | `POST` / `GET /api/v1/hospital/encounters/{id}/vitals` | Assigned DOCTOR | [Vitals](API7-CLINICAL-DOCUMENTATION.md#record-vitals) |
| Create/list assessment notes | `POST` / `GET /api/v1/hospital/encounters/{id}/notes` | Assigned DOCTOR | [Draft and review](API7-CLINICAL-DOCUMENTATION.md#draft-review-and-sign) |
| Read/edit note | `GET` / `PATCH /api/v1/hospital/encounters/{id}/notes/{noteId}` | Assigned DOCTOR; author-owned draft to edit | [Note revisions](API7-CLINICAL-DOCUMENTATION.md#draft-review-and-sign) |
| Sign assessment | `POST /api/v1/hospital/encounters/{id}/notes/{noteId}/signature` | Assigned authoring DOCTOR | [Signature and revision checks](API7-CLINICAL-DOCUMENTATION.md#draft-review-and-sign) |
| Search diagnosis catalog | `GET /api/v1/hospital/diagnosis-codes` | Verified DOCTOR with a linked profile | [Diagnosis codes](API8-ENCOUNTER-DIAGNOSES.md) |
| Record/list diagnoses | `POST` / `GET /api/v1/hospital/encounters/{id}/diagnoses` | Assigned DOCTOR | [Primary and duplicate diagnosis rules](API8-ENCOUNTER-DIAGNOSES.md) |
| Store the conclusion | `PUT /api/v1/hospital/encounters/{id}/conclusion` | Assigned DOCTOR | [Conclusion payload](API8-ENCOUNTER-DIAGNOSES.md#record-the-separate-conclusion) |
| Read completed patient visits | `GET /api/v1/hospital/patients/{id}/encounters` | DOCTOR, scoped to assigned completed visits | [Patient visit history](API9-PATIENT-VISIT-HISTORY.md#patient-visit-history) |
| Read encounter status timeline | `GET /api/v1/hospital/encounters/{id}/status-history` | Assigned DOCTOR | [Status history](API9-PATIENT-VISIT-HISTORY.md#encounter-status-history) |

Route rules live in [UserSecurityConfig](../src/main/java/com/hospitalmanagement/hospital/security/config/UserSecurityConfig.java). See [EncounterRegistrationStore](../src/main/java/com/hospitalmanagement/hospital/encounter/repository/EncounterRegistrationStore.java) for replay and transaction boundaries, [EncounterStatusServiceImpl](../src/main/java/com/hospitalmanagement/hospital/encounter/service/impl/EncounterStatusServiceImpl.java) for transition and completion guards, and [ClinicalDocumentationService](../src/main/java/com/hospitalmanagement/hospital/encounter/clinical/service/ClinicalDocumentationService.java) for assigned-doctor scope and clinical auditing.

## Walk through a synthetic visit

Use an isolated environment. Start with current STAFF and DOCTOR accounts, a local doctor profile linked to that active DOCTOR account, and an active diagnosis catalog entry. The database migrations do not populate those fixtures. The API has no doctor provisioning or diagnosis catalog maintenance endpoint.

1. **STAFF** registers a patient with `{"medicalRecordNumber":"DEMO-001","givenName":"Example"}` or searches for an existing active chart by MRN. Use the returned patient UUID. Optionally verify demographics before opening the encounter.
2. **STAFF** selects a doctor and registers the encounter using the local doctor UUID. Send a new `Idempotency-Key` and a body such as `{"patientId":"<patient-uuid>","doctorId":"<doctor-profile-uuid>","chiefComplaint":"Synthetic visit"}`. Omitting `scheduledAt` registers a walk-in. Keep the key and payload together when retrying an uncertain create.
3. **STAFF** marks arrival with `{"expectedStatus":"scheduled","status":"arrived"}`. **DOCTOR** opens the assigned queue and starts the visit with `{"expectedStatus":"arrived","status":"in_progress"}`. To cancel before start, STAFF sends `status=cancelled`, the current `expectedStatus`, and a nonblank `reason`. On a stale status, re-read before choosing the next action.
4. **DOCTOR** can record `{"measurements":{"heartRateBpm":72}}`. Create an assessment with `{"content":"Synthetic assessment."}`, review it, and sign with `{"expectedRevision":"<revision from the reviewed response>"}`. Use the latest returned revision after any edit.
5. **DOCTOR** records `{"diagnosisCodeId":"<active-catalog-uuid>","primary":true}` and stores a separate `{"conclusion":"Synthetic visit concluded."}`.
6. **DOCTOR** completes with `{"expectedStatus":"in_progress","status":"completed"}`. A valid start, signed assessment, exactly one active primary diagnosis, and nonblank conclusion are required. Vitals are optional. Use patient visit history to find the completed visit and encounter detail to review the conclusion.

## Planned Next.js and multi-clinic workflow

The planned frontend is Next.js. The existing API supports check-in, an encounter with one assigned doctor, charting within that encounter, a final conclusion, and completion by the assigned doctor. The flow above can guide integration with those features. Browser deployment, cross-origin access, and how the frontend stores or refreshes tokens still need a deployment decision and verification.

The product direction is one hospital visit with care across multiple clinics. Each clinic should update the chart and be identifiable on its prescriptions. The last clinic should finalize the visit with a final clinical conclusion, and hospital charges should be available. This checkout has no clinic routing or handoff workflow, clinic-attributed prescription API, clinic-scoped chart policy, or hospital charge API. Existing prescription tables do not expose clinical prescribing through HTTP.

Open decisions include how a visit is subdivided, who can refer or accept a transfer, how clinics share or edit prior entries, which clinic can finalize, how earlier clinic work affects finalization, what permits reopening, and how prescription provenance is recorded. Charging still needs product decisions on pricing, adjustments, coverage, payment, and reconciliation. This direction does not define endpoints, permissions, or a schema.

## Design and verification history

The [learning plan](API-LEARNING-PLAN.md), [early API roadmap](HOSPITAL_API_DEVELOPMENT_ROADMAP.md), [outpatient readiness assessment](HOSPITAL_OUTPATIENT_DEMO_READINESS.md), [P00 decisions](HOSPITAL_P00_IDENTITY_AND_WORKFLOW_DECISIONS.md), and [P02 implementation record](HOSPITAL_P02_IMPLEMENTATION_STATUS.md) retain earlier proposals and results. The linked endpoint guides above describe the current contract.
