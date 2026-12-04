package com.hospitalmanagement.hospital.outpatient.intake;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.OutpatientWriteResult;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ConfirmPayment;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Rate;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ReceptionQueue;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.RegisterVisit;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.RoomPage;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.ScheduleRate;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Ticket;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.TicketCommand;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.TicketPage;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos.Visit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
@Validated
public class OutpatientIntakeController extends BaseController {
    private final ReceptionService receptionService;
    private final OutpatientIntakeService outpatientIntakeService;
    private final ExaminationPricing examinationPricing;

    @PostMapping("/reception/tickets")
    @Operation(summary = "Issue or replay an anonymous reception ticket as STAFF")
    public ResponseEntity<@NonNull APIResponse<Ticket>> issue(
            @Valid
            @RequestBody
            TicketCommand request,

            JwtAuthenticationToken authentication
    ) {
        return writeResponse(receptionService.issue(
                request,
                EncounterAccess.actorId(authentication)
        ));
    }

    @GetMapping("/reception/tickets")
    @Operation(summary = "List active reception tickets in a clinic date and lane as STAFF")
    public ResponseEntity<@NonNull APIResponse<TicketPage>> list(
            @RequestParam
            ReceptionQueue queue,

            @RequestParam(required = false)
            LocalDate date,

            @RequestParam(defaultValue = "0")
            @Min(0)
            long after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(IntakeDtos.MAX_PAGE_SIZE)
            int size
    ) {
        return success(
                receptionService.list(queue, date, after, size),
                noStore(HttpStatus.OK)
        );
    }

    @GetMapping("/reception/tickets/{ticketId}")
    @Operation(summary = "Read a reception ticket as STAFF")
    public ResponseEntity<@NonNull APIResponse<Ticket>> ticket(@PathVariable UUID ticketId) {
        return success(
                receptionService.get(ticketId),
                noStore(HttpStatus.OK)
        );
    }

    @PostMapping("/reception/calls")
    @Operation(summary = "Claim the next waiting reception ticket as STAFF")
    public ResponseEntity<@NonNull APIResponse<Ticket>> call(
            @Valid
            @RequestBody
            TicketCommand request,

            JwtAuthenticationToken authentication
    ) {
        var ticket = receptionService.callNext(
                request,
                EncounterAccess.actorId(authentication)
        );

        return ticket
                .map(value -> success(value, noStore(HttpStatus.OK)))
                .orElseGet(() -> noStore(HttpStatus.NO_CONTENT).build());
    }

    @PostMapping("/reception/tickets/{ticketId}/category-correction")
    @Operation(summary = "Cancel an unlinked normal ticket held by this staff member")
    public ResponseEntity<@NonNull APIResponse<Ticket>> correctCategory(
            @PathVariable
            UUID ticketId,

            JwtAuthenticationToken authentication
    ) {
        var ticket = receptionService.cancelForCategoryCorrection(
                ticketId, EncounterAccess.actorId(authentication)
        );

        return success(ticket, noStore(HttpStatus.OK));
    }

    @GetMapping("/rooms")
    @Operation(summary = "List active examination rooms as STAFF")
    public ResponseEntity<@NonNull APIResponse<RoomPage>> rooms(
            @RequestParam(required = false)
            UUID after,

            @RequestParam(defaultValue = "20")
            @Min(1)
            @Max(IntakeDtos.MAX_PAGE_SIZE)
            int size
    ) {
        return success(outpatientIntakeService.rooms(after, size), noStore(HttpStatus.OK));
    }

    @PostMapping("/reception/tickets/{ticketId}/visit")
    @Operation(summary = "Register a managed visit from this staff member's serving ticket")
    public ResponseEntity<@NonNull APIResponse<Visit>> register(
            @PathVariable
            UUID ticketId,

            @Valid
            @RequestBody
            RegisterVisit request,

            JwtAuthenticationToken authentication
    ) {
        return writeResponse(outpatientIntakeService.register(
                ticketId, request, EncounterAccess.actorId(authentication)
        ));
    }

    @GetMapping("/visits/{visitId}")
    @Operation(summary = "Review managed intake as its registrar or an assigned cashier")
    public ResponseEntity<@NonNull APIResponse<Visit>> visit(
            @PathVariable
            UUID visitId,

            JwtAuthenticationToken authentication
    ) {
        var visit = outpatientIntakeService.get(visitId, EncounterAccess.actorId(authentication));

        return success(visit, noStore(HttpStatus.OK));
    }

    @PostMapping("/visits/{visitId}/examination-payment")
    @Operation(summary = "Confirm the reviewed examination payment as an assigned cashier")
    public ResponseEntity<@NonNull APIResponse<Visit>> confirmPayment(
            @PathVariable
            UUID visitId,

            @RequestHeader("Idempotency-Key")
            @Pattern(regexp = "[A-Za-z0-9._~-]{1,128}")
            String key,

            @Valid
            @RequestBody
            ConfirmPayment request,

            JwtAuthenticationToken authentication
    ) {
        return writeResponse(outpatientIntakeService.confirm(
                visitId, request, EncounterAccess.actorId(authentication), key
        ));
    }

    @PostMapping("/examination-rates")
    @Operation(summary = "Schedule an effective-dated examination rate as ADMIN")
    public ResponseEntity<@NonNull APIResponse<Rate>> scheduleRate(
            @Valid
            @RequestBody
            ScheduleRate request,

            JwtAuthenticationToken authentication
    ) {
        var rate = examinationPricing.schedule(
                request,
                EncounterAccess.actorId(authentication)
        );

        return success(rate, noStore(HttpStatus.CREATED));
    }

    private <T> ResponseEntity<@NonNull APIResponse<T>> writeResponse(
            OutpatientWriteResult<T> result
    ) {
        HttpStatus status = result.replay()
                ? HttpStatus.OK
                : HttpStatus.CREATED;

        return success(result.data(), noStore(status));
    }

    private ResponseEntity.BodyBuilder noStore(HttpStatus status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore());
    }
}
