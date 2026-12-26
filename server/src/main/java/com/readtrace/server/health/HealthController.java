package com.readtrace.server.health;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class HealthController {

    private final Clock clock;
    private final JdbcTemplate jdbcTemplate;

    public HealthController(Clock clock, JdbcTemplate jdbcTemplate) {
        this.clock = clock;
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "ok",
                "service", "readtrace-sync-server",
                "timestamp", clock.millis()
        );
    }

    @GetMapping("/health/ready")
    public ResponseEntity<Map<String, Object>> ready() {
        long startNs = System.nanoTime();
        boolean dbOk;
        try {
            Integer ping = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            dbOk = ping != null && ping == 1;
        } catch (Exception ignored) {
            dbOk = false;
        }
        long latencyMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dbOk ? "ok" : "degraded");
        body.put("service", "readtrace-sync-server");
        body.put("db", dbOk ? "ok" : "error");
        body.put("dbLatencyMs", latencyMs);
        body.put("timestamp", clock.millis());
        return ResponseEntity.status(dbOk ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}
