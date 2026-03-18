package com.example.websecurity.api;

import com.example.websecurity.api.dto.AuthenticationRequest;
import com.example.websecurity.api.dto.AuthenticationResponse;
import com.example.websecurity.facade.AuthenticationFacade;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;

import java.time.Instant;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@Slf4j
public class UserController {

    private final AuthenticationFacade authenticationFacade;
    private static final RateLimitTracker rateLimitTracker = new RateLimitTracker();

    @Operation(summary = "Authenticate User", description = "Authenticate user")
    @PostMapping("/login")
    public ResponseEntity<AuthenticationResponse> login(
            @RequestBody AuthenticationRequest request, HttpServletRequest apiRequest
    ) {
        String clientIp = apiRequest.getRemoteAddr();
        log.info("User Controller: Received login request: {}", request);

        long remainingMs = rateLimitTracker.getRemainingTimeout(clientIp);
        if (remainingMs > 0) {
            log.warn("Rate limit: IP {} is blocked for {}ms", clientIp, remainingMs);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf((remainingMs / 1000) + 1))
                    .build();
        }

        try {
            AuthenticationResponse response = authenticationFacade.authenticate(request);
            rateLimitTracker.recordSuccessfulAttempt(clientIp);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            rateLimitTracker.recordFailedAttempt(clientIp);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
    }

}
@Slf4j
class RateLimitTracker {
    private static class RateLimitData {
        int failedAttempts = 0;
        Date penaltyUntil = null;

        public RateLimitData() {
        }

        public long getRemainingTimeout() {
            if (penaltyUntil == null) {
                return 0;
            }
            long remaining = penaltyUntil.getTime() - System.currentTimeMillis();
            return Math.max(0, remaining);
        }

        public void applyPenalty() {
            penaltyUntil = new Date(System.currentTimeMillis() + calculateTimeoutSeconds() * 1000L);
        }

        private int calculateTimeoutSeconds() {
            if (failedAttempts < 3) {
                return 0;
            }
            if (failedAttempts == 3) {
                return 3;
            }
            return 3 + (failedAttempts - 3) * 30;
        }
    }

    private static final ConcurrentHashMap<String, RateLimitData> map = new ConcurrentHashMap<>();

    public long getRemainingTimeout(String ip) {
        RateLimitData data = map.get(ip);
        if (data == null) {
            return 0;
        }
        return data.getRemainingTimeout();
    }

    public void recordFailedAttempt(String ip) {
        RateLimitData data = map.getOrDefault(ip, new RateLimitData());
        data.failedAttempts++;
        if (data.failedAttempts >= 3) {
            data.applyPenalty();
            log.info("IP {} blocked for {} seconds (attempt {})",
                    ip, data.calculateTimeoutSeconds(), data.failedAttempts);
        }
    }

    public void recordSuccessfulAttempt(String ip) {
        map.remove(ip);
    }
}
