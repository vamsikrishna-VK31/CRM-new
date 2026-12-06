package com.crmnew.security;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Per-instance bound; use a trusted ingress and shared throttling in a distributed deployment. */
@Component
class LoginThrottle {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int PER_CLIENT = 15, MAX_CLIENTS = 2000, TOTAL = 200;
    private record Bucket(Instant expires, int count) {}
    private final Map<String, Bucket> clients = new HashMap<>();
    private Bucket global = new Bucket(Instant.EPOCH, 0);

    synchronized void record(String remote) {
        Instant now = Instant.now();
        if (!now.isBefore(global.expires())) global = new Bucket(now.plus(WINDOW), 0);
        clients.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expires()));
        Bucket bucket = clients.get(remote);
        if (global.count() >= TOTAL || (bucket != null && bucket.count() >= PER_CLIENT)
                || (bucket == null && clients.size() >= MAX_CLIENTS)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        if (bucket == null) bucket = new Bucket(now.plus(WINDOW), 0);
        clients.put(remote, new Bucket(bucket.expires(), bucket.count() + 1));
        global = new Bucket(global.expires(), global.count() + 1);
    }
}
