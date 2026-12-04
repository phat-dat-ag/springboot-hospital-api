package com.hospitalmanagement.hospital.logging;

import com.hospitalmanagement.hospital.logging.filter.RequestLoggingFilter;

import lombok.NonNull;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.core.Ordered;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletRequestEvent;
import jakarta.servlet.ServletRequestListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Explicit ERROR/ASYNC registration is essential: a filter annotation alone is insufficient.
 */
@Configuration(proxyBeanMethods = false)
public class RequestLoggingConfiguration implements WebMvcConfigurer {
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public static PersistenceLogging persistenceLogging() {
        return new PersistenceLogging();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    Object handler
            ) {
                if (handler instanceof HandlerMethod method) {
                    String operation = method.getBeanType().getSimpleName()
                            + "." + method.getMethod().getName();
                    RequestLoggingFilter.recordHandler(request, operation);
                }
                return true;
            }
        });
    }

    @Bean
    public FilterRegistrationBean<@NonNull RequestLoggingFilter> requestLoggingRegistration(
            RequestLoggingFilter filter
    ) {
        var registration = new FilterRegistrationBean<>(filter);

        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setAsyncSupported(true);
        registration.setDispatcherTypes(
                DispatcherType.REQUEST,
                DispatcherType.ASYNC,
                DispatcherType.ERROR
        );

        return registration;
    }

    @Bean
    public ServletListenerRegistrationBean<@NonNull ServletRequestListener> requestLoggingCompletionListener() {
        return new ServletListenerRegistrationBean<>(new ServletRequestListener() {
            @Override
            public void requestDestroyed(ServletRequestEvent event) {
                RequestLoggingFilter.completeRequest(event.getServletRequest());
            }
        });
    }
}
