package com.hospitalmanagement.hospital.outpatient.scheduling;

import com.hospitalmanagement.hospital.common.controller.BaseController;
import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.config.OpenApiConfig;
import com.hospitalmanagement.hospital.encounter.service.EncounterAccess;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogEntry;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogInput;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.DepartmentAssignment;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.DoctorSummary;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.Page;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.PageRequest;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.RoomDepartment;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.Schedule;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.ScheduleInput;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingStore.Catalog;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/hospital/outpatient/scheduling")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class SchedulingController extends BaseController {
    private final SchedulingService schedulingService;

    @GetMapping("/departments")
    public ResponseEntity<@NonNull APIResponse<Page<CatalogEntry>>> departments(
            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.catalog(Catalog.DEPARTMENTS, page));
    }

    @PostMapping("/departments")
    public ResponseEntity<@NonNull APIResponse<CatalogEntry>> createDepartment(
            @Valid
            @RequestBody
            CatalogInput request,

            JwtAuthenticationToken authentication
    ) {
        var department = schedulingService.addCatalogEntry(
                Catalog.DEPARTMENTS,
                request,
                EncounterAccess.actorId(authentication)
        );

        return created(
                "OUTPATIENT_DEPARTMENT_CREATED",
                "Department created", department
        );
    }

    @GetMapping("/shifts")
    public ResponseEntity<@NonNull APIResponse<Page<CatalogEntry>>> shifts(
            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.catalog(Catalog.SHIFTS, page));
    }

    @PostMapping("/shifts")
    public ResponseEntity<@NonNull APIResponse<CatalogEntry>> createShift(
            @Valid
            @RequestBody
            CatalogInput request,

            JwtAuthenticationToken authentication
    ) {
        var shift = schedulingService.addCatalogEntry(
                Catalog.SHIFTS,
                request,
                EncounterAccess.actorId(authentication)
        );

        return created(
                "OUTPATIENT_SHIFT_CREATED",
                "Shift created", shift
        );
    }

    @GetMapping("/rooms")
    public ResponseEntity<@NonNull APIResponse<Page<RoomDepartment>>> rooms(
            @RequestParam(required = false)
            UUID departmentId,

            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.rooms(departmentId, page));
    }

    @PutMapping("/rooms/{roomId}/department")
    public ResponseEntity<@NonNull APIResponse<RoomDepartment>> assignRoomDepartment(
            @PathVariable
            UUID roomId,

            @Valid
            @RequestBody
            DepartmentAssignment request,

            JwtAuthenticationToken authentication
    ) {
        return success(schedulingService.assignRoom(
                roomId,
                request.departmentId(),
                EncounterAccess.actorId(authentication)
        ));
    }

    @GetMapping("/doctors")
    public ResponseEntity<@NonNull APIResponse<Page<DoctorSummary>>> doctors(
            @RequestParam(required = false)
            UUID departmentId,

            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.doctors(departmentId, page));
    }

    @GetMapping("/doctors/{doctorId}/departments")
    public ResponseEntity<@NonNull APIResponse<Page<CatalogEntry>>> doctorDepartments(
            @PathVariable
            UUID doctorId,

            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.doctorDepartments(doctorId, page));
    }

    @PutMapping("/doctors/{doctorId}/departments/{departmentId}")
    public ResponseEntity<@NonNull Void> addDoctorDepartment(
            @PathVariable
            UUID doctorId,

            @PathVariable
            UUID departmentId,

            JwtAuthenticationToken authentication
    ) {
        schedulingService.addAffiliation(
                doctorId,
                departmentId,
                EncounterAccess.actorId(authentication)
        );

        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/doctors/{doctorId}/departments/{departmentId}")
    public ResponseEntity<@NonNull Void> removeDoctorDepartment(
            @PathVariable
            UUID doctorId,

            @PathVariable
            UUID departmentId,

            JwtAuthenticationToken authentication
    ) {
        schedulingService.removeAffiliation(
                doctorId,
                departmentId,
                EncounterAccess.actorId(authentication)
        );

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/assignments")
    public ResponseEntity<@NonNull APIResponse<Page<Schedule>>> schedules(
            @RequestParam
            LocalDate date,

            @RequestParam
            UUID shiftId,

            @RequestParam
            UUID roomId,

            @ParameterObject
            @Valid
            @ModelAttribute
            PageRequest page
    ) {
        return success(schedulingService.schedules(date, shiftId, roomId, page));
    }

    @PostMapping("/assignments")
    public ResponseEntity<@NonNull APIResponse<Schedule>> createSchedule(
            @Valid
            @RequestBody
            ScheduleInput request,

            JwtAuthenticationToken authentication
    ) {
        var schedule = schedulingService.createSchedule(
                request,
                EncounterAccess.actorId(authentication)
        );

        return created(
                "OUTPATIENT_SCHEDULE_CREATED",
                "Schedule created", schedule
        );
    }

    @PutMapping("/assignments/{assignmentId}")
    public ResponseEntity<@NonNull APIResponse<Schedule>> updateSchedule(
            @PathVariable
            UUID assignmentId,

            @Valid
            @RequestBody
            ScheduleInput request,

            JwtAuthenticationToken authentication
    ) {
        return success(schedulingService.updateSchedule(
                assignmentId,
                request,
                EncounterAccess.actorId(authentication)
        ));
    }

    @DeleteMapping("/assignments/{assignmentId}")
    public ResponseEntity<@NonNull Void> deleteSchedule(
            @PathVariable
            UUID assignmentId,

            JwtAuthenticationToken authentication
    ) {
        schedulingService.deleteSchedule(
                assignmentId,
                EncounterAccess.actorId(authentication)
        );

        return ResponseEntity.noContent().build();
    }
}
