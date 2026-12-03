DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM medical_encounters encounter
        JOIN outpatient_visits visit ON visit.id = encounter.id AND visit.id = encounter.visit_id
        JOIN clinical_notes note ON note.encounter_id = encounter.id
        JOIN vital_signs vitals ON vitals.encounter_id = encounter.id
        JOIN encounter_status_histories history ON history.encounter_id = encounter.id
        JOIN clinical_audit_logs audit ON audit.entity_id = encounter.id
        JOIN encounter_registration_keys replay ON replay.encounter_id = encounter.id
        WHERE encounter.encounter_number = 'UPGRADE-001' AND encounter.status = 'completed'
          AND encounter.clinical_conclusion = 'Synthetic conclusion'
          AND encounter.updated_at = '2025-01-01T04:00:00Z'
          AND visit.created_at = encounter.created_at AND visit.patient_id = encounter.patient_id
          AND note.status = 'signed' AND note.author_doctor_id = encounter.doctor_id
          AND vitals.heart_rate_bpm = 72 AND history.occurred_at = encounter.ended_at
          AND audit.patient_id = visit.patient_id AND audit.actor_user_id = history.actor_user_id
          AND replay.idempotency_key = 'upgrade-replay' AND replay.actor_user_id = audit.actor_user_id
          AND visit.payment_category IS NULL AND visit.registration_date IS NULL
          AND encounter.room_id IS NULL AND encounter.examination_rate_id IS NULL
          AND encounter.examination_price_vnd IS NULL
    ) OR EXISTS (SELECT 1 FROM outpatient_money_movements)
      OR EXISTS (SELECT 1 FROM outpatient_finalizations) THEN
        RAISE EXCEPTION 'V11 clinical provenance or unknown financial data was changed';
    END IF;
END;
$$;

