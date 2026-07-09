package com.bigdata.sec.api.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class IdempotencyInterceptor implements HandlerInterceptor {

    private final JdbcTemplate jdbc;

    public IdempotencyInterceptor(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws Exception {
        String key = req.getHeader("Idempotency-Key");
        if (key == null || key.isBlank() || !"POST".equalsIgnoreCase(req.getMethod())) return true;

        Long existing = jdbc.query(
            "SELECT task_config_id FROM task_idempotency WHERE idempotency_key = ?",
            (rs) -> rs.next() ? rs.getLong(1) : null, key);

        if (existing != null) {
            res.setStatus(200);
            res.setContentType("application/json");
            res.getWriter().write("{\"id\": " + existing + "}");
            return false;
        }
        return true;
    }
}
