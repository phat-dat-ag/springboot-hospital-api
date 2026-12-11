# Managed outpatient room care

Phase 2 uses the same paid managed visit for one room or several. Obtain the
room encounter and ticket UUIDs from the paid intake response. Start with the
[Phase 1 intake API](API10-MANAGED-OUTPATIENT-INTAKE.md).

## Reception and room queue routes

For workspace navigation, call `GET /api/v1/hospital/outpatient/workspace-grants`
with a User-issued STAFF bearer. It takes no inputs and reads only the caller's
assignments. It returns HTTP 200 and `Cache-Control: no-store` even when all
three flags are false. Each flag reflects the existence of a corresponding
room operator, cashier or pharmacy assignment whose `ended_at` is null.
Use the returned flags for navigation. Workflow endpoints continue to check
the relevant assignment and resource on each request. This lookup makes no
changes. Missing or invalid authentication returns 401 and other roles receive
403.

```json
{
  "success": true,
  "data": {
    "roomCoordination": true,
    "cashier": false,
    "pharmacy": false
  }
}
```

Paths in this table are relative to `/api/v1/hospital/outpatient`. Successful
body responses use the Hospital envelope and `Cache-Control: no-store`.

| Method and path | Authorization | Request and success |
| --- | --- | --- |
| `POST /reception/tickets/{ticketId}/miss` | STAFF who claimed the ticket | Send `{"expectedChangedAt":"<ticket.changedAt>"}`. Returns 200 and the missed ticket. |
| `POST /reception/tickets/{ticketId}/recover` | Same STAFF claimant | Send the missed ticket's `expectedChangedAt`. Returns 200 and the original ticket in serving state. |
| `GET /rooms/{roomId}/tickets` | STAFF with an active grant for this room | Returns 200 with waiting, missed, paused and serving tickets in the selected clinic date. |
| `GET /rooms/{roomId}/tickets/current` | Assigned room STAFF | Returns 200 or 204 when there is no current service. Includes an ongoing service started on an earlier clinic date. |
| `GET /rooms/{roomId}/tickets/{ticketId}` | Assigned room STAFF | Returns 200 with the specific ticket, including its original date, number and state. |
| `POST /rooms/{roomId}/calls` | Assigned room STAFF | Send `{"requestId":"<new-uuid>"}`. Returns 200 with the next waiting ticket, or 204 when none are eligible. |
| `POST /rooms/{roomId}/tickets/{ticketId}/miss` | Assigned room STAFF | Send the serving ticket's `expectedChangedAt`. Returns 200 with the missed ticket. |
| `POST /rooms/{roomId}/tickets/{ticketId}/recover` | Assigned room STAFF | Send the missed ticket's `expectedChangedAt`. Returns 200 with the original ticket in serving state. |

Room lists take optional `date=YYYY-MM-DD` in the configured clinic calendar
(default today), `after` as the previous `nextCursor` (default `0`), and `size`
from 1 through 100 (default 20). Calls select the lowest numbered eligible waiting ticket for the current
clinic date. Reception priority does not change room queue ordering. Room
ticket access requires the original paid room allocation and active examination
payment. Queue responses carry operational identifiers and omit patient
identifiers and clinical content.

A room holds one serving ticket at a time. The ordinary call moves the lowest
`waiting` number to `serving`. When the patient is absent before arrival, mark
`serving → missed`. Group tickets by `status` to display regular waiting
numbers 13, 14 and 15 alongside passed numbers 7, 10 and 12, for example.
Staff can recover any single returned patient from the missed group. The
original number and encounter are retained. The room must be vacant and the
patient must have no arrived or in-progress room elsewhere. The operator then
confirms arrival through the usual route. Served and cancelled tickets remain
readable by ID and are excluded from the active list. Get the new `changedAt`
before attempting another ticket transition.

For example, if an assigned operator recovers room ticket 7, the 200 response
can look like this. Use `encounterId` for room assignment and clinical work.

```json
{
  "success": true,
  "data": {
    "id": "30000000-0000-4000-8000-000000000001",
    "visitId": "30000000-0000-4000-8000-000000000002",
    "encounterId": "30000000-0000-4000-8000-000000000003",
    "roomId": "30000000-0000-4000-8000-000000000004",
    "clinicDate": "2026-12-04",
    "number": 7,
    "status": "serving",
    "changedAt": "2026-12-04T04:10:00Z"
  },
  "meta": { "timestamp": "2026-12-04T04:10:00Z" }
}
```

At reception, the original claimant can mark a called ticket missed before
registration and recover it when their desk is available. Other staff receive
403. Once registration links the ticket to a visit, that ticket follows the
intake and payment lifecycle through `served`. Recovery does not transfer the
claim. The original claimant must resume reception. The active lane includes
missed tickets and excludes completed service.

A repeated successful room call with the same actor, room and request UUID
returns the original ticket with its current state. An empty call consumes no
ID. Reusing a committed request UUID with another actor or room returns 409.
A duplicate or stale miss/recovery returns 409. Re-read the ticket to determine
whether the first action committed. Changes retain the original ticket number,
clinic date, actor and append-only event history.

## Assignment and room status routes

Paths below are relative to `/api/v1/hospital/outpatient`.

| Method and path | Authorization | Request and success |
| --- | --- | --- |
| `PUT /room-encounters/{encounterId}/physician` | STAFF with an active grant for the encounter's physical room | `{"doctorId":"<Hospital doctor UUID>","expectedUpdatedAt":"<room.updatedAt>"}` returns 200 with current room progress. |
| `POST /room-encounters/{encounterId}/arrival` | Assigned room STAFF | Empty body. A serving ticket with a scheduled encounter becomes arrived. |
| `POST /room-encounters/{encounterId}/start` | Currently assigned, eligible DOCTOR | Empty body. An arrived encounter with a serving ticket becomes in progress. |
| `POST /room-encounters/{encounterId}/pause` | Currently assigned, eligible DOCTOR | Send `{"orderIds":["<same-room-order-uuid>"]}` with 1–50 distinct order IDs including a pending result. Returns 200 with the encounter and ticket in `paused` state. |
| `POST /room-encounters/{encounterId}/resume` | Currently assigned, eligible DOCTOR | Send an empty body after verification. Returns 200 with the original encounter `in_progress` and ticket `serving`. |
| `POST /room-encounters/{encounterId}/completion` | Currently assigned, eligible DOCTOR | Empty body. Completes an in-progress room and marks its ticket served. |
| `POST /room-encounters/{encounterId}/departure` | Currently assigned, eligible DOCTOR | Records that the patient left during started or paused care and cancels that room ticket. See the example below. |
| `POST /room-encounters/{encounterId}/skip` | Assigned room STAFF | `{"reason":"Patient requested to skip this room."}` skips a room before care starts and cancels its ticket. |
| `GET /visits/{visitId}/progress` | Registrar, assigned cashier, STAFF granted a room in the visit, or active DOCTOR assigned to an arrived or started room in the visit | Returns room and ticket IDs, display information, current physician ID, status, and progress timestamps. |

Room actions return 200 with the updated room. Arrival records the attending
STAFF identity in the encounter's support assignments. A patient can have one
arrived or in-progress managed room at a time. A different room can call the
patient while care is ongoing and mark the call missed if the patient is absent.

An authorized room operator may assign or replace the physician while the
room is scheduled, arrived or in progress. A pause retains the physician at
the time of the pause. The physician must have an
eligible Hospital profile and a currently active User account with the DOCTOR
role. `expectedUpdatedAt` comes from the progress response. A stale update
returns 409. A current assignment replay targeting the same physician leaves
the history intact. The assignment event records both doctor IDs and the STAFF
actor. The former physician loses room-scoped chart access while the earlier
authorship remains.

Completing a room requires a start timestamp, a signed assessment, exactly one
active primary diagnosis and that room's own clinical conclusion. Authorized
staff may skip an unresolved room before care begins with a nonblank reason of
up to 500 characters, including the last unresolved room. Skip retains history
and its examination payment allocation. The overall visit remains available
for later clinical finalization and settlement. Room order is discretionary.
The progress view omits patient identifiers, clinical content and skip text.

Required unresolved ancillary orders in the selected room block completion.
Skip requires cancellation or resolution of every outstanding order in that
room. The response identifies pending order UUIDs. See the
[ancillary order and result rules](API12-MANAGED-ANCILLARY-SERVICES.md#performance-and-result-lifecycle).
An unsigned prescription draft also blocks completion or skip until the
authorized room physician signs or discards it. A skip before room care makes
the original examination allocation refundable during
[cashier settlement](API15-CASHIER-SETTLEMENT.md).

### Assigned managed rooms

An eligible doctor with an active linked Hospital profile starts at
`GET /room-encounters/assigned?size=20`. The page contains only their
assigned paid rooms with an arrived patient, active or paused care, or a
completed or departed room on a visit still awaiting closure. An eligible
doctor with no matching assignments sees an empty list. The legacy
`GET /api/v1/hospital/encounters/assigned` keeps its existing scope.

Each assigned row includes `patientName`, the chart display name. The
assigned-room read audit covers this field. Visit progress, room operator
queues and room action responses omit it.

Use each `items` entry's `encounterId` for the room actions and shared
clinical chart, and `ticket.visitId` for progress and finalization review.
Room and ticket state indicate the next clinical action. Finalization review
identifies the responsible signer. Follow `nextCursor` as `after`. Page size
defaults to 20 and allows 1–100.

### Patient leaves after care starts

The assigned doctor posts `/room-encounters/{encounterId}/departure` while
the room is `in_progress` or `paused`. Send a nonblank `reason` of up to
500 characters and a nonblank `clinicalNote` of up to 4,000 characters. Record
what was assessed, what is unresolved and any follow-up given.

```json
{
  "reason": "Patient left while awaiting the lab result.",
  "clinicalNote": "Initial history and vital signs obtained. Examination was incomplete. Review the verified result and document the follow-up plan."
}
```

The response has room status `left_during_care` and ticket status
`cancelled`. The room and patient slots are released. The original start,
ticket and event history, chart, orders and results remain attached to the
encounter. The examination allocation is retained. An identical request by
the assigned doctor returns 200 and the existing outcome. A different
departure request or competing pause, resume, completion, or skip on the
resolved room returns 409. The progress response omits the clinical note and
reason. They appear in the responsible signer's
[finalization evidence](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md#visit-finalization-and-history).

### Pause for results and resume

A pause releases both serving slots and preserves the ticket number, encounter,
original start time, assigned doctor, clinical records and histories. A paused
room stays unresolved in finalization review. Its chart is readable by the
assigned doctor. Chart edits, new orders, prescribing and completion
require resumed care. The assigned doctor can discard an unsigned prescription
draft while paused. Cashier authorization, ancillary performance, result
verification and result reads continue through their existing routes.

Visit progress and the pause response include `awaitedResults` for the paused
room. `orderIds` lists the selected orders. `pendingOrderIds` lists those
with work or verification outstanding. `cancelledOrderIds` lists selected
orders cancelled during the pause. `readyToResume` is true once all selected
orders have completed with verified results. Printing is optional. If an
awaited order was cancelled, the assigned doctor can acknowledge the exact
cancelled set with `{"acknowledgedCancelledOrderIds":["<cancelled-order-uuid>"]}`
after the other results are verified. That resume is audited separately.

Resume when the patient returns and the room is vacant. The original ticket
goes directly to `serving`. Call, recovery and resume serialize on the
same room. Busy rooms return `OUTPATIENT_ROOM_BUSY`, active care elsewhere
returns `OUTPATIENT_ROOM_STATE`, and an incomplete result or unacknowledged
cancellation returns `ANCILLARY_RESULTS_PENDING` with order IDs.

#### Synthetic A → B → A visit

1. Register and pay for rooms A and B. In A, call, assign, confirm arrival and
   start. Record the patient report and place the ancillary order from A.
2. The assigned doctor in A posts `/room-encounters/{encounterA}/pause` with
   `{"orderIds":["<order-from-A>"]}`. A's original ticket becomes `paused`.
3. Staff in B call the patient, confirm arrival and let B's doctor start,
   chart and complete B. Meanwhile, ancillary staff perform the work and
   verify A's result. B's ticket becomes `served`.
4. Check `GET /visits/{visitId}/progress` for A's `readyToResume: true`.
   When the patient returns, A's assigned doctor posts
   `/room-encounters/{encounterA}/resume` with an empty body.
5. The doctor reviews the result and completes A under the original
   encounter UUID and queue number. After both rooms are resolved, the
   responsible doctor can sign the overall visit conclusion.

## Shared clinical documentation

Use the paid room encounter UUID, never the visit UUID, under
`/api/v1/hospital/encounters/{id}`. The existing chart routes apply the
managed assignment and room state explicitly. The current DOCTOR can chart in
progress and read paused, completed or departed rooms. Calling and assignment alone do not open
the chart. A replaced physician and a physician assigned elsewhere receive
404. Skipped encounters retain history and end ordinary chart access.

| Method and suffix | Purpose |
| --- | --- |
| `POST / GET /vitals` | Record or list vital sets. |
| `POST / GET /notes` | Create a draft or list visible notes. Use `{"type":"patient_report","content":"Synthetic patient-reported history."}` for symptoms, reason for visit or history in the patient's words. The default type is `assessment`. |
| `GET / PATCH /notes/{noteId}` | Read the note or edit its reviewed draft revision. |
| `POST /notes/{noteId}/signature` | Sign the currently reviewed draft revision. |
| `POST / GET /diagnoses` | Select an active code from `GET /api/v1/hospital/diagnosis-codes`. Record one primary (`primary: true`) and any accompanying diagnoses (`primary: false`). Recorded catalog values are retained. |
| `PUT / GET /conclusion` | Write or read the room's own conclusion. Send `{"conclusion":"Synthetic patient-specific text.","templateCode":"DEMO-ROOM"}` to record the text alongside a snapshot of an active template. Omit `templateCode` for free text. |

Note ownership, revisions, validation, diagnosis uniqueness, and audit reuse
the existing [charting](API7-CLINICAL-DOCUMENTATION.md) and
[diagnosis](API8-ENCOUNTER-DIAGNOSES.md) contracts. A note ID from another room
returns 404. The assigned doctor's signed records remain linked to their
original author. A signed `patient_report` supplements the signed assessment
required for completion. List active templates at
`GET /api/v1/hospital/conclusion-templates?page=0&size=20` as an eligible doctor.
The response contains `code` and `text`, sorted by code. Page size is 1–50.
Template catalogs are maintained as reference data and the example code is
synthetic. An unknown or inactive template returns `CONCLUSION_TEMPLATE_NOT_FOUND`.
The chart response retains the recorded `templateCode` and `templateText`
when catalog text changes. The room's own conclusion and the signed overall
visit conclusion are separate records.

## Synthetic checkout

After paying the synthetic visit from the Phase 1 guide, use the second room
first. Use a separate room STAFF account granted that room and a linked,
eligible DOCTOR account.

1. STAFF calls `POST /api/v1/hospital/outpatient/rooms/{roomId}/calls` with
   `{"requestId":"40000000-0000-4000-8000-000000000001"}`. Use the returned ticket
   and encounter UUIDs. In an absence, send `{"expectedChangedAt":"<data.changedAt>"}`
   to `POST /api/v1/hospital/outpatient/rooms/{roomId}/tickets/{ticketId}/miss`.
   When the patient returns, post to the same ticket's `/recover` with the
   new `data.changedAt` from the miss response.
2. STAFF retrieves `GET /api/v1/hospital/outpatient/visits/{visitId}/progress`,
   assigns the physician with `PUT
   /api/v1/hospital/outpatient/room-encounters/{encounterId}/physician` and sends
   `{"doctorId":"<doctorId>","expectedUpdatedAt":"<room.updatedAt>"}`.
3. STAFF posts `/api/v1/hospital/outpatient/room-encounters/{encounterId}/arrival`.
   The physician posts `/api/v1/hospital/outpatient/room-encounters/{encounterId}/start`.
4. The physician posts `{"measurements":{"heartRateBpm":72}}` to
   `/api/v1/hospital/encounters/{encounterId}/vitals`, creates
   `{"content":"Synthetic assessment."}` at `/notes`, then posts the returned
   `{"expectedRevision":"<revision>"}` to `/notes/{noteId}/signature`.
5. The physician posts `{"diagnosisCodeId":"<synthetic-active-id>","primary":true}`
   to the same encounter's `/diagnoses` and puts
   `{"conclusion":"Synthetic room concluded."}` to its `/conclusion`.
6. If ancillary work is needed, continue to the [ancillary example](API12-MANAGED-ANCILLARY-SERVICES.md#synthetic-two-room-example)
   while the room is in progress. Complete after all required results are verified. Otherwise, the physician posts
   `/api/v1/hospital/outpatient/room-encounters/{encounterId}/completion`.
   Its room is completed and its ticket served. The other paid room tickets
   retain their prior states.

| Status | Common reasons |
| --- | --- |
| 400 | Invalid inputs or blank skip reason. |
| 401 / 403 | Invalid or missing bearer, wrong role, missing room grant, or wrong reception claimant. |
| 404 | Unknown or mismatched ticket scope, missing paid room, or chart outside the current assignment. |
| 409 | `OUTPATIENT_ROOM_BUSY`, `OUTPATIENT_RECEPTION_BUSY`, `OUTPATIENT_TICKET_STATE`, `OUTPATIENT_ROOM_STATE`, `OUTPATIENT_REQUEST_CONFLICT`, stale draft, or missing completion evidence. |
| 500 | A required audit or persistence operation failed. The associated write rolls back. |
| 503 | `DOCTOR_ACCOUNT_UNAVAILABLE` when Hospital's doctor lookup permits are exhausted. |
