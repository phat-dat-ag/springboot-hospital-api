package com.hospitalmanagement.hospital.outpatient.scheduling;

import com.hospitalmanagement.hospital.common.exception.BusinessException;
import com.hospitalmanagement.hospital.common.exception.ErrorCode;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogEntry;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.CatalogInput;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.DoctorSummary;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.PageRequest;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.RoomDepartment;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.Schedule;
import com.hospitalmanagement.hospital.outpatient.scheduling.SchedulingDtos.ScheduleInput;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class SchedulingStore {
    public enum Catalog {
        DEPARTMENTS("outpatient_departments"),
        SHIFTS("outpatient_shifts");

        private final String table;

        Catalog(String table) {
            this.table = table;
        }

        public String table() {
            return table;
        }
    }

    private final JdbcClient jdbcClient;

    public List<CatalogEntry> catalog(Catalog catalog, PageRequest page) {
        return pageQuery("SELECT id, code, name FROM " + catalog.table() + " ORDER BY code", page)
                .query((row, index) -> catalogEntry(row))
                .list();
    }

    public CatalogEntry addCatalogEntry(Catalog catalog, CatalogInput input) {
        return jdbcClient.sql("""
                        INSERT INTO %s(code, name) VALUES (:code, :name)
                        ON CONFLICT (code) DO NOTHING RETURNING id, code, name
                        """.formatted(catalog.table()))
                .param("code", input.code())
                .param("name", input.name())
                .query((row, index) -> catalogEntry(row))
                .optional()
                .orElseThrow(() -> new BusinessException(
                        ErrorCode.OUTPATIENT_SCHEDULING_CODE_CONFLICT
                ));
    }

    public boolean catalogEntryExists(Catalog catalog, UUID id) {
        return jdbcClient.sql("SELECT EXISTS (SELECT 1 FROM " + catalog.table() + " WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    public List<RoomDepartment> rooms(UUID department, PageRequest page) {
        return pageQuery("""
                SELECT id, code, name, department_id FROM outpatient_rooms
                WHERE is_active AND (cast(:department AS uuid) IS NULL
                                     OR department_id = :department)
                ORDER BY code
                """, page)
                .param("department", department, Types.OTHER)
                .query((row, index) -> room(row))
                .list();
    }

    public RoomDepartment assignRoom(UUID room, UUID department) {
        return jdbcClient.sql("""
                        UPDATE outpatient_rooms SET department_id = :department
                        WHERE id = :room AND is_active RETURNING id, code, name, department_id
                        """)
                .param("department", department)
                .param("room", room)
                .query((row, index) -> room(row))
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    public boolean activeRoomExists(UUID id) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM outpatient_rooms WHERE id = :id AND is_active)
                        """)
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    public boolean activeDoctorExists(UUID id) {
        return jdbcClient.sql("""
                        SELECT EXISTS (SELECT 1 FROM doctors WHERE id = :id AND deleted_at IS NULL)
                        """)
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    public List<CatalogEntry> doctorDepartments(UUID doctor, PageRequest page) {
        return pageQuery("""
                SELECT d.id, d.code, d.name FROM outpatient_departments d
                JOIN outpatient_doctor_departments a ON a.department_id = d.id
                WHERE a.doctor_id = :doctor ORDER BY d.code
                """, page)
                .param("doctor", doctor)
                .query((row, index) -> catalogEntry(row))
                .list();
    }

    public List<DoctorSummary> doctors(UUID department, PageRequest page) {
        return pageQuery("""
                SELECT d.id, d.given_name, d.family_name FROM doctors d
                WHERE d.deleted_at IS NULL AND (
                    cast(:department AS uuid) IS NULL OR EXISTS (
                        SELECT 1 FROM outpatient_doctor_departments a
                        WHERE a.doctor_id = d.id AND a.department_id = :department
                    )
                )
                ORDER BY d.family_name, d.given_name, d.id
                """, page)
                .param("department", department, Types.OTHER)
                .query((row, index) -> new DoctorSummary(
                        row.getObject("id", UUID.class),
                        row.getString("given_name"),
                        row.getString("family_name")
                ))
                .list();
    }

    public boolean addAffiliation(UUID doctor, UUID department) {
        return jdbcClient.sql("""
                        INSERT INTO outpatient_doctor_departments(doctor_id, department_id)
                        VALUES (:doctor, :department) ON CONFLICT DO NOTHING
                        """)
                .param("doctor", doctor)
                .param("department", department)
                .update() == 1;
    }

    public boolean removeAffiliation(UUID doctor, UUID department) {
        return jdbcClient.sql("""
                        DELETE FROM outpatient_doctor_departments
                        WHERE doctor_id = :doctor AND department_id = :department
                        """)
                .param("doctor", doctor)
                .param("department", department)
                .update() == 1;
    }

    public List<Schedule> schedules(LocalDate date, UUID shift, UUID room, PageRequest page) {
        return pageQuery("""
                SELECT id, doctor_id, room_id, shift_id, clinic_date
                FROM outpatient_doctor_schedules
                WHERE clinic_date = :date AND shift_id = :shift AND room_id = :room
                ORDER BY doctor_id
                """, page)
                .param("date", date)
                .param("shift", shift)
                .param("room", room)
                .query((row, index) -> schedule(row))
                .list();
    }

    public Schedule createSchedule(ScheduleInput input) {
        return writeSchedule("""
                INSERT INTO outpatient_doctor_schedules(
                    id, doctor_id, room_id, shift_id, clinic_date
                ) VALUES (:id, :doctor, :room, :shift, :date)
                RETURNING id, doctor_id, room_id, shift_id, clinic_date
                """, UUID.randomUUID(), input);
    }

    public Schedule updateSchedule(UUID id, ScheduleInput input) {
        return writeSchedule("""
                UPDATE outpatient_doctor_schedules SET
                    doctor_id = :doctor, room_id = :room, shift_id = :shift, clinic_date = :date
                WHERE id = :id RETURNING id, doctor_id, room_id, shift_id, clinic_date
                """, id, input);
    }

    public boolean deleteSchedule(UUID id) {
        return jdbcClient.sql("DELETE FROM outpatient_doctor_schedules WHERE id = :id")
                .param("id", id)
                .update() == 1;
    }

    private JdbcClient.StatementSpec pageQuery(String sql, PageRequest page) {
        return jdbcClient.sql(sql + " LIMIT :limit OFFSET :offset")
                .param("limit", page.size() + 1)
                .param("offset", page.offset());
    }

    private Schedule writeSchedule(String sql, UUID id, ScheduleInput input) {
        try {
            return jdbcClient.sql(sql)
                    .param("id", id)
                    .param("doctor", input.doctorId())
                    .param("room", input.roomId())
                    .param("shift", input.shiftId())
                    .param("date", input.date())
                    .query((row, index) -> schedule(row))
                    .optional()
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        } catch (DuplicateKeyException failure) {
            throw new BusinessException(ErrorCode.OUTPATIENT_SCHEDULE_CONFLICT);
        }
    }

    private static CatalogEntry catalogEntry(ResultSet row) throws SQLException {
        return new CatalogEntry(row.getObject("id", UUID.class), row.getString("code"),
                row.getString("name"));
    }

    private static RoomDepartment room(ResultSet row) throws SQLException {
        return new RoomDepartment(
                row.getObject("id", UUID.class),
                row.getString("code"),
                row.getString("name"),
                row.getObject("department_id", UUID.class)
        );
    }

    private static Schedule schedule(ResultSet row) throws SQLException {
        return new Schedule(
                row.getObject("id", UUID.class),
                row.getObject("doctor_id", UUID.class),
                row.getObject("room_id", UUID.class),
                row.getObject("shift_id", UUID.class),
                row.getObject("clinic_date", LocalDate.class)
        );
    }
}
