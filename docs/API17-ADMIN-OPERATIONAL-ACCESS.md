# Administrator operational access

Hospital manages operational assignments and existing doctor profile links.
Use an active User administrator's bearer under `/api/v1/hospital/admin`.
Hospital checks the JWT role and the actor's current active ADMIN account
with the existing private User lookup. Account activation and roles belong to
User. Responses use the Hospital envelope and `Cache-Control: no-store`.

| Method and path | Behavior |
| --- | --- |
| `GET /accounts/{accountId}/access` | Lists active assignment rows, their scope, `canVerify`, and the linked `doctorProfile` if present. Scope `active` reflects the current catalog or profile eligibility. |
| `GET /access-options?kind=ROOM` | `ROOM` lists active rooms, `ANCILLARY` lists active services, and `DOCTOR` lists unlinked, active, unexpired profiles. Send `nextCursor` as `after` for the next page of up to 50. |
| `POST /accounts/{accountId}/assignments` | Grants permission to an active STAFF account. Returns the current access snapshot. |
| `DELETE /accounts/{accountId}/assignments/{assignmentId}` | Ends a matching active assignment and returns the updated snapshot. An absent, ended or unrelated assignment returns 404. |
| `PUT /accounts/{accountId}/doctor-profile` | Send `{"doctorId":"<profile UUID>"}` to link an existing eligible profile to an active DOCTOR account. Existing links are preserved. |

Assignments use `kind` and, for resource-scoped permissions, `scopeId`.
`CASHIER` and `PHARMACY` have no resource ID. `ROOM` requires a room UUID.
`ANCILLARY` requires a service UUID and may set `canVerify`. To change
verification on an existing assignment, include its current ID:

```json
{
  "kind": "ANCILLARY",
  "scopeId": "50000000-0000-4000-8000-000000000001",
  "canVerify": true,
  "expectedAssignmentId": "50000000-0000-4000-8000-000000000002"
}
```

Verification updates atomically end the old assignment and create its
replacement. Hospital records the acting administrator and retains assignment
history. Clinical verifier and draft-author separation still applies.
Reception access for STAFF is independent of these assignments.

Reload `GET /accounts/{accountId}/access` after an uncertain write or
`409 ADMIN_ACCESS_CONFLICT`. `ADMIN_ACCOUNT_INELIGIBLE` means the target needs
an active STAFF account. Unavailable scopes return 404. Doctor links use the
existing doctor account eligibility checks and report unavailable or linked
profiles as conflicts. Profile creation and unlinking are outside this API.
