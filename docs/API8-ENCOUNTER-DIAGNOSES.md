# P05 diagnosis catalog and encounter diagnosis recording

For a managed visit, the encounter UUID identifies one room. Shared diagnosis
and conclusion routes use that room's current assignment, and completion uses
the [managed room route](API11-MANAGED-ROOM-CARE.md#assignment-and-room-status-routes).

All routes require a current DOCTOR bearer and an active linked doctor
profile. Encounter operations also require current assignment. Successful
responses use APIResponse and Cache-Control: no-store.

| Request | Behavior |
| --- | --- |
| GET /api/v1/hospital/diagnosis-codes | Lists active catalog entries. Optional q is a case-insensitive literal substring of code or description, up to 100 characters. |
| GET /api/v1/hospital/encounters/{id}/diagnoses | Lists active diagnoses for an assigned encounter, primary first. Records an access audit before returning. |
| POST /api/v1/hospital/encounters/{id}/diagnoses | Records a diagnosis for an assigned IN_PROGRESS encounter with an active catalog code. Returns 201. |

Both GET routes accept zero-based page (default 0) and size (1–50, default 20).
The response includes items, page, size, and hasNext. Copy the catalog
entry id into diagnosisCodeId when recording a diagnosis.

```json
{
  "diagnosisCodeId": "<active-catalog-uuid>",
  "primary": true,
  "clinicalDescription": "Synthetic assessment for API testing."
}
```

The doctor and diagnosis timestamp are assigned by the service and database.
The description is optional and limited to 2,000 characters. Primary defaults
to false for accompanying diagnoses. The recorded code, system, version and
display description are captured when the diagnosis is stored. Catalog edits
leave that recorded information readable. The diagnosis, initial history and
write audit commit atomically.
The existing database indexes enforce one active primary and one active
instance of the same code per encounter. A duplicate returns `409 ENCOUNTER_DIAGNOSIS_CONFLICT`.

Other roles receive 403. A doctor outside the assignment receives 404,
as does a request for a missing or inactive catalog entry. A write outside
`in_progress` returns `409 CLINICAL_ENCOUNTER_NOT_IN_PROGRESS`. An unavailable catalog entry returns `DIAGNOSIS_CODE_NOT_FOUND`. A failed required audit withholds data or rolls back the write. See [User lookup failures](DEVELOPMENT.md#authentication-and-user-lookup-failures).

To test with Swagger, use an existing approved catalog entry or an authorized
synthetic fixture in an isolated database. The public API has no catalog
maintenance operation.

## Record the separate conclusion

Use `PUT /api/v1/hospital/encounters/{id}/conclusion` with the assigned DOCTOR
token and the in-progress encounter UUID. Use the room encounter UUID for a
managed visit.

~~~json
{"conclusion":"Synthetic visit concluded."}
~~~

The `conclusion` field is required, nonblank, and limited to 4,000 characters. The server
rejects control NUL characters. A successful 200 returns data.conclusion and
data.updatedAt. PUT replaces the previous conclusion and appends a write
audit. `GET /api/v1/hospital/encounters/{id}/conclusion` takes no query or body.
It returns a 200 envelope containing the encounter's conclusion view, omitting
the conclusion text when unset. The same current assignment and chart read
rules apply. Writes after completion return `409 CLINICAL_ENCOUNTER_NOT_IN_PROGRESS`.
Assessment, structured diagnosis, and conclusion are stored independently.
The conclusion is scoped to the encounter. For managed care it records the
room's clinical summary. Room completion is a separate request.

Use `GET /api/v1/hospital/conclusion-templates` to list active `code` and `text`
values for an eligible doctor. The catalog uses the same `page`, `size`, and
`hasNext` convention as diagnosis search. Add an optional `templateCode` to
the PUT body alongside the patient-specific `conclusion`. The response then
includes the recorded `templateCode` and `templateText`. Subsequent template
edits leave the encounter snapshot intact. Omitting the code stores a
free-text conclusion. Unknown or inactive codes return
`404 CONCLUSION_TEMPLATE_NOT_FOUND`.

## Complete the encounter

After signing an assessment, recording exactly one active primary diagnosis,
and recording a conclusion, use `PATCH /api/v1/hospital/encounters/{id}/status`
for a legacy encounter. For managed care, use the
[room completion route](API11-MANAGED-ROOM-CARE.md#assignment-and-room-status-routes),
which also checks required ancillary results.

~~~json
{"expectedStatus":"in_progress","status":"completed"}
~~~

For a negative Swagger check, omit the conclusion while the assessment and
primary diagnosis exist. Expect 409 with code ENCOUNTER_CONCLUSION_REQUIRED.
Vitals and follow-up are optional. Assignment, prerequisite and status checks
run under the same encounter lock as clinical writes. Authentication and
current User role verification happen before row locks. A later User-side
account change can occur between verification and commit. [ENC-001](API3-ENCOUNTER-STATUS.md)
