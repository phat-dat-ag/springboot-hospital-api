# Hospital API

Hospital owns patient charts, doctor profiles, outpatient encounters, and clinical documentation in PostgreSQL. It verifies User-issued access tokens using JWKS. For doctor eligibility it reads current account role and activation from User. Patient charts and doctor assignments stay in Hospital.

Start with the [outpatient workflow and API index](docs/OUTPATIENT-WORKFLOW.md). It links to the current endpoint contracts, provides a synthetic visit walkthrough, and describes the [planned Next.js and multi-clinic workflow](docs/OUTPATIENT-WORKFLOW.md#planned-nextjs-and-multi-clinic-workflow).

| Topic | Guide |
| --- | --- |
| Setup, PostgreSQL tests, and auth/dependency troubleshooting | [Development guide](docs/DEVELOPMENT.md) |
| Tables, relationships, and root-owned migrations | [Database reference](docs/DATABASE.md) |
| Hospital's outbound service token | [Internal JWT signing](INTERNAL-JWT.md) |
| Integrated Compose setup | [Root README](../README.md#getting-started) |

The entry point is `com.hospitalmanagement.hospital.HospitalApiApplication`. Domain code is in `patient/`, `doctor/`, and `encounter/`. External HTTP adapters live under `integration/`. This documentation follows the checked-out Hospital source. The integration root can pin an older revision. From a standalone service view, open the [Hospital Management System integration repository](https://github.com/phat-dat-ag/springboot-project) for Compose, shared templates, and SQL.

Earlier proposals and verification results are indexed in [design and verification history](docs/OUTPATIENT-WORKFLOW.md#design-and-verification-history).
