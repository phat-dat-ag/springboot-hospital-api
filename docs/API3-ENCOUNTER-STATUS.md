# ENC-001 encounter status changes

`PATCH /api/v1/hospital/encounters/{id}/status` accepts a User-issued bearer
JWT and an expected state on a legacy encounter. Send the exact current state
supplied by an encounter read. The server supplies the event instant. For a
managed room use [its dedicated lifecycle routes](API11-MANAGED-ROOM-CARE.md#assignment-and-room-status-routes).

| Expected state | Target state | Actor |
| --- | --- | --- |
| scheduled | arrived | STAFF |
| scheduled | cancelled | STAFF |
| arrived | cancelled | STAFF |
| arrived | in_progress | Currently assigned DOCTOR |
| in_progress | completed | Currently assigned DOCTOR with all completion prerequisites |

ADMIN, USER and PATIENT receive 403. STAFF and DOCTOR receive 403 when they
request an action assigned to the other role. An admitted caller receives
409 for an unsupported transition. Cancelled, completed and entered-in-error records stay
unchanged. Cancellation after examination starts is forbidden.

~~~http
PATCH /api/v1/hospital/encounters/11111111-1111-4111-8111-111111111111/status
Authorization: Bearer <STAFF access token>
Content-Type: application/json

{"expectedStatus":"scheduled","status":"arrived"}
~~~

To cancel, send status cancelled and a nonblank reason of at most 1,000
characters. Leading and trailing whitespace are trimmed. To start, send
expectedStatus arrived and status in_progress with the assigned doctor's
access token.

To complete, send the following in Swagger with the assigned DOCTOR token.
The server supplies endedAt.

~~~json
{"expectedStatus":"in_progress","status":"completed"}
~~~

Under the encounter lock, completion checks for a valid start time, a signed
assessment, exactly one active primary diagnosis, and a separate nonblank
clinical conclusion. Missing clinical prerequisites return 409 with code
ENCOUNTER_SIGNED_ASSESSMENT_REQUIRED, ENCOUNTER_PRIMARY_DIAGNOSIS_REQUIRED,
or ENCOUNTER_CONCLUSION_REQUIRED. The first unmet check is returned.
[Conclusion API and examples](API8-ENCOUNTER-DIAGNOSES.md)

A successful 200 retains the existing APIResponse data fields id, patientId,
status, startedAt, endedAt and updatedAt. Nullable timestamps are omitted
under the existing serialization configuration. The [workflow detail
endpoint](API6-ENCOUNTER-WORKFLOW.md) exposes arrivedAt from the committed
arrival history, with no separate arrival column.

| Status | Meaning |
| --- | --- |
| 400 | Malformed UUID/body, validation failure, missing cancellation reason, `USER_INVALID_RESPONSE`, or `USER_INVALID_ROLE` |
| 401 | Missing or invalid authentication or unusable JWT subject |
| 403 | Disallowed role or action, or unusable doctor identity |
| 404 | Encounter absent or outside the verified doctor's assignment |
| 409 | Expected state changed, transition disallowed, patient inactive, doctor license ineligible, or lock busy |
| 500 | Persistence failed and the change rolled back, or doctor verification encountered an upstream HTTP/transport failure |
| 503 | Hospital's doctor verification permits are saturated during an assigned-doctor transition |

Caller-facing codes include `ENCOUNTER_REASON_REQUIRED`, `ENCOUNTER_STATUS_CONFLICT`, `ENCOUNTER_TRANSITION_NOT_ALLOWED`, `ENCOUNTER_PATIENT_INACTIVE`, `ENCOUNTER_DOCTOR_UNAVAILABLE`, `ENCOUNTER_LOCK_CONFLICT`, and `ENCOUNTER_START_REQUIRED`. On a stale state or lock conflict, re-read the encounter before retrying the transition. For `503 DOCTOR_ACCOUNT_UNAVAILABLE`, retry after the local lookup load subsides. The generated OpenAPI describes the current mapping for bindable malformed User replies (400), HTTP or transport failures (500), and local lookup saturation (503). [User lookup mappings and test expectations](DEVELOPMENT.md#authentication-and-user-lookup-failures)

Before taking row locks, Hospital maps the authenticated User UUID to an
active doctor profile and asks User Service whether the account is currently
active with role DOCTOR. The profile and assignment are rechecked under lock.
Starting an examination requires a valid clinic-day license when expiry is
recorded. Missing expiry is accepted. Locks are taken in encounter, patient,
then doctor order. The status, history and clinical audit share one transaction.
Failure rolls back all writes. Arrival is recorded in history, and examination
start also sets startedAt. Operational logs record a successful transition
after commit and omit patient/encounter IDs and free text. User account
eligibility remains a point-in-time check.

See the [P03 workflow contract](API6-ENCOUNTER-WORKFLOW.md) for the queues,
detail fields, and test instructions.
