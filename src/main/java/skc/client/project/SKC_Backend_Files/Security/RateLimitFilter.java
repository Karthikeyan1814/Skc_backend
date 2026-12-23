package skc.client.project.SKC_Backend_Files.Security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-IP fixed-window request rate limiter protecting authentication, public booking,
 * and API routes against high-concurrency floods and brute-force bursts.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;
    private static final int AUTH_PUBLIC_WRITE_LIMIT = 30;
    private static final int GENERAL_API_LIMIT = 300;
    private static final int MAX_TRACKED_KEYS = 20_000;

    private record WindowBucket(long windowStart, int count) {}

    private static final ConcurrentHashMap<String, WindowBucket> BUCKETS = new ConcurrentHashMap<>();
    private static final AtomicLong REQUEST_COUNTER = new AtomicLong(0);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String uri = request.getRequestURI() != null ? request.getRequestURI() : "";
        boolean isStrictAuthOrPublic = uri.startsWith("/skc/SignIn")
                || uri.startsWith("/skc/register")
                || uri.startsWith("/skc/Public/Appointment")
                || uri.startsWith("/skc/Membership/Request");

        int limit = isStrictAuthOrPublic ? AUTH_PUBLIC_WRITE_LIMIT : GENERAL_API_LIMIT;
        String tier = isStrictAuthOrPublic ? "AUTH" : "API";
        String clientIp = extractClientIp(request);
        String key = tier + ":" + clientIp;

        long now = System.currentTimeMillis();
        if (REQUEST_COUNTER.incrementAndGet() % 1000 == 0 || BUCKETS.size() > MAX_TRACKED_KEYS) {
            pruneExpiredBuckets(now);
        }

        WindowBucket updated = BUCKETS.compute(key, (k, existing) -> {
            if (existing == null || (now - existing.windowStart()) >= WINDOW_MS) {
                return new WindowBucket(now, 1);
            }
            return new WindowBucket(existing.windowStart(), existing.count() + 1);
        });

        int remaining = Math.max(0, limit - updated.count());
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

        if (updated.count() > limit) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json");
            response.getWriter().write("{\"status\":\"failed\",\"message\":\"Too many requests. Please slow down and try again shortly.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    public static void clearAllBucketsForTest() {
        BUCKETS.clear();
    }

    private void pruneExpiredBuckets(long now) {
        for (Map.Entry<String, WindowBucket> entry : BUCKETS.entrySet()) {
            if ((now - entry.getValue().windowStart()) >= WINDOW_MS) {
                BUCKETS.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private String extractClientIp(HttpServletRequest request) {
        // Use Tomcat/Spring resolved remoteAddr (via server.forward-headers-strategy=framework)
        // to avoid trusting spoofable raw X-Forwarded-For headers from untrusted clients.
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
