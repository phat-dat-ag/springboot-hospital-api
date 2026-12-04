# Managed outpatient intake API

All intake routes begin with `/api/v1/hospital/outpatient`. Send a User-issued
bearer token and `Content-Type: application/json` for JSON bodies. Successful
body responses use the Hospital envelope with the payload under `data` and
`Cache-Control: no-store`.

| Method and route | Authorization | Success |
| --- | --- | --- |
| `POST /reception/tickets` | STAFF | 201 issue, 200 replay |
| `GET /reception/tickets?queue=PRIORITY` | STAFF | 200 active lane |
| `GET /reception/tickets/{ticketId}` | STAFF | 200 ticket |
| `POST /reception/calls` | STAFF | 200 claim or replay, 204 if no waiting ticket |
| `POST /reception/tickets/{ticketId}/category-correction` | STAFF who claimed the normal ticket | 200 cancelled ticket or replay |
| `GET /rooms` | STAFF | 200 active rooms |
| `POST /reception/tickets/{ticketId}/visit` | STAFF who claimed the ticket | 201 visit, 200 replay |
| `GET /visits/{visitId}` | STAFF registrar or actively assigned STAFF cashier | 200 review or paid intake |
| `POST /visits/{visitId}/examination-payment` | Actively assigned STAFF cashier | 201 paid intake, 200 replay |
| `POST /examination-rates` | ADMIN | 201 effective-dated rate |

STAFF also uses the existing patient search and registration APIs. ADMIN has
rate maintenance authority. Cashier access requires a User STAFF bearer and an
active Hospital assignment linked to its UUID subject. The registrar owns their
intake records. The assigned cashier can review and collect for this clinic.
Queue responses omit patient data, visit links and acting staff identifiers.
The visit response omits patient demographics and identifiers. The registrar
already has the patient context through the separate patient APIs.

## Reception and room selection

Issue and call requests both have `requestId` (a client-generated UUID) and
`queue` (`BHYT`, `NON_BHYT`, or `PRIORITY`). Generate separate IDs for
issuance and calling. A successful command can be replayed with the same
actor, ID and queue, including after midnight. A replay returns the same ticket
identity and its current state. A 204 call consumes no request ID.
The ticket's `changedAt` supports [missed-ticket recovery](API11-MANAGED-ROOM-CARE.md#reception-and-room-queue-routes).

Each reception lane has its own sequence starting at 1 per clinic day. Calls
claim the lowest-numbered waiting ticket. The active list contains waiting,
serving and missed tickets ordered by number. Pass `date=YYYY-MM-DD` to select
the original scope or omit it for the current clinic date. Pass the previous
`nextCursor` as `after`, preserving queue and date. Both lists default to 20
items and allow 1 to 100. Room pagination uses a room UUID cursor and returns
`id`, `code` and `name`.

STAFF selects priority explicitly. A priority ticket accepts either `BHYT` or
`SERVICE` pricing. A normal ticket requires its corresponding category. To
correct a wrong normal lane, the claimant calls the category-correction route
with an empty body before registration, then issues and calls a ticket in the
correct lane. Hospital records the cancellation reason and retains the original
ticket history.

Visit registration requires an active patient, one payment category and 1 to
50 distinct active rooms. The patient row lock shares the existing same-day
open encounter check. A scheduled, arrived or in-progress encounter on that
clinic day blocks a second registration. A successful command links its
serving ticket and creates one scheduled, unassigned clinical record per room.
The same actor can replay with the same patient, category and room set in any
order. The initial category and room set are fixed in Phase 1. Changed
registration data under the same ticket returns a conflict.

## Review and confirmation

`awaiting_payment` contains a `quote` with `rateId`, `unitPriceVnd`,
`amountVnd` and `token`. Each room entry includes its room identity and
display data, `encounterId` and `examinationPriceVnd`. Room entries have no
ticket before payment.

The active rate is the single effective range that contains the clinic date at
review or confirmation. PostgreSQL excludes overlapping ranges within each
category. Rates are whole VND and the server multiplies the selected rate by the
number of rooms. ADMIN can schedule the first rate today or later. Subsequent
rates start on a future day after the latest rate's start and any closed range.
Scheduling closes an existing open range at the new start date while preserving
prior applications.

Send the reviewed `quote.token`, a `method` of `CASH` for a positive total or
`NO_AMOUNT_DUE` for a zero total, and the `Idempotency-Key` header. Keys accept
1 to 128 ASCII letters, digits, dots, underscores, tildes and hyphens. Hospital
records the cashier action locally. A payment gateway and other tender methods
are outside the current contract.

Before confirming, Hospital locks the visit and recalculates the amount with the
current rate and room set. A different applicable rate ID requires review even
when the numeric price stays the same. A stale quote returns 409. Retrieve the
visit and review the changed quote before submitting it. The API takes no
client-provided amount.

`paid` contains `payment.id`, `amountVnd`, `method` and `postedAt`. Each
room includes `ticketId`, `ticketNumber`, `ticketDate` and `ticketStatus`.
The payment transition creates one waiting ticket per room using that room's
sequence for the clinic date and marks the reception ticket served. Room array
ordering is for presentation and conveys no care sequence.

If the cashier collected cash and the response was lost, keep the original
actor, visit, key, quote token and method. Retry the identical request without
collecting again. A committed replay returns the same payment and room ticket
identities and numbers. If the prior transaction rolled back, the same key can
attempt payment again. On a stale quote after rollback, review the new amount
and resolve any cash difference with the cashier before confirming. If another
request already posted payment, retrieve the paid visit and use its receipt and
ticket identifiers.

| HTTP | Error and handling |
| --- | --- |
| 400 | Validation error for missing or invalid fields or key, `OUTPATIENT_DUPLICATE_ROOM`, or `OUTPATIENT_PAYMENT_METHOD` |
| 401 / 403 | Missing or invalid bearer, incorrect role, or `OUTPATIENT_ACCESS_DENIED` for insufficient resource or cashier permission |
| 404 | `RESOURCE_NOT_FOUND` for an unknown ticket, managed visit, or unavailable patient |
| 409 | `OUTPATIENT_TICKET_STATE` for an invalid transition, `OUTPATIENT_QUEUE_CATEGORY` for a lane mismatch, or `ENCOUNTER_OPEN_VISIT` |
| 409 | `OUTPATIENT_ROOM_UNAVAILABLE` for a nonexistent or inactive room |
| 409 | `OUTPATIENT_RATE_MISSING`, `OUTPATIENT_RATE_AMBIGUOUS`, `OUTPATIENT_RATE_PERIOD`, or `OUTPATIENT_AMOUNT_RANGE` |
| 409 | `OUTPATIENT_QUOTE_STALE`, `OUTPATIENT_REQUEST_CONFLICT` for changed request data under a used key, or `OUTPATIENT_ALREADY_PAID` for another payment key |
| 500 | Unexpected persistence failure. Visit repricing, payment, allocations, tickets and their state changes roll back together. |

## Synthetic HTTP sequence

Seed five active rooms and one cashier assignment in an isolated database using
the [development guide](DEVELOPMENT.md#phase-1-intake-verification). Substitute
the current clinic date, the five seeded room UUIDs and each response value
shown in angle brackets. Use a new UUID for each new issue or call.

| Actor | Request | JSON body or parameters |
| --- | --- | --- |
| ADMIN | `POST /api/v1/hospital/outpatient/examination-rates` | `{"paymentCategory":"BHYT","effectiveFrom":"<clinic-date>","unitPriceVnd":50000}` |
| ADMIN | `POST /api/v1/hospital/outpatient/examination-rates` | `{"paymentCategory":"SERVICE","effectiveFrom":"<clinic-date>","unitPriceVnd":70000}` |
| Registrar | `POST /api/v1/hospital/outpatient/reception/tickets` | `{"requestId":"10000000-0000-4000-8000-000000000001","queue":"PRIORITY"}` |
| Registrar | `POST /api/v1/hospital/outpatient/reception/calls` | `{"requestId":"10000000-0000-4000-8000-000000000002","queue":"PRIORITY"}` |
| Registrar | `POST /api/v1/hospital/patients` | `{"medicalRecordNumber":"PHASE1-SYNTHETIC","givenName":"Synthetic"}` |
| Registrar | `GET /api/v1/hospital/patients?medicalRecordNumber=PHASE1-SYNTHETIC` | Read the chart UUID from `data.items[0].id`. |
| Registrar | `GET /api/v1/hospital/outpatient/rooms` | Read five active room UUIDs. |
| Registrar | `POST /api/v1/hospital/outpatient/reception/tickets/{ticketId}/visit` | `{"patientId":"<patientId>","paymentCategory":"BHYT","roomIds":["<room1>","<room2>","<room3>","<room4>","<room5>"]}` |
| Cashier | `GET /api/v1/hospital/outpatient/visits/{visitId}` | Review `awaiting_payment` and VND 250,000. |
| Cashier | `POST /api/v1/hospital/outpatient/visits/{visitId}/examination-payment` | Header `Idempotency-Key: phase1-synthetic-payment` and body `{"quoteToken":"<data.quote.token>","method":"CASH"}`. |
| Registrar | `GET /api/v1/hospital/outpatient/visits/{visitId}` | Read `paid`, VND 250,000 and five waiting room tickets. |

The same synthetic flow can use `SERVICE` with the priority lane and the
separate service rate. Use a fresh patient or a new eligible clinic day.
Continue with the [managed room care checkout](API11-MANAGED-ROOM-CARE.md#synthetic-checkout)
after payment.
