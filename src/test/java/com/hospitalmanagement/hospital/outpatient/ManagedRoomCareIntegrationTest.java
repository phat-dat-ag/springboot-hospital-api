package com.hospitalmanagement.hospital.outpatient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CLINICAL_ROOM_TESTS", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class ManagedRoomCareIntegrationTest extends ManagedOutpatientApiFixture {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String url = Objects.requireNonNull(System.getenv("CLINICAL_ROOM_JDBC_URL"));
        if (!url.matches("jdbc:postgresql://[^/]+/clinical_room_test(?:\\?.*)?")) {
            throw new IllegalArgumentException("Use the dedicated clinical_room_test database");
        }

        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("CLINICAL_ROOM_DB_USER"));
        registry.add(
                "spring.datasource.password",
                () -> System.getenv("CLINICAL_ROOM_DB_PASSWORD")
        );
    }

    @Test
    void recallsAnyPassedNumberWithoutChangingTheWaitingOrder() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor operator = actor(3);
        Doctor doctor = doctor();
        UUID room = room(operator);
        var missed = new HashMap<Integer, JsonNode>();
        List<Integer> passed = List.of(7, 10, 12);

        for (int number = 1; number <= 15; number++) {
            JsonNode paid = pay(registrar, cashier, issueAndCall(registrar, "BHYT"),
                    List.of(room), "BHYT");

            if (number >= 13) {
                continue;
            }

            JsonNode ticket = call(room, operator);
            assertThat(ticket.get("number").asInt()).isEqualTo(number);
            UUID encounter = id(ticket, "encounterId");
            String path = ROOMS + room + "/tickets/" + id(ticket, "id");

            if (passed.contains(number)) {
                missed.put(number, data(post(path + "/miss", operator, ticketChange(ticket))
                        .andExpect(status().isOk())));
            } else if (number == 8) {
                assign(id(paid, "id"), encounter, operator, doctor);
                post(ROOM_CARE + encounter + "/arrival", operator, null)
                        .andExpect(status().isOk());
                post(ROOM_CARE + encounter + "/start", doctor.actor(), null)
                        .andExpect(status().isOk());
                writeChart(encounter, doctor.actor(), null);
                post(ROOM_CARE + encounter + "/completion", doctor.actor(), null)
                        .andExpect(status().isOk());
                get(path, operator).andExpect(jsonPath("$.data.status").value("served"));
            } else {
                post(ROOM_CARE + encounter + "/skip", operator, Map.of("reason", "Synthetic skip"))
                        .andExpect(status().isOk());
            }
        }

        String queue = ROOMS + room + "/tickets";
        get(queue, operator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].number").value(contains(7, 10, 12, 13, 14, 15)))
                .andExpect(jsonPath("$.data.items[*].status").value(
                        contains("missed", "missed", "missed", "waiting", "waiting", "waiting")
                ));

        JsonNode selected = missed.get(10);
        UUID ticketId = id(selected, "id");
        post(queue + "/" + ticketId + "/recover", operator, ticketChange(selected))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(ticketId.toString()))
                .andExpect(jsonPath("$.data.number").value(10))
                .andExpect(jsonPath("$.data.encounterId").value(selected.get("encounterId").asText()));
        JsonNode seven = missed.get(7);
        post(queue + "/" + id(seven, "id") + "/recover", operator, ticketChange(seven))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_BUSY"));

        UUID encounter = id(selected, "encounterId");
        post(ROOM_CARE + encounter + "/skip", operator, Map.of("reason", "Synthetic skip"))
                .andExpect(status().isOk());
        assertThat(call(room, operator).get("number").asInt()).isEqualTo(13);
    }

    @Test
    void recoversOriginalTicketsAndCompletesRoomsInAnyOrder() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor roomStaff = actor(3);
        Actor outsider = actor(3);
        Doctor firstDoctor = doctor();
        Doctor replacement = doctor();
        UUID first = room(roomStaff);
        UUID second = room(roomStaff);
        UUID third = room(roomStaff);
        String reception = recoverReception(registrar, outsider);
        JsonNode visit = pay(registrar, cashier, reception, List.of(first, second, third), "BHYT");
        UUID visitId = id(visit, "id");
        JsonNode firstRoom = roomFrom(visit, first);
        JsonNode secondRoom = roomFrom(visit, second);
        JsonNode thirdRoom = roomFrom(visit, third);
        UUID firstEncounter = id(firstRoom, "encounterId");
        UUID secondEncounter = id(secondRoom, "encounterId");
        UUID thirdEncounter = id(thirdRoom, "encounterId");

        assertThat(jdbc.queryForList("""
                SELECT status FROM outpatient_ticket_events WHERE ticket_id = ?
                ORDER BY occurred_at, id
                """, String.class, UUID.fromString(reception)))
                .containsExactly("waiting", "serving", "missed", "serving", "serving", "served");
        get(RECEPTION + "/tickets/" + reception, registrar)
                .andExpect(jsonPath("$.data.status").value("served"));
        get(RECEPTION + "/tickets?queue=PRIORITY", registrar)
                .andExpect(jsonPath("$.data.items.length()").value(1));

        mvc.perform(MockMvcRequestBuilders.get(ROOMS + second + "/tickets"))
                .andExpect(status().isUnauthorized());
        get(ROOMS + second + "/tickets", outsider).andExpect(status().isForbidden());
        get(ROOMS + second + "/tickets", firstDoctor.actor()).andExpect(status().isForbidden());
        assertThat(call(second, roomStaff).get("id").asText())
                .isEqualTo(secondRoom.get("ticketId").asText());
        get(ROOMS + first + "/tickets/" + secondRoom.get("ticketId").asText(), roomStaff)
                .andExpect(status().isNotFound());

        assign(visitId, secondEncounter, roomStaff, firstDoctor);
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isConflict());
        get(CHART + secondEncounter + "/notes", firstDoctor.actor())
                .andExpect(status().isNotFound());
        post(ROOM_CARE + secondEncounter + "/arrival", roomStaff, null)
                .andExpect(status().isOk());
        get(ROOM_CARE + "assigned", firstDoctor.actor())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].patientName").value("Synthetic"));
        get(ROOM_CARE + "assigned", replacement.actor())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        get(INTAKE + "/visits/" + visitId + "/progress", roomStaff)
                .andExpect(jsonPath("$.data.rooms[*].patientName").isEmpty());
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("in_progress"));
        get(CHART + secondEncounter + "/notes", replacement.actor())
                .andExpect(status().isNotFound());
        post(CHART + secondEncounter + "/notes", replacement.actor(),
                Map.of("content", "Synthetic unassigned write."))
                .andExpect(status().isNotFound());
        post(ROOM_CARE + secondEncounter + "/start", firstDoctor.actor(), null)
                .andExpect(status().isConflict());
        post(ROOM_CARE + secondEncounter + "/completion", firstDoctor.actor(), null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ENCOUNTER_SIGNED_ASSESSMENT_REQUIRED"));

        JsonNode firstCall = call(first, roomStaff);
        String firstTicket = ROOMS + first + "/tickets/" + firstCall.get("id").asText();
        post(ROOM_CARE + firstEncounter + "/arrival", roomStaff, null)
                .andExpect(status().isConflict());
        JsonNode missed = data(post(firstTicket + "/miss", roomStaff, ticketChange(firstCall))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("missed")));
        get(ROOMS + first + "/tickets", roomStaff)
                .andExpect(jsonPath("$.data.items[0].id").value(firstCall.get("id").asText()))
                .andExpect(jsonPath("$.data.items[0].status").value("missed"));
        post(firstTicket + "/recover", roomStaff, ticketChange(missed))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_STATE"));

        JsonNode note = writeChart(secondEncounter, firstDoctor.actor(), null);
        assign(visitId, secondEncounter, roomStaff, replacement);
        get(CHART + secondEncounter + "/notes", firstDoctor.actor())
                .andExpect(status().isNotFound());
        get(CHART + secondEncounter + "/notes/" + note.get("id").asText(), replacement.actor())
                .andExpect(status().isOk());
        post(ROOM_CARE + secondEncounter + "/completion", replacement.actor(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ticket.status").value("served"));
        get(CHART + secondEncounter + "/conclusion", replacement.actor())
                .andExpect(jsonPath("$.data.conclusion").value("Synthetic room conclusion."));
        verifyAssignmentAndOutcome(secondEncounter, roomStaff, firstDoctor, replacement);

        String ordinary = issueAndCall(registrar, "BHYT");
        JsonNode queuedVisit = pay(registrar, cashier, ordinary, List.of(first), "BHYT");
        var results = race(
                () -> post(firstTicket + "/recover", roomStaff, ticketChange(missed))
                        .andReturn().getResponse().getStatus(),
                () -> post(firstTicket + "/recover", roomStaff, ticketChange(missed))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(results).containsExactlyInAnyOrder(200, 409);
        get(ROOMS + first + "/tickets/current", roomStaff)
                .andExpect(jsonPath("$.data.id").value(firstCall.get("id").asText()));
        get(ROOMS + first + "/tickets/" + roomFrom(queuedVisit, first).get("ticketId").asText(),
                roomStaff).andExpect(jsonPath("$.data.status").value("waiting"));
        post(ROOMS + first + "/calls", roomStaff, Map.of("requestId", UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUTPATIENT_ROOM_BUSY"));

        assign(visitId, firstEncounter, roomStaff, replacement);
        post(ROOM_CARE + firstEncounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + firstEncounter + "/start", replacement.actor(), null)
                .andExpect(status().isOk());
        writeChart(firstEncounter, replacement.actor(), id(note, "id"));
        post(ROOM_CARE + firstEncounter + "/completion", replacement.actor(), null)
                .andExpect(status().isOk());

        get(ROOMS + third + "/tickets", roomStaff)
                .andExpect(jsonPath("$.data.items[0].status").value("waiting"));
        call(third, roomStaff);
        assign(visitId, thirdEncounter, roomStaff, replacement);
        post(ROOM_CARE + thirdEncounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + thirdEncounter + "/start", replacement.actor(), null)
                .andExpect(status().isOk());
        post(CHART + thirdEncounter + "/vitals", replacement.actor(),
                Map.of("measurements", Map.of("heartRateBpm", 72)))
                .andExpect(status().isCreated());
        post(ROOM_CARE + thirdEncounter + "/skip", outsider, Map.of("reason", "Patient request"))
                .andExpect(status().isForbidden());
        post(ROOM_CARE + thirdEncounter + "/skip", roomStaff, Map.of("reason", "Patient request"))
                .andExpect(status().isConflict());
        post(ROOM_CARE + thirdEncounter + "/departure", replacement.actor(), Map.of(
                "reason", "Patient request",
                "clinicalNote", "Vital signs recorded. Patient left before assessment."
        ))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("left_during_care"))
                .andExpect(jsonPath("$.data.ticket.status").value("cancelled"));
        post(ROOM_CARE + thirdEncounter + "/skip", roomStaff, Map.of("reason", "Patient request"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM vital_signs WHERE encounter_id = ?
                """, Integer.class, thirdEncounter)).isEqualTo(1);

        verifyPaymentAndLastRoom(visitId, thirdEncounter, replacement.actor().id());
        get(INTAKE + "/visits/" + visitId + "/progress", replacement.actor())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.rooms.length()").value(3))
                .andExpect(jsonPath("$.data.rooms[0].clinicalConclusion").doesNotExist());
        get(INTAKE + "/visits/" + visitId + "/progress", outsider)
                .andExpect(status().isForbidden());
        get(CHART + firstEncounter, registrar).andExpect(status().isNotFound());
    }

    @Test
    void usesTheSamePaidFlowForOneRoomAndSerializesClaimsAndRevocation() throws Exception {
        Actor registrar = actor(3);
        Actor cashier = cashier();
        Actor roomStaff = actor(3);
        Actor secondOperator = actor(3);
        Doctor physician = doctor();
        UUID room = room(roomStaff);
        grant(room, secondOperator);
        String reception = issueAndCall(registrar, "NON_BHYT");
        JsonNode visit = pay(registrar, cashier, reception, List.of(room), "SERVICE");
        UUID visitId = id(visit, "id");
        UUID encounter = id(roomFrom(visit, room), "encounterId");
        String call = ROOMS + room + "/calls";
        var outcomes = race(
                () -> post(call, roomStaff, Map.of("requestId", UUID.randomUUID()))
                        .andReturn().getResponse().getStatus(),
                () -> post(call, secondOperator, Map.of("requestId", UUID.randomUUID()))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(outcomes).containsExactlyInAnyOrder(200, 409);

        jdbc.update("""
                UPDATE outpatient_room_operator_assignments
                SET ended_at = clock_timestamp(), ended_by_user_id = gen_random_uuid()
                WHERE room_id = ? AND staff_user_id = ?
                """, room, secondOperator.id());
        get(ROOMS + room + "/tickets", secondOperator).andExpect(status().isForbidden());
        assign(visitId, encounter, roomStaff, physician);
        post(ROOM_CARE + encounter + "/arrival", secondOperator, null)
                .andExpect(status().isForbidden());
        post(ROOM_CARE + encounter + "/arrival", roomStaff, null).andExpect(status().isOk());
        post(ROOM_CARE + encounter + "/start", physician.actor(), null).andExpect(status().isOk());
        writeChart(encounter, physician.actor(), null);
        post(ROOM_CARE + encounter + "/completion", physician.actor(), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("completed"));
        get(INTAKE + "/visits/" + visitId + "/progress", registrar)
                .andExpect(jsonPath("$.data.rooms.length()").value(1));
        get(ROOMS + room + "/tickets/current", roomStaff).andExpect(status().isNoContent());
    }

    private String recoverReception(Actor registrar, Actor outsider) throws Exception {
        String receptionId = issueAndCall(registrar, "PRIORITY");
        String path = RECEPTION + "/tickets/" + receptionId;
        JsonNode called = data(get(path, registrar).andExpect(status().isOk()));
        JsonNode missed = data(post(path + "/miss", registrar, ticketChange(called))
                .andExpect(status().isOk()));
        post(path + "/recover", outsider, ticketChange(missed)).andExpect(status().isForbidden());
        issue(registrar, "PRIORITY");
        JsonNode recovered = data(post(path + "/recover", registrar, ticketChange(missed))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("serving")));
        assertThat(recovered.get("number")).isEqualTo(called.get("number"));
        post(path + "/recover", registrar, ticketChange(missed)).andExpect(status().isConflict());
        return receptionId;
    }

    private void verifyAssignmentAndOutcome(
            UUID encounter,
            Actor staff,
            Doctor original,
            Doctor replacement
    ) {
        assertThat(jdbc.queryForList("""
                SELECT doctor_id FROM outpatient_room_doctor_events
                WHERE encounter_id = ? AND actor_user_id = ? ORDER BY occurred_at
                """, UUID.class, encounter, staff.id()))
                .containsExactly(original.id(), replacement.id());
        assertThat(jdbc.queryForObject("""
                SELECT author_doctor_id FROM clinical_notes WHERE encounter_id = ?
                """, UUID.class, encounter)).isEqualTo(original.id());
        assertThat(jdbc.queryForList("""
                SELECT to_status FROM encounter_status_histories
                WHERE encounter_id = ? ORDER BY occurred_at, id
                """, String.class, encounter))
                .containsExactly("scheduled", "arrived", "in_progress", "completed");
        assertThat(jdbc.queryForObject("""
                SELECT resolved_by_user_id FROM medical_encounters WHERE id = ?
                """, UUID.class, encounter)).isEqualTo(replacement.actor().id());
    }

    private void verifyPaymentAndLastRoom(UUID visit, UUID encounter, UUID actor) {
        assertThat(jdbc.queryForObject("""
                SELECT sum(amount_vnd) FROM outpatient_money_movements WHERE visit_id = ?
                """, Long.class, visit)).isEqualTo(150_000L);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_money_movements WHERE visit_id = ?
                """, Integer.class, visit)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_finalizations WHERE visit_id = ?
                """, Integer.class, visit)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outpatient_examination_payment_items WHERE visit_id = ?
                """, Integer.class, visit)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                SELECT id FROM medical_encounters WHERE visit_id = ?
                ORDER BY resolution_revision DESC NULLS LAST LIMIT 1
                """, UUID.class, visit)).isEqualTo(encounter);
        assertThat(jdbc.queryForObject("""
                SELECT id FROM medical_encounters
                WHERE id = ? AND resolved_by_user_id = ? AND resolution_reason = 'Patient request'
                """, UUID.class, encounter, actor)).isEqualTo(encounter);
    }

}
