package com.zhuxing.cskb.boot.telemetry;

import com.zhuxing.cskb.boot.http.dto.ApiEnvelope;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Reads the safe envelope code only; never inspects data, prompt, answer or source content. */
@ControllerAdvice
public final class TelemetryResponseAdvice implements ResponseBodyAdvice<Object> {
    @Override
    public boolean supports(
            MethodParameter parameter, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,
            MethodParameter parameter,
            MediaType type,
            Class<? extends HttpMessageConverter<?>> converter,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        if (body instanceof ApiEnvelope<?> envelope
                && request instanceof ServletServerHttpRequest servlet) {
            // The attribute is request-local and is never a label.
            servlet.getServletRequest()
                    .setAttribute(TelemetryFilter.CODE_ATTRIBUTE, envelope.code());
        }
        return body;
    }
}
