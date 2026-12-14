# Hospital API integration guide

In the default Compose setup, configure the frontend's Hospital base URL as
`http://127.0.0.1:8081`. It uses `HOSPITAL_API_HOST_PORT` when overridden. For
other environments use the configured Hospital origin. API paths in the
guides start at that origin.

| Tool | Default local URL |
| --- | --- |
| Swagger UI | [Open Swagger UI](http://127.0.0.1:8081/swagger-ui/index.html) |
| OpenAPI JSON | [Download the generated contract](http://127.0.0.1:8081/v3/api-docs) |

Swagger UI and OpenAPI are available without a token when enabled. Use the
operation ID in the OpenAPI JSON to find the request and response schemas
referenced by that operation. For example, open
[the compatibility encounter status operation](http://127.0.0.1:8081/swagger-ui/index.html#/encounter-status-controller/changeStatus).

## Authentication and response handling

- Obtain a user access token through User Service and send `Authorization:
  Bearer <access-token>` to Hospital. Hospital verifies the issuer, signature
  and expiry. Use an account with a UUID subject and the role required by the
  route. The role values are `USER` 1, `PATIENT` 2, `STAFF` 3, `DOCTOR` 4, and
  `ADMIN` 5. Roles have no inheritance.
- Use `Content-Type: application/json` when sending a JSON body. A route with
  no body can be called without this header. Use the resource IDs returned by
  Hospital. Account, patient, doctor profile, visit, encounter, room and ticket
  UUIDs identify different resources.
- Cashier, room, ancillary service and physician access depends on active
  Hospital assignments. Use the feature guides for the resource checks. On
  `401`, recover authentication through User. On `403`, check role and
  assignment. A scoped `404` can also indicate insufficient resource access.
- Read `data` for successful clinical responses. `204` has no body. A business
  error reports a top-level `code`, and validation can include `error.details`.
  Null envelope fields are omitted. Spring Security can return a bodyless
  `401` or `403`, so branch on HTTP status before parsing optional JSON.
- Treat timestamps as ISO-8601 instants and `YYYY-MM-DD` queue dates as dates in
  the clinic timezone. VND amounts are whole integers. Use returned revisions,
  tokens, and cursors as-is. Keep the same filters when following a cursor.
- Treat clinical reads and their results as private. Honor `Cache-Control:
  no-store` on protected responses. In a Next.js server-side integration, pass
  the current user's bearer and use `cache: 'no-store'` for patient and clinical
  requests. Browser cross-origin access depends on deployment configuration.

Example application error for a cashier confirmation, with a synthetic timestamp:

```json
{
  "success": false,
  "code": "OUTPATIENT_QUOTE_STALE",
  "message": "Retrieve the visit and review its current examination quote",
  "meta": { "timestamp": "2026-12-04T04:00:00Z" }
}
```

Use `code` to choose the next action. The message is human-readable. The
feature guides specify which writes can be replayed and which require a refresh
first. There is no general promise that a timed-out POST can be sent with a new key.

## Outpatient screen entry points

Paths are relative to `/api/v1/hospital/outpatient`. Use a User-issued bearer.

For signed-in patients, use the [Patient Portal read API](API18-PATIENT-PORTAL.md).

For the signed-in staff member's workspace eligibility, see
[`GET /workspace-grants`](API11-MANAGED-ROOM-CARE.md#reception-and-room-queue-routes).

| Screen | Starting request | Next action |
| --- | --- | --- |
| Reception | `GET /reception/tickets?queue=NON_BHYT` with a STAFF bearer | Call a ticket, identify the patient, and register the visit. The patient can present their hospital MRN at cashier and pharmacy. [Intake guide](API10-MANAGED-OUTPATIENT-INTAKE.md) |
| Cashier | `POST /cashier/visits/lookup` with the exact MRN and an active cashier assignment | Use the returned `visitId` and available reviews to open examination payment, ancillary finance, or settlement. [Cashier lookup](API15-CASHIER-SETTLEMENT.md#find-open-visits) |
| Room operator | `GET /rooms`, then `GET /rooms/{roomId}/tickets` with an active room grant | Call the ticket, assign the doctor, and record arrival. [Room guide](API11-MANAGED-ROOM-CARE.md) |
| Doctor | `GET /room-encounters/assigned` with an eligible linked doctor account | Use `encounterId` for care and the chart. Use `ticket.visitId` for visit progress, result readback, and finalization. [Managed assignments](API11-MANAGED-ROOM-CARE.md#assigned-managed-rooms) |
| Ancillary operator or verifier | `GET /ancillary/service-grants` with a STAFF bearer | Use a returned `serviceId` to open the worklist. `canVerify` indicates verification permission. [Service grants](API12-MANAGED-ANCILLARY-SERVICES.md#discover-your-services) |
| Pharmacy | `POST /pharmacy/visits/lookup` with the exact MRN and an active pharmacy assignment | Open the returned settled `visitId` to list signed prescriptions. [Pharmacy lookup](API16-PHARMACY-PURCHASE.md#find-a-settled-visit) |

## Supported workflow order

| Step | Implementation guide |
| --- | --- |
| 1. Issue and call a reception ticket. Search for the patient or register a chart. | [Managed intake](API10-MANAGED-OUTPATIENT-INTAKE.md#synthetic-http-sequence), [patient search](API2-PATIENT-SEARCH.md), [registration](API1-PATIENT-REGISTRATION.md), [demographics](API4-PATIENT-DEMOGRAPHICS.md) |
| 2. Select rooms, review the quote, confirm payment and read room tickets. | [Managed intake](API10-MANAGED-OUTPATIENT-INTAKE.md#review-and-confirmation) |
| 3. Recover missed tickets as needed. Call a room ticket, assign an eligible doctor, check the patient in and start the examination. | [Room care](API11-MANAGED-ROOM-CARE.md#synthetic-checkout), [doctor selection](API5-OUTPATIENT-REGISTRATION.md#get-apiv1hospitaldoctors) |
| 3a. Pause a room while awaiting results and resume it after another room's examination. | [Pause and resume](API11-MANAGED-ROOM-CARE.md#pause-for-results-and-resume) |
| 4. Chart in the selected room. Sign any room prescriptions and verify required ancillary results. | [Charting](API7-CLINICAL-DOCUMENTATION.md), [diagnosis and conclusion](API8-ENCOUNTER-DIAGNOSES.md), [prescriptions](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md#room-prescriptions), [ancillary workflow](API12-MANAGED-ANCILLARY-SERVICES.md#synthetic-two-room-example) |
| 5. Complete each room, skip it before care begins, or record that the patient left during care. | [Room outcomes](API11-MANAGED-ROOM-CARE.md#assignment-and-room-status-routes), [departure request](API11-MANAGED-ROOM-CARE.md#patient-leaves-after-care-starts) |
| 6. Review the signed prescriptions, room outcomes and verified results. Have the responsible physician sign and read the overall conclusion. | [Room prescriptions and visit finalization](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md) |
| 7. Review and settle the balance. Use administrative closure if all rooms were skipped before care. | [Cashier settlement](API15-CASHIER-SETTLEMENT.md) |
| 8. If the patient chooses to buy medication, review and dispense each chosen prescription in full. | [Pharmacy purchase and dispensing](API16-PHARMACY-PURCHASE.md) |

Managed visits use this workflow for one or several rooms. Prescribe while the
room is in progress, and resolve drafts before closing it. Completion closes
one room at a time. See the
[workflow overview](OUTPATIENT-WORKFLOW.md) for transitions and dependencies.

Phase 4.2 adds [reception patient identification, lane numbering, and doctor
scheduling](API14-RECEPTION-IDENTITY-AND-SCHEDULING.md).

## Legacy one-room compatibility

Existing clients can use the [legacy visit walkthrough](OUTPATIENT-WORKFLOW.md#walk-through-a-synthetic-visit).
It links to [legacy registration](API5-OUTPATIENT-REGISTRATION.md#post-apiv1hospitalencounters),
[queues and detail](API6-ENCOUNTER-WORKFLOW.md), [status transitions](API3-ENCOUNTER-STATUS.md),
and [history](API9-PATIENT-VISIT-HISTORY.md). Patient APIs, doctor selection,
diagnosis search, vitals, notes, diagnoses and the encounter conclusion are
shared. Managed charts use the room encounter UUID with their own assignment
and state checks. Use managed visit progress for managed room status.

## Technical and operational discovery

The [administrator operational access API](API17-ADMIN-OPERATIONAL-ACCESS.md)
manages outpatient grants and existing doctor profile links for User accounts.

These endpoints support infrastructure and integration work. They are outside
the frontend clinical workflow. See the [development guide](DEVELOPMENT.md).

| Route | Use and access |
| --- | --- |
| `GET /api/v1/hospital/technical/users/{id}` | `USER` or `ADMIN` bearer. Proxies User lookup using the User account UUID. Success is the User wrapper with `user`, without the Hospital clinical envelope. |
| `GET /api/v1/hospital/technical/jwks` | `USER` or `ADMIN` bearer. Returns downstream public keys under `data.keys`. Hospital validates incoming tokens against its configured JWKS owner, independently of this adapter. |
| `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Public health probes on the application listener when exposed. |
| `GET /actuator/prometheus` | Scrape from the private metrics listener when enabled. The application listener denies this path. |
| `GET /v3/api-docs`, `/v3/api-docs/swagger-config`, `/swagger-ui.html`, `/swagger-ui/**` | Generated API metadata and Swagger UI resources, when enabled. |

The generated spec includes the two technical adapters for existing consumers.
Actuator, Swagger resources, framework error handling, and implicit HEAD/OPTIONS
handling are outside the business operation inventory. HEAD has no response
body and uses the configured route security rules.

## Generated OpenAPI response notes

The generated inventory has **96 paths and 114 operations**. Use the feature
guides alongside the generated schemas when interpreting response lists.

| Contract note | Actual behavior to handle |
| --- | --- |
| The generated `bearerAuth` requirement identifies the credential type. | Security configuration also enforces route roles, and Hospital checks the relevant actor-to-resource relationship. For example, a STAFF token alone cannot authorize ancillary work. Follow the permission rules in the feature guides. |
| Doctor lookup responses now document 400, 500 and 503. | Bindable invalid User replies yield `400 USER_INVALID_RESPONSE` or `400 USER_INVALID_ROLE`. HTTP errors, timeouts and transport or decoding exceptions map to `500 INTERNAL_SERVER_ERROR`. `503 DOCTOR_ACCOUNT_UNAVAILABLE` is reachable when Hospital's lookup permits are exhausted. [Verification details](DEVELOPMENT.md#authentication-and-user-lookup-failures) |
| Managed create responses distinguish creation and replay. | Ticket issuance, visit registration, examination payment, ancillary order creation and ancillary authorization return 201 on first success and 200 on committed replay. Rate scheduling returns 201. |
| Empty queue responses have no content schema. | Reception calls and room calls return 204 when no waiting ticket is eligible. The room current-ticket endpoint returns 204 when no ticket is serving. |
| Successful reads include diagnosis search, diagnosis list, conclusion and legacy history. | These operations return 200, including for an empty page or an unset conclusion. |
| Documented application errors reference the failure envelope. | Read the top-level `code` and optional `error.details` if a body is present. Security filter 401 and 403 responses can be empty. The feature guides list stable business errors and retry rules. |
| Managed payment, order creation and approval require `Idempotency-Key`. | OpenAPI records the current `500 INTERNAL_SERVER_ERROR` when that header is absent. Legacy registration validates an omitted key in its service and returns 400. |
