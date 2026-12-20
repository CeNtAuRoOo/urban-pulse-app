package es.grupo18.urbanpulse.audit.api;

import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import es.grupo18.urbanpulse.audit.exception.ApiException;
import es.grupo18.urbanpulse.shared.web.HttpInputs;

/** Reglas HTTP previas al binding y a los valores por defecto. Se aplican después de la cadena de seguridad. */
@Configuration(proxyBeanMethods = false)
public class HttpRequestPolicy implements WebMvcConfigurer, HandlerInterceptor {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/v1/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws HttpMediaTypeNotAcceptableException {
        if (!(handler instanceof HandlerMethod method)) return true;
        HttpInputs.checkJsonQuality(request);

        if (!HttpInputs.validQuery(request, method, Set.of())) throw ApiException.badRequest();
        return true;
    }
}
