# Managed ancillary orders, authorization, and results

All routes below use `/api/v1/hospital/outpatient`. Send a User-issued bearer
and JSON for requests with a body. Successful responses use the Hospital
envelope and `Cache-Control: no-store`.

| Method and route | Authorization and response |
| --- | --- |
| `GET /ancillary/catalog` | DOCTOR with an active linked Hospital profile and active User account. Lists active priced services and optional BHYT patient-pay estimates. Room assignment is unnecessary for the catalog. |
| `POST /room-encounters/{encounterId}/ancillary-orders` | Currently assigned eligible DOCTOR in a paid, started room. Returns 201 or 200 replay. |
| `GET /room-encounters/{encounterId}/ancillary-orders` | Currently assigned DOCTOR for a paid room that has a start timestamp. Returns the orders and the clinical requests, including after room completion. |
| `POST /room-encounters/{encounterId}/ancillary-orders/{orderId}/cancel` | Currently assigned eligible DOCTOR. Cancels an ordered or claimed service before physical work begins. |
| `GET /visits/{visitId}/ancillary-finance` | STAFF with an active cashier assignment. Returns the visit revision, balances and financial order list. |
| `POST /visits/{visitId}/ancillary-authorizations` | Assigned STAFF cashier. Commits approval and any money received. Returns 201 or 200 replay. |
| `POST /visits/{visitId}/ancillary-deposits` | Assigned STAFF cashier. Records an agreed deposit for anticipated work, without assigning it to an order. Returns 201 or 200 replay. |
| `GET /ancillary/service-grants` | STAFF. Lists the caller's active service grants and verification permission. |
| `GET /ancillary/services/{serviceId}/worklist` | STAFF with an active grant for the selected service. Lists ordered and in-progress work. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/start` | STAFF granted the service. Claims a specific approved order. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/work-start` | Assigned performer with a current service grant. Records that physical work began. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/performance` | The same currently granted performer. Posts the performed service and its charge. |
| `PUT /ancillary/services/{serviceId}/orders/{orderId}/result-draft` | Performer for the initial result. The performer or an assigned verifier can enter a correction. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/result-verification` | STAFF with a verifier grant for the service, distinct from the draft author. |
| `GET /ancillary/services/{serviceId}/orders/{orderId}/results` | STAFF granted the service. The draft author and verifier can read drafts. |
| `GET /visits/{visitId}/room-encounters/{encounterId}/ancillary-orders/{orderId}/results` | Currently assigned DOCTOR for the ordering room. Returns verified revisions. All three IDs must match. |

Successful reads, cancellation, claim, work start, performance, draft writes
and verification return 200. The three work actions take no request
body. Required inputs for writes are shown below. Order creation and cashier
authorization both require `Idempotency-Key`, 1–128 ASCII letters, digits,
dots, underscores, tildes or hyphens.

Catalog, order lists, and worklist use an optional UUID `after` cursor. Supply the last
item's ID or `order.id` from the preceding page. Cashier order pagination uses
the same cursor. Result history uses `before` with the last revision number.
Lists accept `size` from 1 through 100 (default 20). The current verified result
stays visible while paging through older revisions. Finance and operations
return minimal identifiers and stage data. The cashier view omits the clinical
request and results. Omit `after` and `before` on the first page.

## Discover your services

A STAFF operator or verifier starts at `GET /ancillary/service-grants?size=20`.
The response lists `serviceId`, `code`, `name`, and `canVerify` for their
active grants. Staff without grants get an empty list. Open
`GET /ancillary/services/{serviceId}/worklist` for a selected service, then
choose an order. Carry the last `serviceId` as `after` when paging. The
service grant, performer, and independent verifier rules apply to work
and results.

Each service worklist row includes `operator.assignedPerformer` and
`operator.roomDeparted`. The first is relative to the signed-in caller.
The second lets operators distinguish previously started work from orders
that now require cancellation by the ordering doctor. The fields occur
only in the service worklist. Commands recheck permissions and current state.

## Order and cashier workflow

Create an order with an `Idempotency-Key` and this body:

```json
{"serviceId":"<catalog-service-uuid>","clinicalRequest":"Synthetic hemoglobin request.","required":true}
```

`serviceId`, nonblank `clinicalRequest` (at most 2,000 characters), and the
boolean `required` are required. The server snapshots the applicable tariff
using the clinic date at ordering. For service visits, the proposed share is
the full price. For a configured BHYT tariff, the covered amount is
`floor(priceVnd × bhytCoverageBasisPoints / 10000)` and the proposal is the
price minus that amount. The order retains its tariff, date and proposal.
Reference data operators configure dated prices and the optional coverage
basis and reference in `ancillary_tariffs`. The periods cannot overlap for
one service. An open period can be closed while preserving applied dates.
Existing catalog prices remain available for services without dated tariffs.
The physician decides whether a result is required for room completion.
Visit signing requires resolution of every order. Use a new key for an
intentional repeat. Reuse the original key with the same room, service,
required flag, and clinical request to recover the committed order.

The cashier view shows the examination payment, deposits, top-ups, approved
commitments awaiting performance, and performed patient-pay amounts. The latter
two are disjoint. Available funds equal deposits plus top-ups minus both
amounts. `knownProposedPatientPayVnd` totals proposals for noncancelled orders
with known shares. `unknownProposedOrderCount` counts the remaining proposals.
These fields show assessed costs separately from money actually collected.
Cancelled unperformed orders release their commitments and retain
their approval history. Pending orders and their estimates remain visible for
review.

Send an `Idempotency-Key` and the revision from the cashier view:

```json
{
  "expectedRevision": 17,
  "orderIds": ["<order-uuid>"],
  "receivedVnd": 1700000,
  "cashierExplanation": "Synthetic patient agreed to the larger advance."
}
```

The cashier selects up to 50 distinct orders. For service pricing, use the
snapshotted tariff and omit `coverage`. For a configured BHYT tariff, Hospital
uses the recorded proposal and basis at approval. Omit `coverage` unless
echoing those exact recorded values. When a dated coverage basis is absent,
send a confirmed amount and reference as in the existing cashier workflow.
The confirmed amount can be zero and must be within the recorded tariff.

```json
{
  "expectedRevision":17,
  "orderIds":["<order-uuid>"],
  "receivedVnd":0,
  "coverage":{
    "<order-uuid>":{"patientPayVnd":0,"reference":"SYNTHETIC-COVERAGE-RECORD"}
  }
}
```

The nonblank `reference` is limited to 128 characters and identifies the
authorized coverage evidence. Keep identifying
patient information out of the reference. A legacy estimate alone is
informational and approval still requires its confirmed basis.
The recorded split allocates the tariff between confirmed patient payment and
the BHYT-covered remainder. Hospital makes no insurer call.

The first collection is `ancillary_deposit` and subsequent receipts are
`ancillary_top_up`. Send the cash actually received, separate from the
proposed share. An agreement to collect more than the shortfall requires a
nonblank `cashierExplanation` of at most 500 characters. To defer an
authorized shortfall to final settlement, set `deferToSettlement: true`
and record the agreement in `cashierExplanation`. When funds
already cover the orders, send zero for `existing_balance`. When every
selected BHYT amount is confirmed as zero, send zero for `no_patient_due`.
Both zero-receipt paths create an authorization and per-order coverage.
An older unpriced active commitment makes available funds unknown and blocks
new decisions until its financial basis is resolved operationally.

Hospital locks the visit, rechecks the revision, orders and available balance,
and commits the optional movement, approval, order coverage and audit together.
After an uncertain response, retry the same key, actor, visit, revision,
orders, amounts, and references before collecting again. A committed replay
returns the original authorization and funding movement. A changed request
under the same key conflicts. The revision prevents parallel decisions from
spending the same deposit.

For an agreed additional advance, send this body to
`POST /visits/{visitId}/ancillary-deposits` with the current review revision.
Reusing the full command under the same cashier identity replays the receipt.
Money from the advance stays available for later work or a
[settlement refund](API15-CASHIER-SETTLEMENT.md).

```json
{
  "requestId": "40000000-0000-4000-8000-000000000011",
  "expectedRevision": 18,
  "receivedVnd": 1000000,
  "reason": "Synthetic patient agreed to an advance for possible further work."
}
```

## Performance and result lifecycle

Orders begin in `ordered` with stage `awaiting_authorization`. Approval changes
the stage to `authorized`. The empty-body `POST /ancillary/services/{serviceId}/orders/{orderId}/start`
claims the order and changes its status to `in_progress`. When physical work
begins, for example when a sample is collected, the assigned performer sends
an empty-body `POST /ancillary/services/{serviceId}/orders/{orderId}/work-start`.
The response includes `stage: "work_started"` and `workStartedAt`. Retrying
returns the original start. The charge posts once when the same performer
sends the empty-body `POST /ancillary/services/{serviceId}/orders/{orderId}/performance`.
This records `performedAt` and moves the stage to `awaiting_result`.
The performance endpoint still accepts work performed in one step before
room departure. For these orders, `workStartedAt` is the performance time.

After performance, submit the first draft with `expectedRevision: 0`. A lab
result has one numeric measurement and unit. An imaging or other service has
one text report. The optional attachment UUID must identify active metadata
for the ordering encounter and patient.

```json
{"expectedRevision":0,"numericValue":13.4,"unit":"g/dL"}
```

```json
{"expectedRevision":0,"text":"Synthetic X-ray report."}
```

A successful draft write returns its UUID. An edit supplies `expectedDraftId`
and creates a new draft UUID. Until verification, the stage is
`awaiting_verification`, and the physician sees no unverified content. Send
`{"draftId":"<reviewed-draft-uuid>"}` to verify. Initial verification publishes
revision 1 and changes the order to `completed`. A correction supplies the
current verified revision and a reason (required for corrections, up to 500
characters):

```json
{"expectedRevision":1,"numericValue":13.5,"unit":"g/dL","correctionReason":"Synthetic value rechecked."}
```

Correction verification appends a new revision with its predecessor, reporter,
verifier, timestamps and audit reference. The previous verified result remains readable while
a correction is pending. The charge stays linked to the original performed
service.

Required unresolved orders block Phase 2 completion only in their ordering
room. Skip requires resolving every pending order in that room. The assigned
physician can cancel an ordered or merely claimed service that has no actual
start or performance record. For patient refusal, send
`{"reason":"Patient declined the ordered service and left."}` to
`POST /room-encounters/{encounterId}/ancillary-orders/{orderId}/cancel`.
Cancellation releases the reservation and posts zero charge. Any money
already received stays on the visit for cashier settlement.

After room departure, finish and charge work with a recorded actual start.
Already performed work goes straight to result entry and verification.
Unstarted orders require explicit cancellation, including orders that were
claimed. Finalization review identifies `record_refusal_and_cancel`,
`complete_performance`, `record_or_verify_result`, or `verify_result` as
the next action. Verified electronic results remain available through the
existing doctor and assigned-service result GET routes without a printout.

| Error | Meaning |
| --- | --- |
| 400 | Invalid body, supplied key format, cursor or coverage, including duplicate order IDs or coverage supplied for service pricing. |
| 401 / 403 | Missing or invalid authentication, wrong role, missing cashier or service grant, or an unauthorized performer/verifier. |
| 404 | Resource outside the caller's scope, mismatched nested identifiers, inactive or unpriced catalog service, or mismatched attachment. |
| `409 ANCILLARY_DEPOSIT_REQUIRED` | Send the patient to the deposit counter for authorization of this order. |
| `409 ANCILLARY_PATIENT_PAY_UNKNOWN` | Record the confirmed BHYT basis or resolve older unpriced commitments. |
| `409 ANCILLARY_DEPOSIT_AMOUNT` | The proposed receipt does not match the current funding need. |
| `409 ANCILLARY_STALE_DECISION` | Refresh the visit and review the new revision and balance. |
| `409 ANCILLARY_ORDER_STATE` / `ANCILLARY_RESULT_CONFLICT` | Reload the order or result before attempting another transition. |
| `409 ANCILLARY_RESULTS_PENDING` | Resolve the order UUIDs listed in `error.details` before completing or skipping the room. |
| `409 OUTPATIENT_REQUEST_CONFLICT` | This key already identifies different request data. |
| `500 INTERNAL_SERVER_ERROR` | Includes an omitted required `Idempotency-Key` under the current generic header exception mapping. Check the header before retrying. |

## Synthetic two-room example

Pay a `SERVICE` visit with two rooms using the intake example. Call, assign,
and start one room using the room care example. Use the actual response IDs,
fresh command keys, and the separate principals indicated below. Seed the
synthetic blood test at VND 60,000 and X-ray at VND 90,000, then grant the
performer and a distinct verifier access to both services.

| Actor | Request under `/api/v1/hospital/outpatient` | Input and next value |
| --- | --- | --- |
| Physician | `GET /ancillary/catalog` | Read the blood `data[].id` as `serviceId`. |
| Physician | `POST /room-encounters/{encounterId}/ancillary-orders` | Header `Idempotency-Key: demo-blood-order` and the blood order body above. Use `data.order.id` as `orderId`. |
| Performer | `POST /ancillary/services/{serviceId}/orders/{orderId}/start` | Before approval, expect 409 `ANCILLARY_DEPOSIT_REQUIRED`. The order remains available. |
| Cashier | `GET /visits/{visitId}/ancillary-finance` | Read `data.revision` and review the financial orders and balance. |
| Cashier | `POST /visits/{visitId}/ancillary-authorizations` | Header `Idempotency-Key: demo-blood-deposit`. Send `expectedRevision`, `orderIds` and `receivedVnd: 120000`. The 201 response has `data.id`, `decision: ancillary_deposit` and `paymentId`. An identical retry returns 200. |
| Performer | Claim with `/start`, record physical work with `/work-start`, then post `/performance` on the service order. | Send empty bodies. `data.order.stage` becomes `awaiting_result` after performance. |
| Performer | `PUT /ancillary/services/{serviceId}/orders/{orderId}/result-draft` | Send the lab draft above. Use `data.id` as `draftId`. |
| Verifier | `POST /ancillary/services/{serviceId}/orders/{orderId}/result-verification` | Send `{"draftId":"<reviewed-draft-uuid>"}`. The first published `data.revision` is `1`. |
| Physician | `GET /visits/{visitId}/room-encounters/{encounterId}/ancillary-orders/{orderId}/results` | Review `data.current.values` for the ordering room. |
| Physician | `POST /room-encounters/{encounterId}/completion` | After signing an assessment, recording a primary diagnosis and saving the conclusion, send an empty body. The room status becomes `completed`. |

Call, assign and start the other room. Repeat the order, work and verification
steps for X-ray, using its service ID and new keys. Finance now shows VND
60,000 available. Review a fresh revision and use `receivedVnd: 30000` for
the X-ray authorization. Enter the text draft above. After verification and
chart completion, complete that room. This ends the current managed room
workflow. Continue with [visit finalization](API13-MANAGED-PRESCRIPTIONS-AND-FINALIZATION.md#visit-finalization-and-history).
The cashier can settle any remaining amount after the overall conclusion is signed.

On a separate paid `BHYT` visit, start a room, order the service, read a fresh
cashier revision, and use the confirmed-zero `coverage` example above with a
new authorization key. Verify the 201 response has `decision: no_patient_due`,
`data.orders[0].patientPayVnd` equal to zero, and no `paymentId` or
`receivedVnd` fields. Start the order after approval as in the table.

```json
{
  "success": true,
  "data": {
    "id": "40000000-0000-4000-8000-000000000101",
    "visitId": "40000000-0000-4000-8000-000000000102",
    "cashierId": "40000000-0000-4000-8000-000000000103",
    "decision": "no_patient_due",
    "authorizedAt": "2026-12-04T04:20:00Z",
    "orders": [{
      "orderId": "40000000-0000-4000-8000-000000000104",
      "patientPayVnd": 0,
      "coverageReference": "SYNTHETIC-COVERAGE-RECORD"
    }]
  },
  "meta": { "timestamp": "2026-12-04T04:20:00Z" }
}
```

See the [catalog fixtures and verification commands](DEVELOPMENT.md#phase-3-ancillary-verification).
