# Outpatient workflow

Use the [Hospital API integration guide](API-INDEX.md) for the generated
contract, authentication, and frontend integration steps.

Managed outpatient intake supports three reception lanes, multi-room registration,
an upfront examination payment and room tickets. STAFF handles reception, an
assigned cashier confirms payment, and ADMIN schedules rates. The existing
single-doctor workflow continues to support clinical care and chart history for
compatibility encounters. See the [outpatient data model](OUTPATIENT-DATA-MODEL.md)
and [development guide](DEVELOPMENT.md).

## Managed reception and upfront payment

1. STAFF issues an anonymous reception ticket and calls the next waiting ticket
   in the selected lane.
2. The claimant identifies the patient using the existing patient APIs, selects
   one payment category and registers the requested rooms. The visit can be
   reviewed while it awaits payment. Each selected room has one scheduled
   encounter with no physician assignment.
3. An assigned STAFF cashier reviews the server quote and confirms payment.
   Hospital posts the payment, creates one waiting ticket per room, and marks
   the reception ticket served in one transaction.
4. The registrar or cashier retrieves the paid visit and its ticket summary.
   The patient can attend the registered rooms in any order. Room STAFF call
   and check in the patient, assign an eligible physician, and can record a
   patient-requested skip before care begins.
5. The assigned physician starts and charts in each room. Room staff
   can recover a missed ticket at its original queue and number. The
   [room care guide](API11-MANAGED-ROOM-CARE.md) covers both workflows.
6. When the physician orders ancillary work for a started room, the cashier
   reviews the visit balance and approves the specific orders. Assigned
   ancillary staff record actual work start, perform the work, enter a result and have a distinct
   verifier publish it. Required results gate completion of the ordering room.
   See the [ancillary workflow](API12-MANAGED-ANCILLARY-SERVICES.md).
7. If the room needs a prescription, the assigned physician drafts and signs
   it while care is in progress. Drafts must be signed or discarded before
   the room completes or is skipped.
8. Complete each room, skip it before care begins, or record departure
   after care starts. Cancel refused orders that never began. Finish and verify
   orders whose work began. The doctor of the latest completed room signs
   the overall conclusion. If no room completed, the doctor of the latest
   departure room signs. See the
   [finalization guide](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md).
9. The assigned cashier reviews the ledger and settles the balance. If all
   rooms were skipped before care, the cashier closes the visit
   administratively and settles the refund. See the
   [settlement guide](API15-CASHIER-SETTLEMENT.md).
10. The patient can purchase any current signed prescriptions independently.
    Assigned pharmacy staff review and dispense each chosen prescription
    in full. See the [pharmacy guide](API16-PHARMACY-PURCHASE.md).

The [Phase 1 API guide](API10-MANAGED-OUTPATIENT-INTAKE.md) has exact routes,
roles, statuses, errors and a synthetic request sequence.

## Integrate with patient and compatibility encounter APIs

Follow the [authentication and response guide](API-INDEX.md#authentication-and-response-handling). The table shows which shared and legacy routes support the existing compatibility workflow.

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
| Read or store the conclusion | `GET` / `PUT /api/v1/hospital/encounters/{id}/conclusion` | Assigned DOCTOR | [Conclusion payload](API8-ENCOUNTER-DIAGNOSES.md#record-the-separate-conclusion) |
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

## Legacy route inventory and retirement

| Legacy surface | Managed counterpart and retirement condition |
| --- | --- |
| `POST /api/v1/hospital/encounters` | Managed paid intake now progresses through room care, finalization, and a signed visit detail for one or several rooms. It still requires the reception and payment workflow and uses a different replay identifier. Legacy callers retain encounter registration and replay. |
| `GET /api/v1/hospital/encounters` and `GET /api/v1/hospital/encounters/assigned` | Room-specific queues, the current ticket, and visit progress cover Phase 2. Verify a replacement for the legacy cross-room assigned worklist before retiring it. |
| `GET /api/v1/hospital/encounters/{id}` and `PATCH /api/v1/hospital/encounters/{id}/status` | Visit progress and room arrival, start, completion, skip and departure cover managed care. Compatibility encounter detail and transitions stay available to existing callers. |
| `GET /api/v1/hospital/patients/{id}/encounters` and `GET /api/v1/hospital/encounters/{id}/status-history` | The signed managed detail is available at `GET /api/v1/hospital/outpatient/visits/{visitId}/finalization`. It is signer-scoped and indexed by visit, so it does not replace the patient-wide legacy list or encounter timeline. |
| `GET /api/v1/hospital/doctors`, patient APIs, vitals, notes, diagnoses and conclusion | Shared catalog, identity and chart capabilities continue to support current callers. |

External callers of compatibility registration and queue or history contracts
have yet to be inventoried. Confirm replacement coverage and consumer migration
before announcing removal. Preserve historical records and their identifiers.

## Planned Next.js and multi-clinic workflow

The planned frontend is Next.js. The paid intake view provides room ticket
numbers and display labels for reception and printing. The separate
single-encounter flow above covers the compatibility charting experience.
Browser deployment, cross-origin access, and token storage and refresh still
need a deployment decision and verification.

The database supports multiple room registrations in one visit, independent queues, room-level findings and prescriptions, ancillary authorization, clinical finalization, cashier reconciliation, and separate pharmacy sales. The [backend handoff](OUTPATIENT-DATA-MODEL.md#backend-handoff) lists the workflow APIs and policy decisions for later phases.

## Design and verification history

The [learning plan](API-LEARNING-PLAN.md), [early API roadmap](HOSPITAL_API_DEVELOPMENT_ROADMAP.md), [outpatient readiness assessment](HOSPITAL_OUTPATIENT_DEMO_READINESS.md), [P00 decisions](HOSPITAL_P00_IDENTITY_AND_WORKFLOW_DECISIONS.md), and [P02 implementation record](HOSPITAL_P02_IMPLEMENTATION_STATUS.md) retain earlier proposals and results. The linked endpoint guides above describe the current contract.
