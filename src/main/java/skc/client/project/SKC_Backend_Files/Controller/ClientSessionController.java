package skc.client.project.SKC_Backend_Files.Controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import skc.client.project.SKC_Backend_Files.Repo.ClientActivityLogRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Wrapper.AuthUser;
import skc.client.project.SKC_Backend_Files.entity.Client;
import skc.client.project.SKC_Backend_Files.entity.ClientActivityLog;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/skc/Client/Session")
public class ClientSessionController {

    public static final long CLIENT_SESSION_DURATION_SECONDS = 3600L; // 1 hour auto-logout

    @Autowired private ClientActivityLogRepo activityRepo;
    @Autowired private ClientRepo clientRepo;

    @PostMapping("/Heartbeat")
    public ResponseEntity<Object> heartbeat(
            @RequestBody(required = false) Map<String, String> body,
            @AuthenticationPrincipal AuthUser user) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Map.of("status", "failed"));
        }
        if (!"CLIENT".equalsIgnoreCase(user.getRole())) {
            return ResponseEntity.ok(Map.of("status", "ignored"));
        }

        String sessionKey = body != null ? body.get("sessionKey") : null;
        Instant now = Instant.now();

        ClientActivityLog log = null;
        if (sessionKey != null && !sessionKey.isBlank()) {
            log = activityRepo.findBySessionKey(sessionKey.trim()).orElse(null);
            if (log != null && !user.getId().equals(log.getClientId())) {
                log = null;
            }
        }
        if (log == null) {
            log = activityRepo.findFirstByClientIdAndStatusOrderByLoginAtDesc(user.getId(), "ACTIVE").orElse(null);
        }

        if (log != null && "ACTIVE".equals(log.getStatus())) {
            // Enforce strict 1-hour session limit
            if (log.getExpiresAt() != null && now.isAfter(log.getExpiresAt())) {
                log.setStatus("LOGGED_OUT");
                log.setLogoutAt(log.getExpiresAt());
                log.setLogoutReason("SESSION_EXPIRED_1HR");
                activityRepo.save(log);
                return ResponseEntity.status(401).body(Map.of(
                        "status", "expired_1hr",
                        "expired", true,
                        "message", "1-hour client session limit reached. Please sign in again."
                ));
            }
            log.setLastHeartbeatAt(now);
            activityRepo.save(log);
            long remainingSeconds = log.getExpiresAt() != null
                    ? Math.max(0L, log.getExpiresAt().getEpochSecond() - now.getEpochSecond())
                    : CLIENT_SESSION_DURATION_SECONDS;
            return ResponseEntity.ok(Map.of(
                    "status", "active",
                    "sessionKey", log.getSessionKey(),
                    "loginAt", log.getLoginAt().toString(),
                    "expiresAt", log.getExpiresAt() != null ? log.getExpiresAt().toString() : "",
                    "remainingSeconds", remainingSeconds
            ));
        }

        // Reject if explicit sessionKey was already logged out / expired
        if (log != null && "LOGGED_OUT".equals(log.getStatus())) {
            return ResponseEntity.status(401).body(Map.of(
                    "status", "expired",
                    "expired", true,
                    "message", "Session ended. Please sign in again."
            ));
        }

        Client client = clientRepo.findById(user.getId()).orElse(null);
        if (client == null) {
            return ResponseEntity.status(403).body(Map.of("status", "not_found"));
        }

        Instant expiresAt = now.plusSeconds(CLIENT_SESSION_DURATION_SECONDS);
        ClientActivityLog resumed = new ClientActivityLog();
        resumed.setClientId(client.getId());
        resumed.setClientName(client.getName());
        resumed.setClientEmail(client.getEmail());
        resumed.setClientMobile(client.getMobile());
        resumed.setLegalName(client.getLegalname());
        resumed.setSessionKey(UUID.randomUUID().toString());
        resumed.setLoginAt(now);
        resumed.setExpiresAt(expiresAt);
        resumed.setLastHeartbeatAt(now);
        resumed.setStatus("ACTIVE");
        activityRepo.save(resumed);

        return ResponseEntity.ok(Map.of(
                "status", "active",
                "sessionKey", resumed.getSessionKey(),
                "loginAt", resumed.getLoginAt().toString(),
                "expiresAt", resumed.getExpiresAt().toString(),
                "remainingSeconds", CLIENT_SESSION_DURATION_SECONDS
        ));
    }

    @PostMapping("/Logout")
    public ResponseEntity<Object> logout(
            @RequestBody(required = false) Map<String, String> body,
            @AuthenticationPrincipal AuthUser user) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Map.of("status", "failed"));
        }
        if (!"CLIENT".equalsIgnoreCase(user.getRole())) {
            return ResponseEntity.ok(Map.of("status", "ignored"));
        }

        String sessionKey = body != null ? body.get("sessionKey") : null;
        String reason = body != null && body.get("reason") != null ? body.get("reason") : "MANUAL_LOGOUT";
        Instant now = Instant.now();

        boolean closedSpecific = false;
        if (sessionKey != null && !sessionKey.isBlank()) {
            ClientActivityLog log = activityRepo.findBySessionKey(sessionKey.trim()).orElse(null);
            if (log != null && user.getId().equals(log.getClientId()) && "ACTIVE".equals(log.getStatus())) {
                log.setStatus("LOGGED_OUT");
                log.setLogoutAt(now);
                log.setLogoutReason(reason);
                activityRepo.save(log);
                closedSpecific = true;
            }
        }

        if (!closedSpecific) {
            List<ClientActivityLog> activeLogs = activityRepo.findByClientIdAndStatus(user.getId(), "ACTIVE");
            for (ClientActivityLog log : activeLogs) {
                log.setStatus("LOGGED_OUT");
                log.setLogoutAt(now);
                log.setLogoutReason(reason);
                activityRepo.save(log);
            }
        }

        return ResponseEntity.ok(Map.of("status", "success", "message", "Client logout recorded"));
    }
}
