package com.hospitalmanagement.hospital.outpatient.access;

import com.hospitalmanagement.hospital.outpatient.CashierAssignmentRepository;
import com.hospitalmanagement.hospital.outpatient.pharmacy.PharmacyStore;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareStore;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WorkspaceGrantsService {
    private final RoomCareStore roomCareStore;
    private final CashierAssignmentRepository cashierAssignmentRepository;
    private final PharmacyStore pharmacyStore;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkspaceGrants findGrants(UUID actor) {
        return new WorkspaceGrants(
                roomCareStore.hasOperatorAssignment(actor),
                cashierAssignmentRepository.isCashier(actor, false),
                pharmacyStore.isAssigned(actor, false)
        );
    }

    public record WorkspaceGrants(
            boolean roomCoordination,

            boolean cashier,

            boolean pharmacy
    ) {
    }
}
