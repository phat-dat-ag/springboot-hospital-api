package com.hospitalmanagement.hospital.outpatient;

public record OutpatientWriteResult<T>(
        T data,
        boolean replay
) {
}
