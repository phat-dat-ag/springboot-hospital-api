# Managed outpatient room care

Phase 2 uses the same paid managed visit for one room or several. Obtain the
room encounter and ticket UUIDs from the paid intake response. Start with the
[Phase 1 intake API](API10-MANAGED-OUTPATIENT-INTAKE.md).

## Reception and room queue routes

Paths in this table are relative to `/api/v1/hospital/outpatient`. Successful
body responses use the Hospital envelope and `Cache-Control: no-store`.

| Method and path | Authorization | Request and success |
| --- | --- | --- |
| `POST /reception/tickets/{ticketId}/miss` | STAFF who claimed the ticket | Send `{"expectedChangedAt":"<ticket.changedAt>"}`. Returns 200 and the missed ticket. |
| `POST /reception/tickets/{ticketId}/recover` | Same STAFF claimant | Send the missed ticket's `expectedChangedAt`. Returns 200 and the original ticket in serving state. |
| `GET /rooms/{roomId}/tickets` | STAFF with an active grant for this room | Returns 200 with waiting, missed and serving tickets in the selected clinic date. |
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

A room holds one serving ticket at a time. The ordinary call moves
`waiting → serving`. When the patient is absent before arrival, mark
`serving → missed`. Recovery directly changes the selected `missed → serving`
ticket when the room is vacant. It takes precedence over the ordinary queue
without allocating a new number. Staff should recover the identified patient
before asking for the next waiting ticket. Recovery never interrupts an active
service. Get the new `changedAt` before attempting another transition.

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
| `POST /room-encounters/{encounterId}/completion` | Currently assigned, eligible DOCTOR | Empty body. Completes an in-progress room and marks its ticket served. |
| `POST /room-encounters/{encounterId}/skip` | Assigned room STAFF | `{"reason":"Patient requested to skip this room."}` records the requested skip and cancels that room ticket. |
| `GET /visits/{visitId}/progress` | Registrar, assigned cashier, STAFF granted a room in the visit, or active DOCTOR assigned to an arrived or started room in the visit | Returns room and ticket IDs, display information, current physician ID, status, and progress timestamps. |

Room actions return 200 with the updated room. Arrival records the attending
STAFF identity in the encounter's support assignments. The visit row lock
allows only one arrived or in-progress room for a patient within a managed
visit. A different room can call the patient while care is ongoing and mark
that call missed if the patient is absent.

An authorized room operator may assign or replace the physician while the
room is unresolved, including during examination. The physician must have an
eligible Hospital profile and a currently active User account with the DOCTOR
role. `expectedUpdatedAt` comes from the progress response. A stale update
returns 409. A current assignment replay targeting the same physician leaves
the history intact. The assignment event records both doctor IDs and the STAFF
actor. The former physician loses room-scoped chart access while the earlier
authorship remains.

Completing a room requires a start timestamp, a signed assessment, exactly one
active primary diagnosis and that room's own clinical conclusion. Authorized
staff may skip an unresolved room with a nonblank reason of up to 500
characters, including the last unresolved room. Skip retains clinical history
and its examination payment allocation. The overall visit remains available
for later clinical finalization and settlement. Room order is discretionary.
The progress view omits patient identifiers, clinical content and skip text.

Required unresolved ancillary orders in the selected room block completion.
Skip requires cancellation or resolution of every outstanding order in that
room. The response identifies pending order UUIDs. See the
[ancillary order and result rules](API12-MANAGED-ANCILLARY-SERVICES.md#performance-and-result-lifecycle).
An unsigned prescription draft also blocks completion or skip until the
authorized room physician signs or discards it. When skipping the last
unresolved room, use the existing assignment route first if it has no
physician. Staff can record the skip, and the assigned physician can review
the completed clinical evidence and sign the overall conclusion afterward.
[Prescriptions and finalization](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md)

## Shared clinical documentation

Use the paid room encounter UUID, never the visit UUID, under
`/api/v1/hospital/encounters/{id}`. The existing chart routes apply the
managed assignment and room state explicitly. The current DOCTOR can chart in
progress and read the completed room. Calling and assignment alone do not open
the chart. A replaced physician and a physician assigned elsewhere receive
404. Skipped encounters retain history and end ordinary chart access.

| Method and suffix | Purpose |
| --- | --- |
| `POST / GET /vitals` | Record or list vital sets. |
| `POST / GET /notes` | Create a draft or list visible notes. |
| `GET / PATCH /notes/{noteId}` | Read the note or edit its reviewed draft revision. |
| `POST /notes/{noteId}/signature` | Sign the currently reviewed draft revision. |
| `POST / GET /diagnoses` | Record or list diagnoses. |
| `PUT / GET /conclusion` | Write or read the selected room's own conclusion. |

Note ownership, revisions, validation, diagnosis uniqueness, and audit reuse
the existing [charting](API7-CLINICAL-DOCUMENTATION.md) and
[diagnosis](API8-ENCOUNTER-DIAGNOSES.md) contracts. A note ID from another room
returns 404. The assigned doctor's signed records remain linked to their
original author. The room conclusion is separate from a future visit-wide
conclusion.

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
