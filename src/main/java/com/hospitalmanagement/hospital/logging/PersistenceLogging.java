package com.hospitalmanagement.hospital.logging;

import com.hospitalmanagement.hospital.logging.filter.RequestLoggingFilter;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.aop.support.StaticMethodMatcherPointcutAdvisor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class PersistenceLogging extends StaticMethodMatcherPointcutAdvisor {
    private static final Logger LOG = LoggerFactory.getLogger(PersistenceLogging.class);
    private static final String HOSPITAL = "com.hospitalmanagement.hospital.";
    private static final Set<String> WRITES = Set.of(
            "approve", "applyQuote", "assignDoctor", "audit", "auditRead", "changeStatus",
            "closePeriod", "cover", "create", "edit", "event", "issue", "issueRoomTicket",
            "linkVisit", "perform", "publish", "replaceItems", "sign", "transition", "flush"
    );

    PersistenceLogging() {
        super((MethodInterceptor) PersistenceLogging::observe);
        setClassFilter(type -> repositoryType(type) != null);
    }

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return !ReflectionUtils.isObjectMethod(method) && !method.isSynthetic();
    }

    private static Class<?> repositoryType(Class<?> type) {
        Class<?> userType = ClassUtils.getUserClass(type);

        if (userType.getName().startsWith(HOSPITAL)
                && AnnotatedElementUtils.hasAnnotation(userType, Repository.class)
        ) {
            return userType;
        }

        return ClassUtils.getAllInterfacesForClassAsSet(type).stream()
                .filter(candidate -> candidate.getName().startsWith(HOSPITAL))
                .filter(org.springframework.data.repository.Repository.class::isAssignableFrom)
                .findFirst()
                .orElse(null);
    }

    private static Object observe(MethodInvocation invocation) throws Throwable {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes context)
                || !LOG.isInfoEnabled()
        ) {
            return invocation.proceed();
        }

        String method = invocation.getMethod().getName();

        Class<?> repository = repositoryType(invocation.getThis().getClass());

        if (repository == null) {
            return invocation.proceed();
        }

        String operation = repository.getSimpleName() + "." + method;
        String kind = operationType(method);

        long started = System.nanoTime();

        observeTransaction(started);

        Object result;

        try {
            result = invocation.proceed();
        } catch (Throwable failure) {
            logFailure(context, operation, kind, started, failure);

            throw failure;
        }

        logResult(context, operation, kind, started, result);

        return result;
    }

    public static <T> T observeWrite(String operation, Supplier<T> write) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes context)
                || !LOG.isInfoEnabled()
        ) {
            return write.get();
        }

        long started = System.nanoTime();
        observeTransaction(started);

        T result;
        try {
            result = write.get();
        } catch (RuntimeException failure) {
            logFailure(context, operation, "write", started, failure);
            throw failure;
        }

        logResult(context, operation, "write", started, result);

        return result;
    }

    private static void logFailure(
            ServletRequestAttributes context,
            String operation,
            String kind,
            long started,
            Throwable failure
    ) {
        if (RequestLoggingFilter.allowDatabaseEvent(context.getRequest(), operation, true)) {
            var event = operationEvent(operation, kind, started)
                    .addKeyValue("outcome", "failed")
                    .addKeyValue("error.type", failure.getClass().getName());

            addSqlState(event, failure);
            event.log("Database operation failed");
        }
    }

    private static void logResult(
            ServletRequestAttributes context,
            String operation,
            String kind,
            long started,
            Object result
    ) {
        if (RequestLoggingFilter.allowDatabaseEvent(context.getRequest(), operation, false)) {
            var event = operationEvent(operation, kind, started);

            addOutcome(event, kind, result);

            event.log("Database operation returned");
        }
    }

    private static LoggingEventBuilder operationEvent(String operation, String kind, long started) {
        return LOG.atInfo()
                .addKeyValue("event", "hospital.database.operation")
                .addKeyValue("stage", "persistence")
                .addKeyValue("operation", operation)
                .addKeyValue("database.operationType", kind)
                .addKeyValue("durationMs", elapsedMillis(started));
    }

    private static String operationType(String method) {
        if (method.startsWith("lock")) {
            return "lock";
        }

        if (WRITES.contains(method)
                || method.startsWith("insert") || method.startsWith("save")
                || method.startsWith("delete") || method.startsWith("update")
                || method.startsWith("record") || method.startsWith("post")
        ) {
            return "write";
        }

        return "read";
    }

    private static void addOutcome(LoggingEventBuilder event, String kind, Object result) {
        if (result instanceof Optional<?> optional) {
            event.addKeyValue("outcome", optional.isPresent() ? "found" : "not_found");
        } else if (result instanceof Page<?> page) {
            event.addKeyValue("outcome", "returned")
                    .addKeyValue("resultCount", page.getNumberOfElements());
        } else if (result instanceof List<?> rows && rows.getClass().getPackageName().equals("java.util")) {
            event.addKeyValue("outcome", "returned").addKeyValue("resultCount", rows.size());
        } else if (result instanceof Boolean flag) {
            event.addKeyValue("outcome", flag ? "true" : "false");
        } else if (result instanceof Integer count && kind.equals("write")) {
            event.addKeyValue("outcome", "returned").addKeyValue("database.affectedRows", count);
        } else {
            event.addKeyValue("outcome", "returned");
        }
    }

    private static void addSqlState(LoggingEventBuilder event, Throwable failure) {
        Throwable cause = failure;

        for (int i = 0; cause != null && i < 8; i++, cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();

                if (state != null && state.matches("[0-9A-Z]{5}")) {
                    event.addKeyValue("database.sqlState", state);
                }

                return;
            }
        }
    }

    private static void observeTransaction(long started) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getSynchronizations().stream()
                .anyMatch(Outcome.class::isInstance)
        ) {
            return;
        }

        String transaction = TransactionSynchronizationManager.getCurrentTransactionName();

        if (transaction != null && transaction.startsWith(HOSPITAL)) {
            String owner = transaction.substring(0, transaction.lastIndexOf('.'));

            transaction = transaction.substring(owner.lastIndexOf('.') + 1);
        } else {
            transaction = "database_transaction";
        }

        TransactionSynchronizationManager.registerSynchronization(new Outcome(transaction, started));
    }

    private static long elapsedMillis(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    private record Outcome(
            String operation,
            long started
    ) implements TransactionSynchronization {
        @Override
        public void afterCompletion(int status) {
            String outcome = switch (status) {
                case STATUS_COMMITTED -> "committed";
                case STATUS_ROLLED_BACK -> "rolled_back";
                default -> "unknown";
            };

            LOG.atInfo()
                    .addKeyValue("event", "hospital.transaction.completed")
                    .addKeyValue("stage", "transaction")
                    .addKeyValue("operation", operation)
                    .addKeyValue("outcome", outcome)
                    .addKeyValue("durationMs", elapsedMillis(started))
                    .log("Database transaction completed");
        }
    }
}
