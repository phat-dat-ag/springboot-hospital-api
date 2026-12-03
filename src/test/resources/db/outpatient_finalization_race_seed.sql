DO $$
DECLARE
    patient uuid;
    doctor uuid;
    room uuid;
    rate uuid;
    visit uuid := '00000000-0000-0000-0000-000000000161';
    encounter uuid := '00000000-0000-0000-0000-000000000162';
    actor uuid := '00000000-0000-0000-0000-000000000163';
BEGIN
    INSERT INTO patients(medical_record_number, given_name)
    VALUES ('FINALIZATION-RACE', 'Synthetic') RETURNING id INTO patient;
    INSERT INTO doctors(license_authority, license_number, given_name, external_user_id)
    VALUES ('Synthetic', 'FINALIZATION-RACE', 'Synthetic', actor) RETURNING id INTO doctor;
    INSERT INTO outpatient_rooms(code, name) VALUES ('FINALIZATION-RACE', 'Synthetic')
    RETURNING id INTO room;
    INSERT INTO outpatient_visits(id, patient_id, payment_category, registration_date,
        registered_by_user_id)
    VALUES (visit, patient, 'service', DATE '2036-01-01', actor);
    INSERT INTO examination_rates(payment_category, effective_dates, unit_price_vnd,
        recorded_by_user_id)
    VALUES ('service', daterange('2036-01-01', '2036-01-02'), 10000, actor)
    RETURNING id INTO rate;
    INSERT INTO medical_encounters(id, encounter_number, patient_id, doctor_id, visit_id, room_id,
        payment_category, examination_rate_id, examination_price_vnd)
    VALUES (encounter, 'FINALIZATION-RACE', patient, doctor, visit, room, 'service', rate, 10000);
    UPDATE medical_encounters SET status = 'in_progress', started_at = now() WHERE id = encounter;
    UPDATE medical_encounters SET status = 'completed', ended_at = now(),
        clinical_conclusion = 'Race fixture', resolved_at = now(), resolved_by_user_id = actor
    WHERE id = encounter;
END;
$$;
