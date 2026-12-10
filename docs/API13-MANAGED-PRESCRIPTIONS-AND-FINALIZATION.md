# Managed room prescriptions and visit finalization

Use the [Hospital API integration guide](API-INDEX.md) for bearer authentication,
envelopes, and test setup. The routes below are relative to
`/api/v1/hospital/outpatient`. Send JSON for a body and include the current
actor's User-issued bearer. Use the room encounter UUID from paid intake.
Every successful body response is a Hospital envelope with `Cache-Control: no-store`.

## Room prescriptions

| Request | Permissions and behavior |
| --- | --- |
| `GET /medications` | An active DOCTOR with a linked Hospital profile. Optional literal `q` matches medication code or generic name case-insensitively. Use `after` with the last returned medication UUID and `size` from 1 to 100 (default 20). Returns 200 with an array. |
| `GET /room-encounters/{encounterId}/prescriptions` | The currently assigned eligible physician of a paid, started or completed room. Optional UUID `after` and `size` from 1 to 100 (default 20). Returns 200 with the room's signed history and drafts. |
| `POST /room-encounters/{encounterId}/prescriptions` | Current eligible physician in a paid room in progress. Send `requestId` (a new UUID) and `items` (0–30). Returns 201 for a new draft or 200 for an identical create replay. |
| `GET /room-encounters/{encounterId}/prescriptions/{prescriptionId}` | Current eligible physician in paid chart scope. Returns 200 with the scoped prescription and its items. This lets a newly assigned physician review and resolve a former assignee's draft. |
| `PUT /room-encounters/{encounterId}/prescriptions/{prescriptionId}` | Current eligible physician who authored the draft. Send its integer `expectedRevision` and the full replacement `items` array. Returns 200 with the incremented `revision`. |
| `POST /room-encounters/{encounterId}/prescriptions/{prescriptionId}/signature` | Current eligible author. Send `expectedRevision`. Returns 200 with the signed record. An identical replay of the current signature with the same revision and actor returns it. |
| `POST /room-encounters/{encounterId}/prescriptions/{prescriptionId}/discard` | The current eligible physician of an in-progress, paused or departed room may resolve an unsigned draft, including a former assignee's draft. Send `expectedRevision` and a nonblank `reason` of up to 500 characters. Returns 200 with status `cancelled`. |
| `POST /room-encounters/{encounterId}/prescriptions/{prescriptionId}/replacement` | Current eligible physician who originally signed the prescription. Send a new `requestId`, a nonblank `reason` (up to 500 characters), and 1–30 items. Atomically signs the replacement and records the original as `superseded`. Returns 201 or 200 for an identical replay. |

Catalog identity comes from `medications.id` in an active
`medication_categories` entry. Display data is code, generic name, optional
brand name, dosage form, and strength. Hospital captures those values on each
draft item when selected. Editing the draft selects a new item set. The signed
items and displayed medication values are then immutable, including if the
catalog is renamed. A draft with an inactive medication must be edited before
it can be signed. Configure catalog fixtures in disposable PostgreSQL using the
[development guide](DEVELOPMENT.md#phase-4-prescription-and-finalization-verification).

Each item requires `medicationId`, `dosage`, `administrationRoute`,
`frequency`, `quantity`, and `quantityUnit`. Quantity is positive with up
to nine integer and three fractional digits. Optional fields are
`durationDays` (positive), `startsOn`, `endsOn` (ISO clinic dates, ordered
when both are supplied), `instructions`, and `asNeeded` (default false).
Use the generated request and item schemas for field length limits. IDs and
quantities of signed items are available to the [pharmacy workflow](API16-PHARMACY-PURCHASE.md)
after cashier settlement.

A draft starts at revision 0. On a stale edit, sign, or discard, re-read the
prescription and have the physician review the latest version. Keep the UUID
and payload together for an uncertain creation or replacement and submit the
same command. A different command using the same UUID conflicts. Signed
prescriptions cannot be edited. An obsolete signed prescription can be
replaced only in the original, still-in-progress room by the same current
author. Room completion and skip return `409 PRESCRIPTION_DRAFT_PENDING` if
an unsigned draft remains. Resolve it by signing or explicitly discarding
it. Rooms can complete without prescribing.

## Visit finalization and history

| Request | Permissions and behavior |
| --- | --- |
| `GET /visits/{visitId}/finalization-review` | Current assigned physicians, or the registrar, assigned cashier, or a room operator for the paid visit. Returns 200 with room outcomes, the responsible room when known, and blockers. The responsible active physician sees the clinical evidence and `reviewToken`. Other authorized callers see operational outcomes only. |
| `POST /visits/{visitId}/finalization` | Current eligible physician assigned to the responsible room only. Send `requestId`, the reviewed `reviewToken`, and a nonblank overall `conclusion` up to 8,000 characters. Returns 201 for one committed finalization or 200 for the same committed request. |
| `GET /visits/{visitId}/finalization` | The original signing physician with a current active linked account. Returns 200 with the signed conclusion and evidence as reviewed at signing. Unknown, unsigned, and out-of-scope records return 404. |

The assigned eligible doctor of the latest **completed** room signs the
overall conclusion. If no room completed, the assigned eligible physician
of the latest `left_during_care` room signs. Both rules use the recorded
resolution revision. The review exposes the responsible encounter and doctor.
If that physician is unavailable or ineligible, resolve
`RESPONSIBLE_DOCTOR_UNAVAILABLE` by waiting for the physician or restoring
their eligibility. An all-skipped visit with no room care can use
[administrative cashier closure](API15-CASHIER-SETTLEMENT.md).

`canFinalize` is true only when the caller is the responsible physician,
all rooms are resolved, at least one room was completed or recorded a
departure after care began, all ancillary work has verified results or was
cancelled before work began, and outstanding
prescription drafts and result corrections have been resolved. `evidence`
groups room outcomes, room conclusions, signed-note and active-diagnosis IDs,
current signed prescriptions, and verified result revisions by room. The
read audit and final signature audit record the authenticated actor. A visit
with a departure reports `clinicalOutcome: "incomplete_care"`, including
mixed visits where another room completed. The signer's evidence includes
each departure reason and note. The conclusion records the actual assessment,
verified results and unresolved findings without requiring a diagnosis or a
completed assessment for the departed room.

```json
{
  "requestId": "40000000-0000-4000-8000-000000000018",
  "reviewToken": "<server-issued-64-hex-token>",
  "conclusion": "Initial assessment was limited. Lab result reviewed after departure. The remaining examination and follow-up are outstanding."
}
```

The visit lock protects the review and finalization commands. A corrected
result verified after review requires a new token. The overall conclusion
is separate from all room conclusions and the signed snapshot is immutable.
The existing ancillary API rejects further result writes after finalization.
A committed retry requires the same actor, visit, request UUID, token, and
conclusion. Finalization makes no posting or change to the original payments,
approved coverage, or performed ancillary charges.

| HTTP | Stable errors and guidance |
| --- | --- |
| 400 | Invalid request, item quantities, dates, or other input. |
| 401 / 403 | Missing or invalid bearer, disallowed role, or `OUTPATIENT_ACCESS_DENIED` for a physician without finalizing authority. |
| 404 | `RESOURCE_NOT_FOUND` or `ENCOUNTER_NOT_FOUND` for unavailable or out-of-scope resources. |
| 409 | `PRESCRIPTION_CONFLICT`, `PRESCRIPTION_EMPTY`, `PRESCRIPTION_DRAFT_PENDING`, `CLINICAL_ENCOUNTER_NOT_IN_PROGRESS`, or `OUTPATIENT_REQUEST_CONFLICT`. |
| 409 | `OUTPATIENT_FINALIZATION_BLOCKED` includes blocker codes in `error.details`. Examples are `ROOM_UNRESOLVED`, `RESPONSIBLE_DOCTOR_UNASSIGNED`, `ANCILLARY_RESULTS_PENDING`, `ANCILLARY_CORRECTION_PENDING`, and `NO_COMPLETED_ROOM`. |
| 409 | `OUTPATIENT_REVIEW_STALE` requires a fresh review and clinician confirmation. `OUTPATIENT_FINALIZATION_CONFLICT` means a different command already finalized the visit. Read the signed history. |
| 503 | `DOCTOR_ACCOUNT_UNAVAILABLE` when the Hospital lookup permits are exhausted. |

## Synthetic sequence

1. Complete [paid intake](API10-MANAGED-OUTPATIENT-INTAKE.md#synthetic-http-sequence)
   with one or two rooms. Use the [room care guide](API11-MANAGED-ROOM-CARE.md)
   to call, assign, check in and start each room in the order chosen by the
   patient. Assign clinicians to their respective rooms.
2. As the current physician, look up the fixture medication. Create a draft
   for the started room with the following JSON. Substitute actual UUIDs and
   replace the illustrative text in a synthetic environment only.

~~~json
{
  "requestId": "<new-uuid>",
  "items": [{
    "medicationId": "<catalog-id>",
    "dosage": "Synthetic dose",
    "administrationRoute": "Synthetic route",
    "frequency": "Synthetic frequency",
    "quantity": 2,
    "quantityUnit": "demo units"
  }]
}
~~~

3. Review `data.items` and use `data.id` as the prescription UUID. For an
   unchanged draft, post `{"expectedRevision":0}` to its signature route.
   If edited, use the revision returned by the edit. Check `data.status`
   becomes `signed` and `data.signedAt` is present. Repeat independently in
   the second room if it needs a prescription.
4. Complete or validly skip the rooms. Verify performed ancillary results and
   finish pending corrections through the
   [ancillary API](API12-MANAGED-ANCILLARY-SERVICES.md).
   The responsible physician opens `GET /visits/{visitId}/finalization-review`
   and confirms `data.canFinalize` and the grouped evidence.
5. Post this body to `POST /visits/{visitId}/finalization` with that physician's
   bearer. Use a new request UUID and copy the reviewed token.

~~~json
{
  "requestId": "<new-finalization-uuid>",
  "reviewToken": "<data.reviewToken>",
  "conclusion": "Synthetic overall conclusion distinct from room findings."
}
~~~

6. Use the same physician's bearer to read `GET /visits/{visitId}/finalization`.
   The response has `data.visitId`, `responsibleEncounterId`, `physicianId`,
   `signedBy`, `signedAt`, `conclusion`, and the preserved `evidence`.
   The cashier then uses this clinical state to [settle the visit](API15-CASHIER-SETTLEMENT.md).
