package com.bigdata.sec.api.config;

import com.bigdata.sec.api.config.repository.IdempotencyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;

@Component
public class IdempotencyInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyInterceptor.class);

    private final IdempotencyRepository idempotencyRepository;
    private final ObjectMapper objectMapper;

    public IdempotencyInterceptor(IdempotencyRepository idempotencyRepository, ObjectMapper objectMapper) {
        this.idempotencyRepository = idempotencyRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws Exception {
        String key = req.getHeader("Idempotency-Key");
        if (key == null || key.isBlank() || key.length() > 255) {
            if (key != null && key.length() > 255) {
                log.warn("Idempotency-Key exceeds 255 characters, rejecting request: {} {}",
                    req.getMethod(), req.getRequestURI());
                res.setStatus(400);
                res.setContentType("application/json");
                objectMapper.writeValue(res.getWriter(), Map.of("error", "Idempotency-Key exceeds 255 characters"));
                return false;
            }
            return true;
        }
        if (!"POST".equalsIgnoreCase(req.getMethod())) return true;

        Long existing = idempotencyRepository.findTaskConfigIdWithLock(key);

        if (existing != null) {
            log.info("Idempotency hit: key={} taskConfigId={}", key, existing);
            res.setStatus(200);
            res.setContentType("application/json");
            objectMapper.writeValue(res.getWriter(), Map.of("id", existing));
            return false;
        }

        log.info("Idempotency miss: key={}, inserting placeholder", key);
        idempotencyRepository.insertOnConflictDoNothing(key);

        return true;
    }
}
