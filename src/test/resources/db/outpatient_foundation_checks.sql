-- Run in the same rolled-back transaction as clinical_schema_checks.sql.
DO $$
DECLARE
    patient uuid;
    doctor uuid;
    actor uuid := gen_random_uuid();
    visit uuid;
    bhyt_rate uuid;
    service_rate uuid;
    room uuid;
    encounter uuid;
    rooms uuid[] := ARRAY[]::uuid[];
    encounters uuid[] := ARRAY[]::uuid[];
    ticket uuid := gen_random_uuid();
    assignment uuid;
    order_id uuid;
    catalog_id uuid;
    cashier_decision_id uuid;
    settlement_refund uuid;
    prescription uuid;
    medication_category uuid;
    medication uuid;
    first_item uuid;
    second_item uuid;
    sale uuid;
    clinic_date date := DATE '2033-04-16';
BEGIN
    INSERT INTO patients(medical_record_number, given_name) VALUES ('FOUNDATION-001', 'Synthetic')
    RETURNING id INTO patient;
    INSERT INTO doctors(license_authority, license_number, given_name, external_user_id)
    VALUES ('Synthetic', 'FOUNDATION-001', 'Synthetic', actor) RETURNING id INTO doctor;
    INSERT INTO outpatient_visits(patient_id, payment_category, registration_date, registered_by_user_id)
    VALUES (patient, 'bhyt', clinic_date, actor) RETURNING id INTO visit;
    INSERT INTO examination_rates(payment_category, effective_dates, unit_price_vnd, recorded_by_user_id)
    VALUES ('bhyt', daterange(clinic_date, NULL), 50000, actor) RETURNING id INTO bhyt_rate;
    INSERT INTO examination_rates(payment_category, effective_dates, unit_price_vnd, recorded_by_user_id)
    VALUES ('service', daterange(clinic_date, NULL), 70000, actor) RETURNING id INTO service_rate;

    FOR sequence IN 1..5 LOOP
        INSERT INTO outpatient_rooms(code, name) VALUES ('FOUNDATION-' || sequence, 'Synthetic room')
        RETURNING id INTO room;
        INSERT INTO medical_encounters(encounter_number, patient_id, doctor_id, visit_id, room_id,
            payment_category, examination_rate_id, examination_price_vnd)
        VALUES ('FOUNDATION-' || sequence, patient, doctor, visit, room, 'bhyt', bhyt_rate, 50000)
        RETURNING id INTO encounter;
        rooms := array_append(rooms, room);
        encounters := array_append(encounters, encounter);
    END LOOP;

    INSERT INTO outpatient_rooms(id, code, name) VALUES (gen_random_uuid(), 'MIXED-ROOM', 'Synthetic')
    RETURNING id INTO room;
    PERFORM pg_temp.expect_failure(format(
        'INSERT INTO medical_encounters(encounter_number, patient_id, visit_id, room_id,
             payment_category, examination_rate_id, examination_price_vnd)
         VALUES (''MIXED'', %L, %L, %L, ''service'', %L, 70000)',
         patient, visit, room, service_rate), '23503');
    PERFORM pg_temp.expect_failure(format(
        'SELECT issue_outpatient_ticket(%L, %L, NULL, %L, %L, %L, %L)',
        ticket, clinic_date, visit, encounters[1], rooms[1], actor), '23514');

    UPDATE examination_rates SET effective_dates = daterange(clinic_date, clinic_date + 1)
    WHERE id = bhyt_rate;
    INSERT INTO examination_rates(payment_category, effective_dates, unit_price_vnd, recorded_by_user_id)
    VALUES ('bhyt', daterange(clinic_date + 1, NULL), 60000, actor);

    INSERT INTO outpatient_money_movements(visit_id, kind, amount_vnd, actor_user_id, request_key)
    VALUES (visit, 'examination_payment', 250000, actor, 'exam');
    PERFORM issue_outpatient_ticket(gen_random_uuid(), clinic_date, 'priority', visit, NULL, NULL, actor);
    IF (issue_outpatient_ticket(gen_random_uuid(), clinic_date, 'bhyt', NULL, NULL, NULL, actor))
            .ticket_number <> 1 OR
       (issue_outpatient_ticket(gen_random_uuid(), clinic_date, 'non_bhyt', NULL, NULL, NULL, actor))
            .ticket_number <> 1 THEN
        RAISE EXCEPTION 'Reception counter scopes are not independent';
    END IF;

    PERFORM issue_outpatient_ticket(ticket, clinic_date, NULL, visit, encounters[1], rooms[1], actor);
    UPDATE outpatient_tickets SET status = 'missed' WHERE id = ticket;
    IF (issue_outpatient_ticket(ticket, clinic_date, NULL, visit, encounters[1], rooms[1], actor))
            .status <> 'missed' THEN
        RAISE EXCEPTION 'Ticket replay lost the missed ticket';
    END IF;
    UPDATE outpatient_tickets SET status = 'serving' WHERE id = ticket;
    UPDATE outpatient_tickets SET status = 'served' WHERE id = ticket;
    IF (SELECT count(*) FROM outpatient_ticket_events WHERE ticket_id = ticket) <> 4 THEN
        RAISE EXCEPTION 'Ticket transition history is incomplete';
    END IF;

    UPDATE medical_encounters SET status = 'in_progress', started_at = now()
    WHERE id = encounters[1];
    PERFORM pg_temp.expect_failure(format(
        'UPDATE medical_encounters SET status = ''arrived'' WHERE id = %L',
        encounters[2]), '23505');
    INSERT INTO outpatient_room_staff_assignments(encounter_id, visit_id, room_id,
        staff_user_id, assigned_by_user_id)
    VALUES (encounters[1], visit, rooms[1], actor, actor) RETURNING id INTO assignment;
    UPDATE outpatient_room_staff_assignments SET ended_at = clock_timestamp(),
        ended_by_user_id = actor, end_reason = 'Synthetic handoff' WHERE id = assignment;
    PERFORM pg_temp.expect_failure(format(
        'INSERT INTO lab_orders(order_number, encounter_id, ordering_doctor_id)
         VALUES (''UNLINKED'', %L, %L)', encounters[1], doctor), '23514');
    INSERT INTO ancillary_services(code, name, service_kind)
    VALUES ('FOUNDATION-XRAY', 'Synthetic X-ray', 'imaging') RETURNING id INTO catalog_id;
    INSERT INTO ancillary_orders(visit_id, ordering_encounter_id, ordering_doctor_id,
        ordered_by_user_id, service_id, is_required)
    VALUES (visit, encounters[1], doctor, actor, catalog_id, true) RETURNING id INTO order_id;
    PERFORM pg_temp.expect_failure(format(
        'UPDATE ancillary_orders SET status = ''in_progress'', performer_user_id = %L WHERE id = %L',
        actor, order_id), '23514');

    INSERT INTO ancillary_authorizations(visit_id, cashier_user_id, request_key, decision,
        assessed_deposit_vnd)
    VALUES (visit, actor, 'zero', 'no_patient_due', 0) RETURNING id INTO cashier_decision_id;
    INSERT INTO ancillary_authorization_orders(order_id, authorization_id, visit_id)
    VALUES (order_id, cashier_decision_id, visit);
    UPDATE ancillary_orders SET status = 'in_progress', performer_user_id = actor WHERE id = order_id;
    INSERT INTO ancillary_result_revisions(order_id, component_code, revision,
        reported_by_user_id, verified_by_user_id, observed_at, verified_at, text_value)
    VALUES (order_id, 'report', 1, actor, actor, now(), now(), 'Synthetic verified report');
    INSERT INTO prescriptions(encounter_id, prescription_number, prescribing_doctor_id, creation_digest)
    VALUES (encounters[1], 'FOUNDATION-RX', doctor, repeat('a', 64)) RETURNING id INTO prescription;
    INSERT INTO medication_categories(code, name)
    VALUES ('FOUNDATION-MED', 'Synthetic') RETURNING id INTO medication_category;
    INSERT INTO medications(category_id, code, generic_name, dosage_form, strength)
    VALUES (medication_category, 'FOUNDATION-MED', 'Synthetic', 'tablet', '1 unit')
    RETURNING id INTO medication;
    INSERT INTO prescription_items(prescription_id, medication_id, item_number, dosage,
        administration_route, frequency, quantity, quantity_unit, medication_snapshot)
    VALUES (prescription, medication, 1, 'Synthetic', 'oral', 'daily', 2, 'tablet', jsonb_build_object('id', medication, 'genericName', 'Synthetic'))
    RETURNING id INTO first_item;
    INSERT INTO prescription_items(prescription_id, medication_id, item_number, dosage,
        administration_route, frequency, quantity, quantity_unit, medication_snapshot)
    VALUES (prescription, medication, 2, 'Synthetic', 'oral', 'daily', 3, 'tablet', jsonb_build_object('id', medication, 'genericName', 'Synthetic'))
    RETURNING id INTO second_item;
    UPDATE prescriptions SET status = 'signed', signed_at = now(), signed_by_user_id = actor
    WHERE id = prescription;

    UPDATE medical_encounters SET status = 'completed', ended_at = now(), resolved_at = now(),
        started_at = COALESCE(started_at, now()), resolved_by_user_id = actor,
        clinical_conclusion = 'Synthetic conclusion'
    WHERE id = ANY(encounters[1:4]);

    UPDATE medical_encounters SET status = 'skipped', resolved_at = now(),
        resolved_by_user_id = actor, resolution_reason = 'Patient requested skip'
    WHERE id = encounters[5];
    PERFORM pg_temp.expect_failure(format(
        'INSERT INTO outpatient_finalizations(visit_id, closing_encounter_id, conclusion_encounter_id,
             finalized_by_user_id, finalized_by_doctor_id, request_id, review_token,
             conclusion, evidence) VALUES (%L, %L, %L, %L, %L, gen_random_uuid(),
             repeat(''a'', 64), ''Synthetic overall conclusion'', ''{}''::jsonb)',
        visit, encounters[4], encounters[4], actor, doctor), '23514');
    UPDATE ancillary_orders SET status = 'completed', resolved_at = now() WHERE id = order_id;
    INSERT INTO outpatient_finalizations(visit_id, closing_encounter_id, conclusion_encounter_id,
        finalized_by_user_id, finalized_by_doctor_id, request_id, review_token, conclusion, evidence)
    SELECT visit, id, id, actor, doctor, gen_random_uuid(), repeat('a', 64),
        'Synthetic overall conclusion', '{}'::jsonb
    FROM medical_encounters e WHERE e.visit_id = visit AND e.status = 'completed'
    ORDER BY resolution_revision DESC LIMIT 1;

    INSERT INTO outpatient_charges(visit_id, examination_encounter_id, patient_pay_vnd,
        bhyt_covered_vnd, actor_user_id, request_key)
    SELECT visit, id, 50000, 0, actor, encounter_number FROM medical_encounters
    WHERE id = ANY(encounters[1:4]);
    PERFORM pg_temp.expect_failure(format(
        'INSERT INTO outpatient_charges(visit_id, examination_encounter_id, patient_pay_vnd,
             bhyt_covered_vnd, actor_user_id, request_key) VALUES (%L, %L, 50000, 0, %L, ''skip'')',
        visit, encounters[5], actor), '23514');
    INSERT INTO outpatient_charges(visit_id, ancillary_order_id, patient_pay_vnd,
        bhyt_covered_vnd, actor_user_id, request_key)
    VALUES (visit, order_id, 0, 30000, actor, 'ancillary');

    PERFORM pg_temp.expect_failure(format(
        'INSERT INTO pharmacy_sales(prescription_id, encounter_id, visit_id, actor_user_id, request_key)
         VALUES (%L, %L, %L, %L, ''sale'')', prescription, encounters[1], visit, actor), '23503');

    INSERT INTO outpatient_money_movements(visit_id, kind, amount_vnd, actor_user_id, request_key)
    VALUES (visit, 'settlement_refund', 50000, actor, 'refund') RETURNING id INTO settlement_refund;
    INSERT INTO outpatient_settlements(visit_id, patient_due_vnd, bhyt_covered_vnd,
        previously_paid_vnd, balancing_movement_id, cashier_user_id)
    VALUES (visit, 200000, 30000, 250000, settlement_refund, actor);

    INSERT INTO pharmacy_sales(prescription_id, encounter_id, visit_id, actor_user_id, request_key)
    VALUES (prescription, encounters[1], visit, actor, 'sale') RETURNING id INTO sale;
    INSERT INTO pharmacy_sale_items(sale_id, prescription_id, prescription_item_id, quantity, unit_price_vnd)
    VALUES (sale, prescription, first_item, 2, 1000);
    PERFORM pg_temp.expect_failure(format(
        'UPDATE pharmacy_sales SET completed_at = clock_timestamp(), paid_vnd = 2000,
             payment_reference = ''synthetic'' WHERE id = %L', sale), '23514');
    INSERT INTO pharmacy_sale_items(sale_id, prescription_id, prescription_item_id, quantity, unit_price_vnd)
    VALUES (sale, prescription, second_item, 3, 1000);
    UPDATE pharmacy_sales SET completed_at = clock_timestamp(), paid_vnd = 5000,
        payment_reference = 'synthetic' WHERE id = sale;
    PERFORM pg_temp.expect_failure(format(
        'UPDATE pharmacy_sale_items SET unit_price_vnd = 1 WHERE sale_id = %L', sale), '23514');
END;
$$;

