package com.hospitalmanagement.hospital.logging;

import com.hospitalmanagement.hospital.common.response.APIResponse;
import com.hospitalmanagement.hospital.encounter.clinical.dto.ClinicalDtos;
import com.hospitalmanagement.hospital.encounter.dto.request.ChangeEncounterStatusRequest;
import com.hospitalmanagement.hospital.integration.user.dto.UserIntegrationResponse;
import com.hospitalmanagement.hospital.outpatient.ancillary.AncillaryDtos;
import com.hospitalmanagement.hospital.outpatient.finalization.FinalizationDtos;
import com.hospitalmanagement.hospital.outpatient.intake.IntakeDtos;
import com.hospitalmanagement.hospital.outpatient.prescription.PrescriptionDtos;
import com.hospitalmanagement.hospital.outpatient.room.RoomCareDtos;
import com.hospitalmanagement.hospital.patient.dto.request.RegisterPatientRequest;
import com.hospitalmanagement.hospital.patient.dto.response.PatientSearchResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Set;

@ControllerAdvice(basePackages = "com.hospitalmanagement.hospital")
public final class ApiTrafficLogging extends RequestBodyAdviceAdapter
        implements ResponseBodyAdvice<Object> {
    private static final Logger LOG = LoggerFactory.getLogger(ApiTrafficLogging.class);

    private static final Set<String> STATES = Set.of(
            "waiting", "missed", "serving", "served", "cancelled", "scheduled", "arrived",
            "in_progress", "completed", "skipped", "entered_in_error", "awaiting_payment", "paid",
            "ordered", "draft", "signed", "superseded"
    );

    private static final Set<String> WORK_STAGES = Set.of(
            "awaiting_authorization", "authorized", "in_progress", "awaiting_result",
            "awaiting_verification", "verified", "correction_pending", "cancelled"
    );

    @Override
    public boolean supports(
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        return true;
    }

    @Override
    public Object afterBodyRead(
            Object body,
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        var event = LOG.atInfo()
                .addKeyValue("event", "http.request.body_parsed")
                .addKeyValue("operation", operation(parameter))
                .addKeyValue("stage", "request_binding");

        if (body instanceof RegisterPatientRequest request) {
            addInputCount(event, request.contacts());
        } else if (body instanceof ChangeEncounterStatusRequest request) {
            addEnum(event, "encounter.from_status", request.expectedStatus());
            addEnum(event, "encounter.to_status", request.status());
        } else if (body instanceof IntakeDtos.TicketCommand request) {
            addEnum(event, "queue.category", request.queue());
        } else if (body instanceof IntakeDtos.RegisterVisit request) {
            addEnum(event, "payment.category", request.paymentCategory());
            addInputCount(event, request.roomIds());
        } else if (body instanceof IntakeDtos.ScheduleRate request) {
            addEnum(event, "payment.category", request.paymentCategory());
        } else if (body instanceof IntakeDtos.ConfirmPayment request) {
            addEnum(event, "payment.method", request.method());
        } else if (body instanceof AncillaryDtos.CreateOrder request) {
            event.addKeyValue("result.required", request.required());
        } else if (body instanceof AncillaryDtos.Approve request) {
            addInputCount(event, request.orderIds());
        } else if (body instanceof PrescriptionDtos.Create request) {
            addInputCount(event, request.items());
        } else if (body instanceof PrescriptionDtos.Edit request) {
            addInputCount(event, request.items());
        } else if (body instanceof PrescriptionDtos.Replace request) {
            addInputCount(event, request.items());
        }

        event.log("Request body decoded");
        return body;
    }

    @Override
    public boolean supports(
            MethodParameter returnType,
            Class<? extends HttpMessageConverter<?>> converterType
    ) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,
            MethodParameter returnType,
            MediaType mediaType,
            Class<? extends HttpMessageConverter<?>> converterType,
            ServerHttpRequest request,
            ServerHttpResponse response
    ) {
        if (body instanceof UserIntegrationResponse) {
            prepared(returnType).log("User adapter response prepared");
            return body;
        }
        if (!(body instanceof APIResponse<?> envelope) || !envelope.success()) {
            return body;
        }

        var event = prepared(returnType);
        Object data = envelope.data();

        if (data instanceof PatientSearchResponse page) {
            addCount(event, page.items());
        } else if (data instanceof ClinicalDtos.Page<?> page) {
            addCount(event, page.items());
        } else if (data instanceof ClinicalDtos.Note note) {
            addState(event, note.status());
        } else if (data instanceof IntakeDtos.Visit visit) {
            addCount(event, visit.rooms());
            addState(event, visit.intakeStatus());
        } else if (data instanceof IntakeDtos.Ticket ticket) {
            addState(event, ticket.status());
        } else if (data instanceof IntakeDtos.TicketPage page) {
            addCount(event, page.items());
        } else if (data instanceof IntakeDtos.RoomPage page) {
            addCount(event, page.items());
        } else if (data instanceof RoomCareDtos.RoomProgress room) {
            addState(event, room.status());
        } else if (data instanceof RoomCareDtos.RoomTicket ticket) {
            addState(event, ticket.status());
        } else if (data instanceof RoomCareDtos.QueuePage page) {
            addCount(event, page.items());
        } else if (data instanceof RoomCareDtos.VisitProgress progress) {
            addCount(event, progress.rooms());
        } else if (data instanceof AncillaryDtos.Order order) {
            addOrderState(event, order);
        } else if (data instanceof AncillaryDtos.WorkItem item) {
            addOrderState(event, item.order());
        } else if (data instanceof AncillaryDtos.Authorization authorization) {
            addCount(event, authorization.orders());
        } else if (data instanceof AncillaryDtos.CashierView view) {
            addCount(event, view.orders());
        } else if (data instanceof AncillaryDtos.Draft) {
            event.addKeyValue("state", "draft");
        } else if (data instanceof AncillaryDtos.VerifiedResult) {
            event.addKeyValue("state", "verified");
        } else if (data instanceof PrescriptionDtos.Prescription prescription) {
            addState(event, prescription.status());
            addCount(event, prescription.items());
        } else if (data instanceof FinalizationDtos.Review review) {
            addCount(event, review.blockers());
            event.addKeyValue("eligible", review.canFinalize());
        } else if (data instanceof FinalizationDtos.FinalizedVisit) {
            event.addKeyValue("state", "finalized");
        } else if (data instanceof List<?> items && items.getClass().getPackageName().equals("java.util")) {
            addCount(event, items);
        }

        event.log("API success response prepared");
        return body;
    }

    public static void businessDecision(String operation, String decision) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes) {
            LOG.atInfo()
                    .addKeyValue("event", "hospital.workflow.decision")
                    .addKeyValue("operation", operation)
                    .addKeyValue("stage", "business")
                    .addKeyValue("outcome", decision)
                    .log("Workflow decision reached");
        }
    }

    private static LoggingEventBuilder prepared(MethodParameter returnType) {
        return LOG.atInfo()
                .addKeyValue("event", "http.response.prepared")
                .addKeyValue("operation", operation(returnType))
                .addKeyValue("stage", "response_prepared");
    }

    private static String operation(MethodParameter parameter) {
        return parameter.getContainingClass().getSimpleName() + "." + parameter.getMethod().getName();
    }

    private static void addEnum(LoggingEventBuilder event, String field, Enum<?> value) {
        if (value != null) {
            event.addKeyValue(field, value.name());
        }
    }

    private static void addCount(LoggingEventBuilder event, List<?> items) {
        if (items != null) {
            event.addKeyValue("resultCount", items.size());
        }
    }

    private static void addInputCount(LoggingEventBuilder event, List<?> items) {
        if (items != null) {
            event.addKeyValue("inputCount", items.size());
        }
    }

    private static void addState(LoggingEventBuilder event, String status) {
        if (status != null && STATES.contains(status)) {
            event.addKeyValue("state", status);
        }
    }

    private static void addOrderState(
            LoggingEventBuilder event,
            AncillaryDtos.Order order
    ) {
        addState(event, order.status());

        if (order.stage() != null && WORK_STAGES.contains(order.stage())) {
            event.addKeyValue("work.stage", order.stage());
        }
    }
}
