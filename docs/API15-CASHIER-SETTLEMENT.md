# Outpatient cashier settlement

Use an active STAFF cashier assignment and a User-issued bearer. Paths are
relative to `/api/v1/hospital/outpatient/visits/{visitId}`. Responses use the
Hospital envelope and `Cache-Control: no-store`.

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
A later skip leaves that signing responsibility with the completed room.
An unavailable physician is reported as `RESPONSIBLE_DOCTOR_UNAVAILABLE`.
The cashier uses the operational review to route the patient.

An authorized room operator records a patient's choice with
`POST /room-encounters/{encounterId}/skip` and
`{"reason":"Synthetic patient requested to skip this room."}` under
`/api/v1/hospital/outpatient`. The ticket becomes `cancelled` and remains
readable by ID. A room skipped before examination began is refundable at
the price originally paid. A room with a start timestamp retains its paid
fee even if staff use the existing post-care skip. A paused room stays
unresolved. If care began but every room was skipped, the review exposes
`POST_CARE_DISPOSITION_REQUIRED` for operational follow-up.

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
