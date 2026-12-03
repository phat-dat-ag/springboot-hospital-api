-- Synthetic V11 records with existing clinical and external-identity links.
WITH patient AS (
    INSERT INTO patients(medical_record_number, given_name) VALUES ('UPGRADE-001', 'Synthetic')
    RETURNING id
), doctor AS (
    INSERT INTO doctors(license_authority, license_number, given_name, external_user_id)
    VALUES ('Synthetic', 'UPGRADE-001', 'Synthetic', '11111111-1111-1111-1111-111111111111')
    RETURNING id, external_user_id
), encounter AS (
    INSERT INTO medical_encounters(encounter_number, patient_id, doctor_id,
        status, started_at, ended_at, created_at, updated_at, clinical_conclusion)
    SELECT 'UPGRADE-001', patient.id, doctor.id, 'completed',
        '2025-01-01T03:00:00Z', '2025-01-01T04:00:00Z',
        '2025-01-01T02:00:00Z', '2025-01-01T04:00:00Z', 'Synthetic conclusion'
    FROM patient CROSS JOIN doctor
    RETURNING id, patient_id, doctor_id, ended_at
), note AS (
    INSERT INTO clinical_notes(encounter_id, author_doctor_id, note_type, content, status, signed_at,
        created_at, updated_at)
    SELECT id, doctor_id, 'assessment', 'Synthetic before upgrade', 'signed', ended_at,
        ended_at, ended_at
    FROM encounter
), vitals AS (
    INSERT INTO vital_signs(encounter_id, heart_rate_bpm) SELECT id, 72 FROM encounter
), history AS (
    INSERT INTO encounter_status_histories(encounter_id, to_status, actor_user_id, occurred_at)
    SELECT encounter.id, 'completed', doctor.external_user_id, encounter.ended_at
    FROM encounter CROSS JOIN doctor
), audit AS (
    INSERT INTO clinical_audit_logs(patient_id, actor_user_id, actor_type, operation,
        entity_type, entity_id)
    SELECT encounter.patient_id, doctor.external_user_id, 'user', 'update',
        'medical_encounters', encounter.id
    FROM encounter CROSS JOIN doctor
)
INSERT INTO encounter_registration_keys(actor_user_id, idempotency_key, request_digest, encounter_id)
SELECT doctor.external_user_id, 'upgrade-replay', decode(repeat('42', 32), 'hex'), encounter.id
FROM encounter CROSS JOIN doctor;

