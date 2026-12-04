# Outpatient database foundation

The Hospital PostgreSQL database owns visits, rooms, financial records, and clinical evidence. User owns accounts and roles. Columns named `*_user_id` record validated User UUIDs without cross-database foreign keys. Clinician profile references use local `doctors.id`. JWKS remains the shared verification service.

| Baseline coverage | Repository evidence |
| --- | --- |
| Active HTTP and persistence | Patients and contacts, doctor profiles and specialties, compatibility encounter registration and clinical history, managed reception queues and room intake, effective examination rates, upfront examination payment and room ticket issuance. |
| SQL foundation with limited or no HTTP workflow | Allergies, patient medical history, diagnosis revisions, follow-up plans, laboratory, medications and prescriptions, attachments, and their history or metadata. V12–V16 reuse their identifiers and protection where relevant. |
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
| Clinical work | Vitals, notes, diagnosis records, conclusions, follow-up and encounter history keep their original `encounter_id`. Findings are room-level for managed encounters. Visit-level final conclusion records its source encounter separately from the closing encounter. The closing encounter must be the last resolved room, recorded by the same actor. All rooms must be completed or skipped and all required ancillary work must be completed or cancelled. A skip records actor, time, and patient-request reason. |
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

Patient registration, search and demographic verification have the existing contracts. Doctor selection, encounter creation and replay retain the existing payloads, status codes and role checks. The existing encounter queues, status, chart and visit history operate on compatibility encounters. Managed rooms are excluded from these APIs until their room-level access model is implemented. Old completed-visit responses therefore retain their one-encounter-per-visit meaning. The two technical proxies for User and JWKS are still mapped and documented, and external diagnostic callers have not been ruled out. The old technical authentication echo is already absent in this Hospital checkout. See the [HTTP workflow index](OUTPATIENT-WORKFLOW.md).

Apply the parent-owned migrations in numerical order with Flyway validation enabled and write traffic quiesced for the V12 backfill. Confirm time and disk capacity for the update and index builds on a restored copy of the largest expected database. Take and test a PostgreSQL backup with PITR coverage before rollout. Each version is transactional. For a failed migration, retain the logs and Flyway history, identify the last successful version, validate the untouched applied checksums and rerun after correcting the failure. If a successfully applied version causes a problem, deliver a forward correction or restore the pre-release backup into a separate instance for controlled recovery. Preserve writes made since the backup when planning recovery. An older application image may fail Flyway validation against a newer history. For a rollback on the upgraded schema, validate a rollback artifact with the complete migration set before deployment. Keep Flyway clean disabled.

## Backend handoff

- **Reception and queues.** The [Phase 1 intake APIs](API10-MANAGED-OUTPATIENT-INTAKE.md) return the paid visit UUID, room UUID, encounter UUID, room ticket UUID and clinic-date scope. Phase 2 can use these identities to call waiting room tickets and recover missed tickets in place. Use the original counter and preserve the transition history. The Phase 1 active reception list already includes missed tickets. Phase 2 owns missed-ticket transitions and recovery.
- **Room care.** Lock the visit first, then the room, patient and clinician as needed. Use the encounter's doctor assignment and the staff assignment table for support staff. Enforce transitions, and write the room status history and clinical audit in the same operation. Preserve patient-requested skip evidence. Resolve applicable room tickets before closing each room. Use separate permissions for cross-room reads and room writes.
- **Ancillary work.** Record the validated orderer, the performer, status events and any correction reason. Write the cashier decision and its coverage in one transaction. Assess available commitments per visit and record a deposit or top-up when needed. Advance linked lab fulfillment and its parent order together, including verification and audit. Retain performed-service charges even if the originating room is later skipped.
- **Finalization and cashier.** Use `lock_managed_visit` before taking child locks. The root revision serializes conflicting commands and forces stale transactions at stronger isolation to retry. Keep room resolution, the finalization decision, and related histories atomic when feasible. After finalization, post the source-linked confirmed charges, any balancing movement, and settlement in the same cashier transaction. Compare the complete canonical request when an actor/request key is reused. A uniqueness conflict alone does not prove an identical replay.
- **Prescribing and pharmacy.** Use the physician's validated identity, audit the signature or replacement, and maintain prescription history. Keep draft replacement and superseding of the original in a single transaction. Authorize stock, price and payment in the pharmacy workflow. Complete the sale in one transaction only when all items are available, using the visit then prescription/sale lock order.

Required-work policy, who may record a skip or delegate finalization, assignment changes, partial or cancelled ancillary performance, deposit allocation rules and authorization amendments, examination coverage amounts, fiscal/payment integrations, post-settlement adjustments, and pharmacy returns require business decisions. Grants, transaction orchestration, audit linking, stock checks and endpoint contracts belong to the later phases. The database guards the structural invariants and records the inputs those phases need.
