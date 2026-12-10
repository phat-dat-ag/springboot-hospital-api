# Pharmacy purchase and dispensing

Every route below is relative to `/api/v1/hospital/outpatient/pharmacy`.
Responses use the Hospital envelope and `Cache-Control: no-store`.

## Permissions and setup

An active `STAFF` bearer and an active pharmacy assignment are required
to list prescriptions, review and dispense a purchase, or read a receipt.
Authorized data administrators provision assignments using the same
reference-data convention as outpatient operator and cashier assignments.
Insert the verified STAFF account UUID as
`pharmacy_staff_assignments.staff_user_id` and the administrator's account
UUID as `assigned_by_user_id`. End access by setting `ended_at` and
`ended_by_user_id` together. Dispensing requires a separate pharmacy assignment.
Inventory setup uses an `ADMIN` bearer.

| Request | Purpose |
| --- | --- |
| `PUT /catalog/{medicationId}` | Set a whole-VND price and stock unit for an active medication in the existing catalog. Returns 200. |
| `POST /catalog/{medicationId}/stock-receipts` | Receive positive stock into a named lot with a known expiry date. Returns 201 or 200 for exact replay. |

Example setup requests use synthetic data.

```json
{"stockUnit":"tablet","unitPriceVnd":1500}
```

```json
{
  "requestId":"40000000-0000-4000-8000-000000000001",
  "lotNumber":"SYNTHETIC-LOT-01",
  "expiresOn":"2099-01-01",
  "quantity":50
}
```

The stock unit is fixed once configured and must match the signed
`quantityUnit` after trimming spaces. Case matters. A unit mismatch requires
checking the signed prescription with the clinician. There is no automatic
pack conversion or substitution. Prices may change. The same medication and
lot number keep their original expiry date. Stock is eligible through the
expiry date in the clinic calendar. The system selects the earliest expiry
first and uses the lot UUID to break ties.

## Find a settled visit

Send the patient's hospital MRN to `POST /visits/lookup` with an active
STAFF pharmacy assignment. Matching uses the exact, case-sensitive MRN after
trimming outer whitespace. The lookup returns settled visits with at least
one current signed room prescription, including visits with dispensed
prescriptions so staff can find their receipts.

```json
{"medicalRecordNumber":"MRN-EXAMPLE","size":20}
```

The response lists `visitId`, `registrationDate`, `receptionNumber`, and
`settledAt`. Select the visit by date and reception number, then open
`GET /visits/{visitId}/prescriptions`. Unknown and inactive charts and
patients with no eligible visits return an empty list. Missing pharmacy
assignment returns 403. Follow `nextCursor` as `after` with the same MRN.
Page size defaults to 20 and allows 1–50. Hospital audits each disclosed
visit. Payments and dispensing go through the purchase endpoint.

## Buy a complete prescription

| Request | Response |
| --- | --- |
| `GET /visits/{visitId}/prescriptions` | Current signed prescriptions and their original rooms, items, quantities, and `purchaseStatus`. Use `after` from `nextCursor` for the next page. Page size is 1–50 and defaults to 20. |
| `GET /visits/{visitId}/prescriptions/{prescriptionId}/review` | Item prices, total, item blockers, `canPurchase`, and a `reviewToken` when the full prescription can be priced. |
| `POST /visits/{visitId}/prescriptions/{prescriptionId}/sale` | Confirm the reviewed local payment and dispense every item together. Returns 201 or 200 for an exact replay. |
| `GET /visits/{visitId}/prescriptions/{prescriptionId}/sale` | Completed receipt with recorded quantities, prices, line amounts, total, payment reference, actor, and originating room. |

Only a visit with a posted outpatient settlement is eligible. The list shows
`available` for a current signed prescription without a sale and `dispensed`
for a completed sale. An outstanding historical sale can appear as
`sale_pending` and requires operational follow-up. Each new purchase is
independent. For example, if five prescriptions are signed, the patient can
buy prescriptions 2 and 5 in two separate purchases and leave 1, 3, and 4
available. Buying nothing requires no pharmacy action. In either case the
visit retains its clinical and cashier closure.

For a prescription of two tablets at 1,500 VND each, the review returns the
full signed item, `unitPriceVnd: 1500`, `lineTotalVnd: 3000`, and
`totalVnd: 3000`. Review checks the sum required across all lines for the same
medication. A shortage adds a blocker on each affected line. If all prices are
known, a review token can still be present when stock is short. Replenishment
can make that quote purchasable if its priced inputs are unchanged.

Confirm with the token from the review, after collecting the reviewed amount
under the local pharmacy payment convention.

```json
{
  "requestId":"40000000-0000-4000-8000-000000000002",
  "reviewToken":"<server-issued-64-hex-token>"
}
```

The body contains only the request UUID and quote token. Hospital derives
payment and dispensing quantities from the server review. It commits the sale,
payment reference, all inventory movements, and audit in one transaction.
Pharmacy payments are separate from the outpatient settlement ledger. Retry
an uncertain response with the same prescription route,
pharmacy actor, request UUID, and token. A price change requires a fresh
review. The receipt continues to show its originally posted amounts.

| Status and code | Action |
| --- | --- |
| 400 `INVALID_REQUEST` | Check the request fields, quantities on a stock receipt, or expiry date. |
| 403 `OUTPATIENT_ACCESS_DENIED` | Check the role and active pharmacy assignment. |
| 404 `RESOURCE_NOT_FOUND` | Check the visit and prescription scope, or whether a receipt has posted. |
| 409 `PHARMACY_SETTLEMENT_REQUIRED` | Complete cashier settlement first. |
| 409 `PHARMACY_PRESCRIPTION_INELIGIBLE` | Select the current signed version. |
| 409 `PHARMACY_ITEMS_UNAVAILABLE` | Read the item IDs and codes in `error.details`. Resolve shortages, missing prices, unit mismatches, or a line total that falls between whole VND amounts. |
| 409 `PHARMACY_REVIEW_STALE` | Review the current price and prescription again. |
| 409 `PHARMACY_ALREADY_DISPENSED` | Read the existing receipt. Only the original confirmation can replay a sale. |
| 409 `PHARMACY_SALE_PENDING` | The prescription has a historical open sale that needs operational follow-up. |
| 409 `OUTPATIENT_REQUEST_CONFLICT` | Use a new UUID for a different purchase or stock receipt. |
| 409 `PHARMACY_PRODUCT_UNAVAILABLE`, `PHARMACY_STOCK_UNIT_CONFLICT`, or `PHARMACY_LOT_CONFLICT` | Check configured product, stock unit, and lot expiry before receiving stock. |
