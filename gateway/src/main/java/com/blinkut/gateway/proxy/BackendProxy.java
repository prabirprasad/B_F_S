package com.blinkut.gateway.proxy;

import com.blinkut.gateway.config.GatewayProperties;
import com.blinkut.platform.correlation.CorrelationIds;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.Enumeration;
import java.util.Set;

@Component
public class BackendProxy {

    private static final Set<String> HOP_BY_HOP = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailers", "transfer-encoding", "upgrade", "host", "content-length"
    );

    private final GatewayProperties properties;

    public BackendProxy(GatewayProperties properties) {
        this.properties = properties;
    }

    public ResponseEntity<byte[]> forward(String baseUrl, int readTimeoutMs, HttpServletRequest request, byte[] body) {
        RestClient client = client(readTimeoutMs);
        String uri = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
        try {
            RestClient.RequestBodySpec spec = client.method(HttpMethod.valueOf(request.getMethod()))
                    .uri(baseUrl + uri)
                    .headers(headers -> copyHeaders(request, headers));
            if (body != null && body.length > 0) {
                spec.body(body);
            }
            return spec.retrieve().toEntity(byte[].class);
        } catch (RestClientResponseException ex) {
            HttpHeaders headers = new HttpHeaders();
            if (ex.getResponseHeaders() != null) {
                ex.getResponseHeaders().forEach((name, values) -> {
                    if (!HOP_BY_HOP.contains(name.toLowerCase())) {
                        headers.put(name, values);
                    }
                });
            }
            return ResponseEntity.status(ex.getStatusCode()).headers(headers).body(ex.getResponseBodyAsByteArray());
        }
    }

    private RestClient client(int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    private static void copyHeaders(HttpServletRequest request, HttpHeaders headers) {
        Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (!HOP_BY_HOP.contains(name.toLowerCase())) {
                headers.add(name, request.getHeader(name));
            }
        }
        String correlationId = MDC.get(CorrelationIds.MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            headers.set(CorrelationIds.HEADER, correlationId);
        }
    }
}
