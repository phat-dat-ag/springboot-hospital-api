# Reception identity and outpatient scheduling

## Look up or create a patient after calling a reception ticket

Call the ticket through the [managed intake API](API10-MANAGED-OUTPATIENT-INTAKE.md).
Use the **ticket UUID** in requests. The public number is for display and queue
pagination. The patient UUID returned by lookup or registration is the `patientId`
used when registering the visit. The MRN is the hospital-issued patient number.

These routes use the Hospital bearer token and standard success and error envelopes.
`STAFF` must own the serving ticket and use it before the ticket is linked to a
visit. The identifier is sent in the body and is not echoed in the result. A
successful lookup records a patient-identity verification access event.

```http
POST /api/v1/hospital/outpatient/reception/tickets/<ticket-uuid>/patient-lookup
Content-Type: application/json

{"type":"CCCD","value":"000123456789"}
```

Choose one `type` from `CCCD`, `BHYT`, or `MRN`. `value` is a nonblank JSON string
of up to 256 characters. Matching is exact and preserves leading zeroes. Lookup
returns 200 with `data.id`, `data.medicalRecordNumber`, and demographics. It
returns 404 for an unknown active chart or ticket, 403 for another claimant, or
409 `OUTPATIENT_TICKET_STATE` when the ticket is no longer available for lookup.

```http
POST /api/v1/hospital/outpatient/reception/tickets/<ticket-uuid>/patient
Content-Type: application/json

{"givenName":"Synthetic"}
```

Create returns 201 with the same chart representation as existing patient
registration, including a generated `MRN-` number. Optional demographic and
contact inputs follow the [patient registration guide](API1-PATIENT-REGISTRATION.md).
To set identifiers at creation, add `"identifiers":{"cccd":"000123456789"}`
or supply `bhyt` or both. Each successful create creates a chart. Use the
returned UUID with `POST /reception/tickets/{ticketId}/visit`.

```http
PATCH /api/v1/hospital/patients/<patient-uuid>/identifiers
Content-Type: application/json

{"cccd":"000123456789","bhyt":"00075819"}
```

`STAFF` can add or correct identifiers on an active chart. The request requires
at least one nonblank string. Omitted or null fields retain their values. A
successful update returns 204 with an audit record. Create and update return
409 `PATIENT_CCCD_CONFLICT` or `PATIENT_BHYT_CONFLICT` if a value belongs to
another chart. The constraints apply separately by type, including inactive
charts, and accept multiple missing values. Existing patient endpoints keep
their current contracts, including caller-supplied MRN on `POST /patients`.

## Reception display numbers

| Reception lane | New public numbers | Eligible payment categories |
| --- | --- | --- |
| `BHYT` | 1000–1999 | `BHYT` |
| `PRIORITY` | 2000–2999 | `BHYT`, `SERVICE` |
| `NON_BHYT` | 3000–3999 | `SERVICE` |

Numbers are allocated per clinic date and lane. Previously issued tickets keep
their numbers and UUIDs. If a historical number occupies a slot in its lane,
new issuance skips it. Use the returned `nextCursor` as `after`. The queue and
its paging follow issuance order even when older numbers fall outside the new
range. A committed replay returns the original number. A full lane returns 409
`OUTPATIENT_RECEPTION_CAPACITY`. Room ticket numbering keeps its existing scope.

## Plan doctor assignments

Routes are under `/api/v1/hospital/outpatient/scheduling`. `STAFF`, `DOCTOR`,
and `ADMIN` can read. Changes require `ADMIN`. Use existing Hospital room and
doctor profile UUIDs. Doctor catalog reads use active local profiles. The
existing manual physician selection and assignment apply their usual live
eligibility checks independently.

List responses contain `data.items` and, when more records are available,
`data.nextOffset`. Use `offset` (default 0) and `size` (default 20, range 1–100).

| Method and route | Use |
| --- | --- |
| `GET /departments`, `GET /shifts` | List available department and shift records. |
| `POST /departments`, `POST /shifts` | Create a catalog entry with `code` and `name`. Returns 201, or 409 for a duplicate code. |
| `GET /rooms`, `GET /doctors` | List active rooms or doctor profiles. Optional `departmentId` filters the results. |
| `PUT /rooms/{roomId}/department` | Set an active room’s department with `{"departmentId":"<uuid>"}`. |
| `GET /doctors/{doctorId}/departments` | List an active doctor’s affiliations. |
| `PUT` or `DELETE /doctors/{doctorId}/departments/{departmentId}` | Ensure the affiliation exists or is absent. Returns 204. |
| `GET /assignments?date=2030-05-20&shiftId=<uuid>&roomId=<uuid>` | Query by all three fields. Returns 200 and a list, empty when no records match. |
| `POST /assignments` | Create a planned assignment. Returns 201 with the assignment UUID. |
| `PUT /assignments/{assignmentId}` | Replace the date, shift, room and doctor of an assignment. Returns 200. |
| `DELETE /assignments/{assignmentId}` | Remove a planned assignment. Returns 204. |

```json
{"code":"AM","name":"Morning clinic"}
```

```json
{"date":"2030-05-20","shiftId":"<shift-uuid>","roomId":"<room-uuid>","doctorId":"<doctor-uuid>"}
```

Shifts are configured labels with a code and name. `date` is the clinic calendar
date. The same doctor, room, shift and date combination returns 409
`OUTPATIENT_SCHEDULE_CONFLICT`. Unknown references or assignment targets return
404 on create or edit. Multiple doctors can be planned in one room and shift.
Roster changes do not alter the doctor, clinical timestamps, or other fields on
room encounters. Existing rooms can remain without a department during setup.

V21 has no external-identifier backfill because V20 has no source columns.
If existing external data must be imported, PostgreSQL enforces
`uq_patient_citizen_id` and `uq_patient_health_insurance`. Resolve conflicting
identity ownership before import. Existing chart rows remain intact.
