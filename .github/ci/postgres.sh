#!/usr/bin/env bash
set -euo pipefail

# Only use the isolated PostgreSQL service started by this job.
export PGHOST=127.0.0.1 PGPORT="${TEST_PGPORT:-5432}" PGUSER=clinical_ci PGPASSWORD=clinical_ci
for database in clinical_db clinical_schema_test clinical_upgrade_test clinical_room_test \
    clinical_ancillary_test clinical_settlement_test clinical_pharmacy_test; do
  createdb "$database"
done
export HOSPITAL_DATABASE_TESTS=true CLINICAL_DATABASE_TESTS=true
export SPRING_DATASOURCE_URL="jdbc:postgresql://$PGHOST:$PGPORT/clinical_db"
export SPRING_DATASOURCE_USERNAME="$PGUSER" SPRING_DATASOURCE_PASSWORD="$PGPASSWORD"
export JWT_ISSUER=https://issuer.example.invalid JWT_JWK_SET_URI=http://127.0.0.1:1/jwks
export JWKS_SERVICE_BASE_URL=http://127.0.0.1:1 JWKS_SERVICE_GET_PUBLIC_KEYS=/api/v1/jwks/user
export USER_SERVICE_BASE_URL=http://127.0.0.1:1 USER_SERVICE_GET_USER=/internal/users
export CLINICAL_TEST_JDBC_URL="jdbc:postgresql://$PGHOST:$PGPORT/clinical_schema_test"
export CLINICAL_UPGRADE_JDBC_URL="jdbc:postgresql://$PGHOST:$PGPORT/clinical_upgrade_test"
export CLINICAL_TEST_DB_USER="$PGUSER" CLINICAL_TEST_DB_PASSWORD="$PGPASSWORD"
for suite in ROOM ANCILLARY SETTLEMENT PHARMACY; do
  export "CLINICAL_${suite}_TESTS=true"
  export "CLINICAL_${suite}_JDBC_URL=jdbc:postgresql://$PGHOST:$PGPORT/clinical_${suite,,}_test"
  export "CLINICAL_${suite}_DB_USER=$PGUSER" "CLINICAL_${suite}_DB_PASSWORD=$PGPASSWORD"
done
bash ./mvnw -B -ntp clean test \
  -Dtest=ClinicalSchemaMigrationTest,PostgresStartupTest,ManagedRoomCareIntegrationTest,AncillaryWorkflowIntegrationTest,OutpatientSettlementIntegrationTest,PharmacyPurchaseIntegrationTest
