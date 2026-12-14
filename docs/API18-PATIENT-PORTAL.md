# Patient Portal read API

All paths are under `/api/v1/hospital/patient-portal`. Send the caller's User
access bearer. Hospital requires the exact PATIENT role in the token and
checks the account's current role and activation with the existing private
User lookup. The JWT UUID subject must match `patients.external_user_id` on a
non-deleted chart. The link is established outside this API.

| Method and path | Success data |
| --- | --- |
| `GET /profile` | `familyName`, `givenName`, `dateOfBirth` and `sexAtBirth`. Family name, birth date and sex may be null. |
| `GET /visits?page=0&size=10` | `items` and `hasNext`. Page is zero-based, size is 1–50 and the displayed values are the defaults. Each item contains `visitId`, `visitDate`, `status` and nullable `clinicalOutcome`. |
| `GET /visits/{visitId}` | The same `visit` fields, `rooms` with each room's display name and status, and nullable `signedConclusion`. |

History includes managed outpatient visits and eligible legacy one-room
encounters. Results are ordered by creation time descending with a visit UUID
tie-breaker. A managed visit uses its clinic registration date. A legacy visit
uses the clinic-local start date, scheduled date or creation date, whichever
of those sources is first available. Records marked entered in error are
excluded.

Managed status is `open`, `finalized` or `administratively_closed`. When an
overall finalization exists, the signed room outcomes determine
`completed_care` or `incomplete_care`. Leaving a room during care makes a signed
visit incomplete. A room skipped before care can appear in a completed visit.
Administrative closure without clinical finalization has null clinical
outcome and null conclusion. Legacy visits use their encounter status and
have no managed overall conclusion. Responses omit draft notes, results,
identity document numbers, clinical provenance and internal staff fields.

Successful responses use the standard `data` envelope and private no-store
caching. Missing authentication returns 401. Ineligible accounts receive
403. An active PATIENT with no active link receives
`403 PATIENT_PORTAL_UNLINKED`. Invalid pagination returns 400. A valid visit
UUID absent from the linked patient's scope returns the same
`404 RESOURCE_NOT_FOUND` for a missing visit and for a visit owned by another
patient. The portal writes allowed-read metadata using the protected medical
record access log.
