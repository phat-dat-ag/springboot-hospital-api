package com.hospitalmanagement.hospital.outpatient;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.IntakeDtos.Ticket;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.AssignDoctor;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.CallRoom;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.QueuePage;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.RoomAction;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.RoomProgress;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.RoomTicket;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.SkipRoom;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.TicketChange;
import com.hospitalmanagement.hospital.outpatient.RoomCareDtos.VisitProgress;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class RoomCareController extends BaseController {
    private final RoomCareService roomCare;
    private final ReceptionService reception;

    @GetMapping("/rooms/{roomId}/tickets")
    @Operation(summary = "List active tickets in an assigned room and clinic date")
    public ResponseEntity<@NonNull APIResponse<QueuePage>> queue(
            @PathVariable
            UUID roomId,

            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate date,

            @RequestParam(defaultValue = "0")
            @Min(0)
            long after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(IntakeDtos.MAX_PAGE_SIZE)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCare.queue(roomId, date, after, size, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping("/rooms/{roomId}/tickets/current")
    @Operation(summary = "Read the currently called ticket in an assigned room")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> current(
            @PathVariable
            UUID roomId,

            JwtAuthenticationToken authentication
    ) {
        return ticketResponse(roomCare.current(roomId, EncounterAccess.actorId(authentication)));
    }

    @GetMapping("/rooms/{roomId}/tickets/{ticketId}")
    @Operation(summary = "Read a specific ticket in an assigned room")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> ticket(
            @PathVariable
            UUID roomId,

            @PathVariable
            UUID ticketId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCare.ticket(roomId, ticketId, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/rooms/{roomId}/calls")
    @Operation(summary = "Claim the next waiting ticket in a vacant assigned room")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> call(
            @PathVariable
            UUID roomId,

            @Valid
            @RequestBody
            CallRoom request,

            JwtAuthenticationToken authentication
    ) {
        return ticketResponse(roomCare.call(
                roomId, request.requestId(), EncounterAccess.actorId(authentication)
        ));
    }

    @PostMapping("/rooms/{roomId}/tickets/{ticketId}/miss")
    @Operation(summary = "Mark a called room ticket missed before arrival")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> missRoom(
            @PathVariable
            UUID roomId,

            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCare.changeTicket(
                roomId, ticketId, request.expectedChangedAt(), false,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/rooms/{roomId}/tickets/{ticketId}/recover")
    @Operation(summary = "Recover the original missed ticket in a vacant assigned room")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> recoverRoom(
            @PathVariable
            UUID roomId,

            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCare.changeTicket(
                roomId, ticketId, request.expectedChangedAt(), true,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/reception/tickets/{ticketId}/miss")
    @Operation(summary = "Mark a called reception ticket missed before registration")
    public ResponseEntity<@NonNull APIResponse<Ticket>> missReception(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(reception.changeMissedState(
                ticketId, request.expectedChangedAt(), false,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/reception/tickets/{ticketId}/recover")
    @Operation(summary = "Recover a missed reception ticket held by this staff member")
    public ResponseEntity<@NonNull APIResponse<Ticket>> recoverReception(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(reception.changeMissedState(
                ticketId, request.expectedChangedAt(), true, EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PutMapping("/room-encounters/{encounterId}/physician")
    @Operation(summary = "Assign or replace the physician as an operator of this room")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> assign(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            AssignDoctor request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCare.assign(encounterId, request, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/arrival")
    @Operation(summary = "Confirm physical arrival for the called paid room")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> arrive(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCare.staffAction(
                encounterId, RoomAction.ARRIVE, null, EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/room-encounters/{encounterId}/start")
    @Operation(summary = "Start room examination as the currently assigned physician")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> start(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCare.doctorAction(encounterId, RoomAction.START, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/completion")
    @Operation(summary = "Complete an in-progress room as the assigned physician")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> complete(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCare.doctorAction(encounterId, RoomAction.COMPLETE, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/skip")
    @Operation(summary = "Record a patient-requested skip as an operator of this room")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> skip(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            SkipRoom request,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCare.staffAction(
                encounterId, RoomAction.SKIP, request.reason(),
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @GetMapping("/visits/{visitId}/progress")
    @Operation(summary = "Read authorized operational progress across a paid visit")
    public ResponseEntity<@NonNull APIResponse<VisitProgress>> progress(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCare.progress(visitId, authentication), noStore(HttpStatus.OK));
    }

    private ResponseEntity<@NonNull APIResponse<RoomTicket>> ticketResponse(
            Optional<RoomTicket> ticket
    ) {
        return ticket.map(value -> success(value, noStore(HttpStatus.OK)))
                .orElseGet(() -> noStore(HttpStatus.NO_CONTENT).build());
    }

    private ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
