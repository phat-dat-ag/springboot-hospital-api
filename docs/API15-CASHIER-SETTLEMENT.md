# Outpatient cashier settlement

Use an active STAFF cashier assignment and a User-issued bearer. Paths are
relative to `/api/v1/hospital/outpatient/visits/{visitId}`. Responses use the
Hospital envelope and `Cache-Control: no-store`.

## Find open visits

Send the patient's hospital MRN to
`POST /api/v1/hospital/outpatient/cashier/visits/lookup` using an active
STAFF cashier assignment. The request body keeps the MRN out of the URL.
Matching uses the exact, case-sensitive value after trimming outer whitespace.

```json
{"medicalRecordNumber":"MRN-EXAMPLE","size":20}
```

Each `items` entry contains `visitId`, `registrationDate`, `receptionNumber`,
and `actions`. Match the date and reception number to the patient's visit.
Unknown or inactive charts and patients without an open visit return an
empty list. Missing cashier assignment returns 403. Hospital audits each
disclosed visit.

| Action | Open using the returned `visitId` |
| --- | --- |
| `REVIEW_EXAMINATION_PAYMENT` | `GET /visits/{visitId}` for the current examination quote. |
| `REVIEW_ANCILLARY_FINANCE` | `GET /visits/{visitId}/ancillary-finance` for orders, balances, and the finance revision. |
| `REVIEW_SETTLEMENT` | `GET /visits/{visitId}/settlement-review` for signature and settlement blockers, or the current review token. |

An unpaid visit offers examination payment review. A paid visit awaiting
clinical closure offers ancillary finance and settlement review. A signed
visit awaiting settlement offers settlement review. Follow the selected
review's status, blockers, and tokens before posting any movement.
Page size defaults to 20 and allows 1–50. Send `nextCursor` as `after` with
the same MRN for the next page.

## Find settled visits

To recover a recorded settlement after reopening the workspace, send the same
body to `POST /api/v1/hospital/outpatient/cashier/visits/lookup?settled=true`.
This scope includes clinical and administrative settlements. Each result adds
`settledAt` and offers only `READ_RECORDED_SETTLEMENT`. Use the date, reception
number and settlement time to select the visit, then read its posted outcome
and stored allocations via `GET /visits/{visitId}/settlement-review`. A posted
outcome has no confirmation token. Keep `settled=true` when following a cursor.
Omitting the parameter, or setting it to `false`, retains the open-only lookup.
Both scopes require the active cashier assignment and audit each returned visit.

## Review and confirm a selected visit

| Request | Behavior |
| --- | --- |
| `GET /settlement-review` | Returns 200 with the current status, review blockers, and financial breakdown. An eligible visit includes a `reviewToken`. A settled visit includes the posted settlement and its stored breakdown. |
| `POST /settlement` | Send a new `requestId` UUID and the `reviewToken` from the review. Returns 201 when first posted or 200 for an exact retry by the same cashier. |

## Review and closure states

| Status | Cashier action |
| --- | --- |
| `awaiting_clinical_signature` | Follow the blockers. When present, `responsibleEncounterId` and `responsibleDoctorId` identify the room and physician to direct the patient to. |
| `blocked` | Resolve the listed work or financial inconsistency and refresh the review. |
| `ready_for_settlement` | Confirm the reviewed figures. `closureType` is `clinical` or `administrative`. |
| `settled` | Read the posted outcome. A collection or refund has a `movementId` and `movementKind`. A zero balance has neither. |

Clinical closure requires the eligible doctor of the latest completed room
to sign the [overall conclusion](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md#visit-finalization-and-history).
When no room completed, the doctor of the latest `left_during_care` room
signs. The cashier review reports `CLINICAL_SIGNATURE_REQUIRED` and the
responsible doctor and encounter. If it also reports
`RESPONSIBLE_DOCTOR_UNAVAILABLE`, wait for the signer or arrange to restore
their eligibility. Pending ancillary work or verification must be resolved.

An authorized room operator records a patient's choice with
`POST /room-encounters/{encounterId}/skip` and
`{"reason":"Synthetic patient requested to skip this room."}` under
`/api/v1/hospital/outpatient`. The ticket becomes `cancelled` and remains
readable by ID. A room skipped before examination began is refundable at
the price originally paid. A room with a recorded departure after care began
retains its examination fee. A paused room stays unresolved. Historical
post-care skips retain their original allocation. If a historical visit has
only skips with care already started, the review can still report
`POST_CARE_DISPOSITION_REQUIRED`.

If the patient skips all paid rooms before examination and has no ancillary
orders, the cashier can use administrative closure. Supply a nonblank
`administrativeReason` of at most 500 characters. The response records the
cashier, closure reason, and settlement. This path creates an administrative
closure record. The clinical finalization endpoint remains the path for
signing an overall conclusion.

## Calculate and post a settlement

The review uses the original active examination payment and its per-room
allocations. A subsequent tariff change leaves those amounts intact.
`ancillaryPatientChargesVnd` sums actual posted ancillary patient charges.
`ancillaryDepositsVnd` sums deposits and top-ups. The balance is ancillary
patient charges minus deposits minus refundable examination allocations.
Positive means collect, negative means refund, and zero closes without a
balancing movement. In the ledger, retained examination fees are included
once in patient due and the full examination payment once in prior payments.

For a visit with a departure and a nonzero balance,
`movementConfirmationRequired: true` means the cashier must explicitly
confirm the collection or refund. While the patient is absent and money has
yet to move, leave settlement pending. The review continues to show the
outstanding `balanceVnd`. Send the following only after the actual collection
or refund. Missing or false confirmation returns
`409 OUTPATIENT_SETTLEMENT_MOVEMENT_REQUIRED` with no ledger entry.

```json
{
  "requestId": "40000000-0000-4000-8000-000000000019",
  "reviewToken": "<server-issued-64-hex-token>",
  "movementConfirmed": true
}
```

A zero-balance departure closes after the same cashier authorization using
only the request UUID and token.

For a synthetic visit with one completed and one skipped room, the following
is an excerpt from a successful review. The figures are integer VND.

```json
{
  "success": true,
  "data": {
    "status": "ready_for_settlement",
    "closureType": "clinical",
    "reviewToken": "<server-issued-64-hex-token>",
    "blockers": [],
    "breakdown": {
      "examinationPaidVnd": 88000,
      "allocations": [{
        "encounterId": "40000000-0000-4000-8000-000000000001",
        "roomId": "40000000-0000-4000-8000-000000000002",
        "movementId": "40000000-0000-4000-8000-000000000003",
        "status": "completed",
        "careStarted": true,
        "collectedVnd": 44000,
        "refundableVnd": 0
      }, {
        "encounterId": "40000000-0000-4000-8000-000000000004",
        "roomId": "40000000-0000-4000-8000-000000000005",
        "movementId": "40000000-0000-4000-8000-000000000003",
        "status": "skipped",
        "careStarted": false,
        "collectedVnd": 44000,
        "refundableVnd": 44000
      }],
      "examinationRefundVnd": 44000,
      "ancillaryPatientChargesVnd": 1576000,
      "bhytCoveredVnd": 394000,
      "ancillaryDepositsVnd": 2700000,
      "balanceVnd": -1168000
    }
  }
}
```

For administrative closure, send the following body using the token from
that visit's review. Omit `administrativeReason` for clinical closure.

```json
{
  "requestId": "40000000-0000-4000-8000-000000000006",
  "reviewToken": "<server-issued-64-hex-token>",
  "administrativeReason": "Synthetic patient declined all rooms."
}
```

The confirmation records the balancing movement, settlement and audit in
one transaction. Retry an uncertain response with the same request UUID,
token, reason and cashier identity. `OUTPATIENT_SETTLEMENT_STALE` means
refresh and confirm again. `OUTPATIENT_SETTLEMENT_BLOCKED` means review the
current blockers. `OUTPATIENT_SETTLEMENT_CONFLICT` means a different
settlement command already closed the visit. A missing cashier assignment
returns 403. A missing paid managed visit returns 404.
