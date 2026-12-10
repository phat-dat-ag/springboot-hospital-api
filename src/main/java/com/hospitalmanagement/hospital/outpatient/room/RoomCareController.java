package com.hospitalmanagement.hospital.outpatient.room;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.TicketChange;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Ticket;
import com.hospitalmanagement.hospital.outpatient.intake.ReceptionService;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.AssignedRoomPage;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.AssignDoctor;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.CallRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.DepartRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.PauseRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.QueuePage;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.ResumeRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomAction;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomProgress;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.RoomTicket;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.SkipRoom;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos.VisitProgress;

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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class RoomCareController extends BaseController {
    private final RoomCareService roomCareService;
    private final ReceptionService receptionService;

    @GetMapping("/room-encounters/assigned")
    public ResponseEntity<@NonNull APIResponse<AssignedRoomPage>> assignedRooms(
            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(IntakeDtos.MAX_PAGE_SIZE)
            int size,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.assignedRooms(after, size, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping("/rooms/{roomId}/tickets")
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
                roomCareService.queue(roomId, date, after, size, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping("/rooms/{roomId}/tickets/current")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> current(
            @PathVariable
            UUID roomId,

            JwtAuthenticationToken authentication
    ) {
        return ticketResponse(roomCareService.current(roomId, EncounterAccess.actorId(authentication)));
    }

    @GetMapping("/rooms/{roomId}/tickets/{ticketId}")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> ticket(
            @PathVariable
            UUID roomId,

            @PathVariable
            UUID ticketId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.ticket(roomId, ticketId, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/rooms/{roomId}/calls")
    public ResponseEntity<@NonNull APIResponse<RoomTicket>> call(
            @PathVariable
            UUID roomId,

            @Valid
            @RequestBody
            CallRoom request,

            JwtAuthenticationToken authentication
    ) {
        return ticketResponse(roomCareService.call(
                roomId, request.requestId(), EncounterAccess.actorId(authentication)
        ));
    }

    @PostMapping("/rooms/{roomId}/tickets/{ticketId}/miss")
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
        return success(roomCareService.changeTicket(
                roomId, ticketId, request.expectedChangedAt(), false,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/rooms/{roomId}/tickets/{ticketId}/recover")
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
        return success(roomCareService.changeTicket(
                roomId, ticketId, request.expectedChangedAt(), true,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/reception/tickets/{ticketId}/miss")
    public ResponseEntity<@NonNull APIResponse<Ticket>> missReception(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(receptionService.changeMissedState(
                ticketId, request.expectedChangedAt(), false,
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/reception/tickets/{ticketId}/recover")
    public ResponseEntity<@NonNull APIResponse<Ticket>> recoverReception(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            TicketChange request,

            JwtAuthenticationToken authentication
    ) {
        return success(receptionService.changeMissedState(
                ticketId, request.expectedChangedAt(), true, EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PutMapping("/room-encounters/{encounterId}/physician")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> assign(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            AssignDoctor request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.assign(encounterId, request, EncounterAccess.actorId(authentication)),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/arrival")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> arrive(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCareService.staffAction(
                encounterId, RoomAction.ARRIVE, null, EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @PostMapping("/room-encounters/{encounterId}/start")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> start(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.doctorAction(encounterId, RoomAction.START, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/completion")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> complete(
            @PathVariable
            UUID encounterId,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.doctorAction(encounterId, RoomAction.COMPLETE, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/departure")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> depart(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            DepartRoom request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.depart(encounterId, request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/pause")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> pause(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            PauseRoom request,

            JwtAuthenticationToken authentication
    ) {
        return success(
                roomCareService.pause(encounterId, request, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/resume")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> resume(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody(required = false)
            ResumeRoom request,

            JwtAuthenticationToken authentication
    ) {
        List<UUID> acknowledged = request == null
                ? List.of()
                : request.acknowledgedCancelledOrderIds();

        return success(
                roomCareService.resume(encounterId, acknowledged, authentication),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/room-encounters/{encounterId}/skip")
    public ResponseEntity<@NonNull APIResponse<RoomProgress>> skip(
            @PathVariable
            UUID encounterId,

            @Valid
            @RequestBody
            SkipRoom request,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCareService.staffAction(
                encounterId, RoomAction.SKIP, request.reason(),
                EncounterAccess.actorId(authentication)
        ), noStore(HttpStatus.OK));
    }

    @GetMapping("/visits/{visitId}/progress")
    public ResponseEntity<@NonNull APIResponse<VisitProgress>> progress(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        return success(roomCareService.progress(visitId, authentication), noStore(HttpStatus.OK));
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
