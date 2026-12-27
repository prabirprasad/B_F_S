package com.blinkut.gateway.security;

import com.blinkut.contracts.api.ErrorCode;
import com.blinkut.contracts.api.ErrorResponse;
import com.blinkut.platform.auth.AccessTokenService;
import com.blinkut.platform.auth.BearerTokens;
import com.blinkut.platform.auth.InvalidTokenException;
import com.blinkut.platform.correlation.CorrelationIds;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class GatewayAuthFilter extends OncePerRequestFilter {

    public static final String USER_ID_ATTRIBUTE = "blinkut.userId";

    private final AccessTokenService tokens;
    private final ObjectMapper objectMapper;

    public GatewayAuthFilter(AccessTokenService tokens, ObjectMapper objectMapper) {
        this.tokens = tokens;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            return true;
        }
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if ("POST".equalsIgnoreCase(request.getMethod()) && "/api/payments/webhook".equals(path)) {
            return true;
        }
        // Anonymous catalogue reads are public. If an optional bearer token is supplied,
        // run this filter so a valid token can populate the user ID for per-user throttling.
        if ("GET".equalsIgnoreCase(request.getMethod())
                && path.matches("^/api/stores/[^/]+/products$")
                && (request.getHeader("Authorization") == null
                || request.getHeader("Authorization").isBlank())) {
            return true;
        }
        // The evaluation endpoint is intentionally unauthenticated at the gateway; the service exposes it only when EVAL_ENABLED=true.
        return "POST".equalsIgnoreCase(request.getMethod()) && "/api/eval/setup".equals(path);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            // Catalogue remains public, but a valid optional bearer token still enables per-user throttling.
            if ("GET".equalsIgnoreCase(request.getMethod())
                    && request.getRequestURI().matches("^/api/stores/[^/]+/products$")) {
                String authorization = request.getHeader("Authorization");
                if (authorization != null && !authorization.isBlank()) {
                    try {
                        request.setAttribute(USER_ID_ATTRIBUTE,
                                tokens.requireUserId(BearerTokens.extract(authorization)));
                    } catch (InvalidTokenException ignored) {
                        // Invalid optional credentials must not make a public catalogue unavailable.
                    }
                }
                filterChain.doFilter(request, response);
                return;
            }
            String token = BearerTokens.extract(request.getHeader("Authorization"));
            String userId = tokens.requireUserId(token);
            request.setAttribute(USER_ID_ATTRIBUTE, userId);
            filterChain.doFilter(request, response);
        } catch (InvalidTokenException ex) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(
                    response.getOutputStream(),
                    new ErrorResponse(ErrorCode.UNAUTHORIZED, ex.getMessage(), MDC.get(CorrelationIds.MDC_KEY))
            );
        }
    }
}
