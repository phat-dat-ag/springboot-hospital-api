# Outpatient database foundation

The Hospital PostgreSQL database owns visits, rooms, financial records, and clinical evidence. User owns accounts and roles. Columns named `*_user_id` record validated User UUIDs without cross-database foreign keys. Clinician profile references use local `doctors.id`. JWKS remains the shared verification service.

| Baseline coverage | Repository evidence |
| --- | --- |
| Active HTTP and persistence | Patients, compatibility encounters, managed intake, room care, ancillary services, medication lookup, room prescriptions, and clinical visit finalization and history. |
| SQL foundation with limited or no HTTP workflow | Allergies, patient medical history, some clinical revisions and follow-up plans, and attachment metadata. |
| Similar routes with different responsibilities | Reception queue, assigned queue, encounter details, and patient visit history have distinct audiences, filters, and response fields. The two technical proxies have diagnostic contracts. Existing routes are retained. |
| Historical documentation | Earlier roadmaps describe a technical authentication echo already absent from the checked-out controllers. They also describe planned clinic and billing workflows. Use the current API index and this model for implementation and compatibility. |

## Model

```mermaid
erDiagram
    PATIENTS ||--o{ OUTPATIENT_VISITS : registers
    OUTPATIENT_VISITS ||--o{ MEDICAL_ENCOUNTERS : contains
    OUTPATIENT_ROOMS o|--o{ MEDICAL_ENCOUNTERS : hosts
    EXAMINATION_RATES o|--o{ MEDICAL_ENCOUNTERS : priced_at
    MEDICAL_ENCOUNTERS ||--o{ CLINICAL_NOTES : documents
    MEDICAL_ENCOUNTERS ||--o{ ENCOUNTER_STATUS_HISTORIES : records
    MEDICAL_ENCOUNTERS ||--o{ OUTPATIENT_ROOM_STAFF_ASSIGNMENTS : assigns
    OUTPATIENT_QUEUE_COUNTERS ||--o{ OUTPATIENT_TICKETS : numbers
    OUTPATIENT_TICKETS ||--|{ OUTPATIENT_TICKET_EVENTS : records
    MEDICAL_ENCOUNTERS o|--o| OUTPATIENT_TICKETS : receives
    MEDICAL_ENCOUNTERS ||--o{ ANCILLARY_ORDERS : orders
    ANCILLARY_SERVICES ||--o{ ANCILLARY_ORDERS : describes
    ANCILLARY_ORDERS ||--o{ ANCILLARY_RESULT_REVISIONS : yields
    ANCILLARY_AUTHORIZATIONS ||--o{ ANCILLARY_AUTHORIZATION_ORDERS : covers
    ANCILLARY_ORDERS ||--o| ANCILLARY_AUTHORIZATION_ORDERS : authorized_by
    OUTPATIENT_VISITS ||--o{ OUTPATIENT_CHARGES : owes
    OUTPATIENT_VISITS ||--o{ OUTPATIENT_MONEY_MOVEMENTS : posts
    OUTPATIENT_MONEY_MOVEMENTS ||--o{ OUTPATIENT_EXAMINATION_PAYMENT_ITEMS : allocates
    MEDICAL_ENCOUNTERS ||--o| OUTPATIENT_EXAMINATION_PAYMENT_ITEMS : prices
    OUTPATIENT_VISITS ||--o| OUTPATIENT_FINALIZATIONS : closes
    OUTPATIENT_FINALIZATIONS ||--o| OUTPATIENT_SETTLEMENTS : reconciles
    MEDICAL_ENCOUNTERS ||--o{ PRESCRIPTIONS : prescribes
    PRESCRIPTIONS ||--o{ PRESCRIPTION_ITEMS : specifies
    PRESCRIPTIONS ||--o| PHARMACY_SALES : sold_as
    OUTPATIENT_SETTLEMENTS ||--o{ PHARMACY_SALES : permits
    PHARMACY_SALES ||--o{ PHARMACY_SALE_ITEMS : prices
```

| Domain | Source of truth and database rules |
| --- | --- |
| Visit and rooms | `outpatient_visits` owns patient, category, registration date, and registrar. Each `medical_encounters` row owns one room registration, assigned doctor, clinical state, and resolution. Composite keys protect patient, category, rate snapshot and room identity. A managed visit may exist briefly without rooms during registration. Its open or finalized state follows the presence of its unique `outpatient_finalizations` row. |
| Rates | Half-open effective date ranges are independently nonoverlapping for BHYT and service. An open rate can be closed without invalidating existing applications. Each room points to the rate and immutable applied amount. Five rooms at a synthetic VND 50,000 rate yield a VND 250,000 upfront examination payment. |
| Queues | The key is clinic date and either a reception lane or a room. `issue_outpatient_ticket` allocates a number transactionally, starting at 1 for each new scope. Reuse the original UUID and request scope on retry. Tickets move from waiting to serving or missed. A missed ticket stays active and can be called directly into serving. Served and cancelled tickets leave the active queue. The trigger keeps each transition with actor, instant, visit link, and optional reason. Room issuance requires the examination payment to have been recorded. |
| Clinical work | Vitals, notes, diagnoses, room conclusions and encounter history retain their own `encounter_id`. The last resolved room is identified by `resolution_revision`, which is captured under the visit lock. Its assigned physician signs a separate overall conclusion and immutable evidence. A staff-recorded skip keeps its own actor, reason, and time. |
| Ancillary | `ancillary_services` classifies work including lab and imaging. `ancillary_orders` owns ordering room, doctor, performer, and work state. The same-visit coverage join links each order to a cashier decision independently of any payment. Ordered work cannot enter progress or complete without coverage. Verified generic results are immutable revisions and may reference existing same-visit attachment metadata. Existing lab orders, items and verified components can link to the managed order. Explicit cancellation and correction reasons preserve provenance. |
| Finance | `outpatient_charges` posts one active charge per source, with patient-pay and BHYT-covered amounts. A valid skip has zero basic examination charge. `outpatient_money_movements` records payment, deposits, top-ups, collections, refunds and matching reversals. Examination payments are separate from deposits. Authorization against an existing balance or zero patient due does not create a money movement. Posted rows are immutable. The settlement reconciles total active charges and previous money against the exact collection, refund or zero balance. |
| Pharmacy | A room prescription retains its physician, item quantities, signature, signed content and replacement lineage. A sale is separately keyed to the prescription and a completed visit settlement. Each sale line references the exact prescribed quantity. Posting requires every item and exact payment at the stored unit prices. Posted sales and their lines are immutable. |

Amounts are whole VND in `bigint` columns. Aggregations use exact PostgreSQL numeric arithmetic. Pharmacy line quantities retain the existing three-decimal precision and each line extension must be an integer VND amount. No conversion or coverage formula is encoded. Instants use `timestamptz`. Callers must pass the date from the configured clinic clock, which defaults to `Asia/Ho_Chi_Minh`. Date changes begin a new counter scope and leave older tickets available by their original scope. Internationalized display dates belong at the API boundary.

## Compatibility and rollout

| Migration | Change |
| --- | --- |
| V12 | Introduce visit and room ownership, an effective rate catalog, and clinical finalization identity. Backfill one visit per existing encounter using the existing encounter UUID, patient and creation time. Preserve the encounter's ID, status, update time, clinical content and foreign-key references. |
| V13 | Add scoped ticket allocation, ticket history, ancillary orders and result revisions. Provide optional links to existing lab and attachment records. |
| V14 | Add cashier decisions and order coverage, immutable charge and money ledgers, the finalization gate, and reconciled settlement. |
| V15 | Extend the prescription signature reference, add separate pharmacy sale and sale lines, and provide ancillary event history. |
| V16 | Add traceable room staff assignments and require managed laboratory performance to follow its linked ancillary authorization. |
| V17 | Audit reception calls and the serving ticket's link to a visit. Allow repricing only while the scheduled room is unpaid and preserve the final rate and pricing date. Add cashier assignments, payment method and reviewed quote evidence, and immutable room allocations. |
| V18 | Add revocable physical-room operator grants, physician assignment events, and room call replay records. Enforce one serving ticket per physical room. Existing ticket and encounter identifiers are preserved. |
| V19 | Add tariff snapshots, order replay keys, approved patient-pay amounts, active service grants, performed work, and result drafts. Bind posted ancillary charges to the performed order and its approved price split. Preserve older rows and verified revisions. |
| V20 | Add managed prescription request provenance, draft revisions, item medication snapshots, and immutable finalization request and reviewed evidence. Permit editing only unsigned draft items. The responsible physician signs the distinct overall conclusion, independently of the room resolver. |
| V21 | Add separately unique nullable CCCD and BHYT fields. Use the existing MRN as the stable hospital-issued patient number. |
| V22 | Store reception display numbers alongside the existing queue sequence, preserving historical numbers and room queue behavior. |
| V23 | Add outpatient departments, room membership, doctor affiliations, shift labels, and planned date/shift/room assignments. |

## Phase 1 transactional guarantees

Reception numbers use the existing date and lane counters. A call locks the
oldest waiting row and records its request ID, ticket and actor together with
the ticket's history event. Registration locks the claimed ticket before
creating its visit and links it in that same transaction. Later registration
requests find the original immutable link. The patient lock applies the same
clinic-day open-encounter rule as compatibility registration. The initial room
set is unique per visit and uses the visit's single payment category.

Payment locks the visit first and serializes use of an actor's ledger key.
The server rechecks room availability and the effective rate, matches the
reviewed quote, and stamps the applied rate and clinic date on each room.
It then writes one ledger movement, one allocation per encounter, one waiting
ticket per room, the reception transition and an audit event. The money guard
checks the full amount against the persisted room snapshots. The allocation
links the immutable ledger entry to each room's amount. The examination
charges in `outpatient_charges` retain their completed-work rule. The
allocations provide the paid amount per room for Phase 5 to reconcile a
patient-requested skip.

The V17 additions accept existing V16 rows with no Phase 1 method, quote or
applied pricing date. The prior registration date remains the effective-date
reference for those room snapshots. V1–V16 retain their checksums.

V1–V11 keep their original Flyway checksums. Historical encounters and encounters created through the legacy HTTP workflow have one compatibility visit with the same UUID. Their physical room, category, rate and payment are unknown. Those fields stay null and no new clinical, cashier, queue, pharmacy or finalization events are inferred. The encounter status remains authoritative for compatibility visits. Existing signed prescriptions and results retain their historical provenance, and the new signature or workflow links remain unknown until recorded by a supported command.

Patient registration, search and demographic verification have the existing
contracts. Doctor selection and compatibility encounter creation, replay,
queues, detail, status and history retain their existing scope. The shared
chart routes support a separate managed authorization path for the currently
assigned DOCTOR and the paid room encounter. Compatibility history retains
its one-encounter-per-visit meaning. The technical User and JWKS proxies stay
available. See the [workflow index and retirement inventory](OUTPATIENT-WORKFLOW.md).

## Phase 2 room lifecycle and locking

A room command uses a per-room advisory lock, checks its active operator
grant when applicable, locks the managed visit root, and locks the encounter,
ticket and patient. Doctor actions then check the local profile under lock.
Chart writes lock the same visit root and encounter before child records.
Chart reads take a shared visit lock before verifying the current assignment.
The unique serving-ticket index protects physical room occupancy across
clinic dates. Review pre-existing serving room tickets before upgrading any
database that has used direct SQL to operate room queues.

Arrival creates the encounter-scoped support assignment. Physical-room grants
authorize queue and operational actions. Physician changes write append-only
events and replace the current `medical_encounters.doctor_id` atomically.
The assignment association changes independently of chart authorship.

Completion and skip resolve only the selected encounter. Completion posts the
`served` ticket transition. Skip posts `cancelled` and preserves the patient's
reason on the room and its status history. Both outcomes retain the actor and
resolution instant. The visit revision on the last resolved room identifies
it for clinical finalization. The paid allocation remains linked to that room
for later settlement.

Apply the parent-owned migrations in numerical order with Flyway validation enabled and write traffic quiesced for the V12 backfill. Confirm time and disk capacity for the update and index builds on a restored copy of the largest expected database. Take and test a PostgreSQL backup with PITR coverage before rollout. Each version is transactional. For a failed migration, retain the logs and Flyway history, identify the last successful version, validate the untouched applied checksums and rerun after correcting the failure. If a successfully applied version causes a problem, deliver a forward correction or restore the pre-release backup into a separate instance for controlled recovery. Preserve writes made since the backup when planning recovery. An older application image may fail Flyway validation against a newer history. For a rollback on the upgraded schema, validate a rollback artifact with the complete migration set before deployment. Keep Flyway clean disabled.

## Phase 3 ancillary work and finance

Phase 3 uses `ancillary_orders` for room and clinician provenance and the
immutable tariff snapshot. `ancillary_authorizations` records the cashier
decision and optional funding movement. Its order coverage contains the
confirmed patient amount and BHYT evidence reference where applicable.
The visit lock serializes financial decisions and all order transitions.

`ancillary_performances` records the incurred work. Performance posts one
source-linked `outpatient_charges` row against the approved split. Balance
calculation counts each noncancelled approved order once, as a commitment
until performance and as performed cost thereafter. Cancellation before
performance releases that commitment while keeping the receipt and approval.
Drafts use `ancillary_result_drafts`; verification or correction appends an
immutable `ancillary_result_revisions` row and links its clinical audit event.

## Phase 4 finalization and Phase 5 handoff

`outpatient_finalizations.visit_id` is the clinical finalization identity. The
row identifies the responsible encounter, signing physician profile, User
actor and signature time. `evidence` preserves the reviewed room outcomes,
signed prescriptions and verified result revisions. The current room status,
skip reason and resolver remain on `medical_encounters`. V20 leaves historical
finalizations and legacy prescriptions intact, with new provenance absent
when it was never recorded.

Settlement takes the finalized visit lock before reading financial inputs. Use
`outpatient_examination_payment_items` for original room allocations and
`medical_encounters.status` to exclude validly skipped rooms from basic fees.
Use `ancillary_authorization_orders` for approved patient-pay amounts and
coverage references. Match performed work via `ancillary_orders` and its
source-linked `outpatient_charges`. Use `outpatient_money_movements` and its
active view for the original examination payment, deposits, and top-ups.
The [cashier settlement API](API15-CASHIER-SETTLEMENT.md) posts the visit's
balancing movement and preserves the reviewed allocation and charge totals.

## Pharmacy purchase and inventory

V28 adds pharmacy assignments, product prices and stock units, lot balances,
and an append-only receipt and dispensing ledger. The checkout still uses
`pharmacy_sales` and `pharmacy_sale_items`. V15 supplies one sale per
prescription and validates the paid amount against the complete signed item
list. V28 reviewed sales also require matching stock deductions for every
line and completion in the creating transaction. Historical sales retain
their existing payment and line values.

Purchase locks the visit, prescription, and relevant product rows in that
order. Product locks are sorted by medication UUID. Stock receipt and price
changes use the same product rows. The movement trigger checks eligible lot
expiry and stock again when writing each deduction. See the
[pharmacy API](API16-PHARMACY-PURCHASE.md) for setup and example requests.

## Backend handoff

- **Reception and room care.** The [Phase 2 APIs](API11-MANAGED-ROOM-CARE.md) use the original ticket, encounter and visit IDs to recover missed tickets, assign a physician and resolve rooms independently. Only the currently assigned physician can chart in an in-progress paid room.
- **Phase 4 ancillary readiness.** Under the managed visit lock, query required
  orders across the entire visit and their current verified result revisions.
  Order states `ordered` and `in_progress` are unresolved. A completed order
  must have verified evidence; a cancelled order retains its cancellation
  history. Retain room attribution when assembling the visit-wide conclusion.
- **Phase 5 ancillary settlement.** Read approved patient amounts from
  `ancillary_authorization_orders`, performed events from
  `ancillary_performances`, and active charges keyed to `ancillary_order_id`.
  Reconcile against the existing examination payment, ancillary deposits and
  top-ups in `outpatient_money_movements`. Zero-receipt approvals count as
  permission and coverage, with no money movement.
- **Finalization and cashier.** Use `lock_managed_visit` before taking child locks. The root revision serializes conflicting commands and forces stale transactions at stronger isolation to retry. Keep room resolution, the finalization decision, and related histories atomic when feasible. After finalization, post the source-linked confirmed charges, any balancing movement, and settlement in the same cashier transaction. Compare the complete canonical request when an actor/request key is reused. A uniqueness conflict alone does not prove an identical replay.
- **Prescribing and pharmacy.** Use the physician's validated identity, audit the signature or replacement, and maintain prescription history. Keep draft replacement and superseding of the original in a single transaction. Authorize stock, price and payment in the pharmacy workflow. Complete the sale in one transaction only when all items are available, using the visit then prescription/sale lock order.

Required-work policy, who may record a skip or delegate finalization, assignment changes, partial or cancelled ancillary performance, deposit allocation rules and authorization amendments, examination coverage amounts, fiscal/payment integrations, post-settlement adjustments, and pharmacy returns require business decisions. Grants, transaction orchestration, audit linking, stock checks and endpoint contracts belong to the later phases. The database guards the structural invariants and records the inputs those phases need.
