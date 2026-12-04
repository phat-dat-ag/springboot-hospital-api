# Managed ancillary orders, authorization, and results

All routes below use `/api/v1/hospital/outpatient`. Send a User-issued bearer
and JSON for requests with a body. Successful responses use the Hospital
envelope and `Cache-Control: no-store`.

| Method and route | Authorization and response |
| --- | --- |
| `GET /ancillary/catalog` | Eligible DOCTOR. Lists active priced services and optional BHYT patient-pay estimates. |
| `POST /room-encounters/{encounterId}/ancillary-orders` | Currently assigned eligible DOCTOR in a paid, started room. Returns 201 or 200 replay. |
| `GET /room-encounters/{encounterId}/ancillary-orders` | Currently assigned DOCTOR for that started room. Returns the orders and the clinical requests. |
| `POST /room-encounters/{encounterId}/ancillary-orders/{orderId}/cancel` | Currently assigned eligible DOCTOR. Cancels ordered or started work before performance. |
| `GET /visits/{visitId}/ancillary-finance` | STAFF with an active cashier assignment. Returns the visit revision, balances and financial order list. |
| `POST /visits/{visitId}/ancillary-authorizations` | Assigned STAFF cashier. Commits approval and any money received. Returns 201 or 200 replay. |
| `GET /ancillary/services/{serviceId}/worklist` | STAFF with an active grant for the selected service. Lists ordered and in-progress work. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/start` | STAFF granted the service. Claims a specific approved order. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/performance` | The same currently granted performer. Posts the performed service and its charge. |
| `PUT /ancillary/services/{serviceId}/orders/{orderId}/result-draft` | Performer for the initial result. The performer or an assigned verifier can enter a correction. |
| `POST /ancillary/services/{serviceId}/orders/{orderId}/result-verification` | STAFF with a verifier grant for the service, distinct from the draft author. |
| `GET /ancillary/services/{serviceId}/orders/{orderId}/results` | STAFF granted the service. The draft author and verifier can read drafts. |
| `GET /visits/{visitId}/room-encounters/{encounterId}/ancillary-orders/{orderId}/results` | Currently assigned DOCTOR for the ordering room. Returns verified revisions. All three IDs must match. |

Catalog, order lists, and worklist use a UUID `after` cursor. Supply the last
item's ID or `order.id` from the preceding page. Cashier order pagination uses
the same cursor. Result history uses `before` with the last revision number.
Lists accept `size` from 1 through 100 (default 20). The current verified result
stays visible while paging through older revisions. Finance and operations
return minimal identifiers and stage data. The cashier view omits the clinical
request and results.

## Order and cashier workflow

Create an order with an `Idempotency-Key` and this body:

```json
{"serviceId":"<catalog-service-uuid>","clinicalRequest":"Synthetic hemoglobin request.","required":true}
```

The server snapshots the configured tariff and an optional BHYT patient-pay
estimate. `required` is an explicit decision by the ordering physician. The
visit's payment category applies to every order. Use a new key for an
intentional repeat. Reuse the original key with the same room, service,
required flag, and clinical request to recover the committed order.

The cashier view shows the examination payment, deposits, top-ups, approved
commitments awaiting performance, and performed patient-pay amounts. The latter
two are disjoint. Available funds equal deposits plus top-ups minus both
amounts. Cancelled unperformed orders release their commitments and retain
their approval history. Pending orders and their estimates remain visible for
review.

Send an `Idempotency-Key` and the revision from the cashier view:

```json
{"expectedRevision":17,"orderIds":["<order-uuid>"],"receivedVnd":120000}
```

The cashier selects up to 50 distinct orders. For service pricing, the
snapshotted tariff is the patient amount. For BHYT, record confirmed amounts
from supported coverage evidence for each selected order:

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

The reference identifies the authorized coverage evidence. Keep identifying
patient information out of the reference. Estimates are informational. A
missing BHYT confirmation blocks approval, even if an estimate is zero.
The recorded split allocates the tariff between confirmed patient payment and
the BHYT-covered remainder. Hospital makes no insurer call.

The first collection is `ancillary_deposit`. A later shortfall uses
`ancillary_top_up`. When collection is needed, send the cash actually received,
at least the shortfall. An approved surplus remains available. When funds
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

## Performance and result lifecycle

Orders begin in `ordered` with stage `awaiting_authorization`. Approval changes
the stage to `authorized`. The start request claims the order and changes its
status to `in_progress`. Both start and performance recheck the order's own
coverage. Performance records the time, moves the stage to `awaiting_result`,
and posts the fixed patient/BHYT charge against that exact order. An identical
performance retry by its performer returns the existing work.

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
current verified revision and a reason:

```json
{"expectedRevision":1,"numericValue":13.5,"unit":"g/dL","correctionReason":"Synthetic value rechecked."}
```

Correction verification appends a new revision with its predecessor, reporter,
verifier, timestamps and audit reference. The previous verified result remains readable while
a correction is pending. The charge stays linked to the original performed
service.

Required unresolved orders block Phase 2 completion only in their ordering
room. Skip requires resolving every pending order in that room. The assigned
physician can cancel unperformed work with `{"reason":"Patient requested cancellation."}`.
Performed work proceeds through verification and retains its charge and history.

| Error | Meaning |
| --- | --- |
| 401 / 403 | Missing or invalid authentication, wrong role, missing cashier or service grant, or an unauthorized performer/verifier. |
| 404 | Resource outside the caller's scope, mismatched nested identifiers, inactive or unpriced catalog service, or mismatched attachment. |
| `409 ANCILLARY_DEPOSIT_REQUIRED` | Send the patient to the deposit counter for authorization of this order. |
| `409 ANCILLARY_PATIENT_PAY_UNKNOWN` | Record the confirmed BHYT basis or resolve older unpriced commitments. |
| `409 ANCILLARY_DEPOSIT_AMOUNT` | The proposed receipt does not match the current funding need. |
| `409 ANCILLARY_STALE_DECISION` | Refresh the visit and review the new revision and balance. |
| `409 ANCILLARY_ORDER_STATE` / `ANCILLARY_RESULT_CONFLICT` | Reload the order or result before attempting another transition. |
| `409 ANCILLARY_RESULTS_PENDING` | Resolve the order UUIDs listed in `error.details` before completing or skipping the room. |
| `409 OUTPATIENT_REQUEST_CONFLICT` | This key already identifies different request data. |

## Synthetic two-room example

1. Pay a two-room service visit through Phase 1. Call, assign, and start the
   first room through Phase 2.
2. Order the configured synthetic blood test priced at VND 60,000. Before
   approval, try to start it and expect `ANCILLARY_DEPOSIT_REQUIRED`.
3. The cashier reads the visit finance view, then posts the VND 120,000
   receipt and approves the blood test. Service staff start and perform it.
   Submit the lab draft above and have a different verifier publish it.
4. Complete the first room after signing its assessment, recording a primary
   diagnosis and saving its conclusion. Call, assign and start the second room.
5. Order the synthetic X-ray priced at VND 90,000 in the second room. With
   VND 60,000 still available, collect a VND 30,000 top-up and authorize the
   X-ray. Perform it, enter the text report, verify, and complete its room.
6. On a separate synthetic BHYT visit, use the explicit confirmed-zero
   example above and confirm that approval has no funding movement.

See the [catalog fixtures and verification commands](DEVELOPMENT.md#phase-3-ancillary-verification).
