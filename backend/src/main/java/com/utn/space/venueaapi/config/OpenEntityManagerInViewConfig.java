package com.utn.space.venueaapi.config;

import jakarta.persistence.EntityManagerFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// Mismo open-in-view que trae Spring Boot por defecto (spring.jpa.open-in-view=true), salvo en el stream de
// notificaciones. Ese pedido queda abierto mientras la pestaña está abierta, y con open-in-view retiene una conexión
// a la base todo ese tiempo: con 10 pestañas se agotaba el pool (10 conexiones) y el backend dejaba de responder.
// El stream no necesita carga diferida (lazy) después de suscribirse.
@Configuration
@RequiredArgsConstructor
public class OpenEntityManagerInViewConfig implements WebMvcConfigurer {
    private final EntityManagerFactory entityManagerFactory;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
        interceptor.setEntityManagerFactory(entityManagerFactory);
        registry.addWebRequestInterceptor(interceptor)
                .excludePathPatterns("/api/notifications/stream");
    }
}
