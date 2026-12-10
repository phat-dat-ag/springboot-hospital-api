package com.hospitalmanagement.hospital.outpatient.scheduling;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.OutpatientAuditRepository;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogEntry;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogInput;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.DoctorSummary;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.Page;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.PageRequest;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.RoomDepartment;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.Schedule;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.ScheduleInput;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingStore.Catalog;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SchedulingService {
    private static final String SCHEDULE_ENTITY = "outpatient_doctor_schedules";

    private final SchedulingStore schedulingStore;
    private final OutpatientAuditRepository outpatientAuditRepository;

    public Page<CatalogEntry> catalog(Catalog catalog, PageRequest page) {
        return page.result(schedulingStore.catalog(catalog, page));
    }

    @Transactional
    public CatalogEntry addCatalogEntry(
            Catalog catalog,
            CatalogInput input, UUID actor
    ) {
        if (input.code().indexOf(0) >= 0 || input.name().indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        var entry = schedulingStore.addCatalogEntry(
                catalog,
                new CatalogInput(input.code().strip(), input.name().strip())
        );

        outpatientAuditRepository.recordCreation(
                actor,
                null,
                catalog.table(),
                entry.id(),
                "scheduling_catalog_created"
        );

        return entry;
    }

    public Page<RoomDepartment> rooms(UUID department, PageRequest page) {
        return page.result(schedulingStore.rooms(department, page));
    }

    @Transactional
    public RoomDepartment assignRoom(UUID room, UUID department, UUID actor) {
        require(schedulingStore.catalogEntryExists(Catalog.DEPARTMENTS, department));

        var result = schedulingStore.assignRoom(room, department);

        outpatientAuditRepository.recordUpdate(
                actor,
                null,
                "outpatient_rooms",
                room,
                "room_department_assigned"
        );

        return result;
    }

    public Page<CatalogEntry> doctorDepartments(UUID doctor, PageRequest page) {
        require(schedulingStore.activeDoctorExists(doctor));

        return page.result(schedulingStore.doctorDepartments(doctor, page));
    }

    public Page<DoctorSummary> doctors(UUID department, PageRequest page) {
        return page.result(schedulingStore.doctors(department, page));
    }

    @Transactional
    public void addAffiliation(UUID doctor, UUID department, UUID actor) {
        require(schedulingStore.activeDoctorExists(doctor));
        require(schedulingStore.catalogEntryExists(Catalog.DEPARTMENTS, department));

        if (schedulingStore.addAffiliation(doctor, department)) {
            recordAffiliation(doctor, actor, "doctor_department_added");
        }
    }

    @Transactional
    public void removeAffiliation(UUID doctor, UUID department, UUID actor) {
        if (schedulingStore.removeAffiliation(doctor, department)) {
            recordAffiliation(doctor, actor, "doctor_department_removed");
        }
    }

    public Page<Schedule> schedules(
            LocalDate date,
            UUID shift,
            UUID room,
            PageRequest page
    ) {
        return page.result(schedulingStore.schedules(date, shift, room, page));
    }

    @Transactional
    public Schedule createSchedule(ScheduleInput input, UUID actor) {
        validateSchedule(input);

        var schedule = schedulingStore.createSchedule(input);

        outpatientAuditRepository.recordCreation(
                actor,
                null,
                SCHEDULE_ENTITY,
                schedule.id(),
                "doctor_schedule_created"
        );

        return schedule;
    }

    @Transactional
    public Schedule updateSchedule(UUID id, ScheduleInput input, UUID actor) {
        validateSchedule(input);

        var schedule = schedulingStore.updateSchedule(id, input);
        outpatientAuditRepository.recordUpdate(
                actor,
                null,
                SCHEDULE_ENTITY,
                id,
                "doctor_schedule_updated"
        );

        return schedule;
    }

    @Transactional
    public void deleteSchedule(UUID id, UUID actor) {
        require(schedulingStore.deleteSchedule(id));

        outpatientAuditRepository.recordUpdate(
                actor,
                null,
                SCHEDULE_ENTITY,
                id,
                "doctor_schedule_removed"
        );
    }

    private void validateSchedule(ScheduleInput input) {
        require(schedulingStore.activeDoctorExists(input.doctorId()));
        require(schedulingStore.activeRoomExists(input.roomId()));
        require(schedulingStore.catalogEntryExists(Catalog.SHIFTS, input.shiftId()));
    }

    private void recordAffiliation(UUID doctor, UUID actor, String reason) {
        outpatientAuditRepository.recordUpdate(
                actor,
                null,
                "doctors",
                doctor,
                reason
        );
    }

    private static void require(boolean found) {
        if (!found) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
    }
}
