package skc.client.project.SKC_Backend_Files.Controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import skc.client.project.SKC_Backend_Files.Repo.StaffActivityLogRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffRepo;
import skc.client.project.SKC_Backend_Files.Wrapper.AuthUser;
import skc.client.project.SKC_Backend_Files.entity.Staff;
import skc.client.project.SKC_Backend_Files.entity.StaffActivityLog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/skc/Staff/Session")
public class StaffSessionController {

    @Autowired private StaffActivityLogRepo activityRepo;
    @Autowired private StaffRepo staffRepo;

    @PostMapping("/Heartbeat")
    public ResponseEntity<Object> heartbeat(
            @RequestBody(required = false) Map<String, String> body,
            @AuthenticationPrincipal AuthUser user) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Map.of("status", "failed"));
        }
        if (!"STAFF".equalsIgnoreCase(user.getRole())) {
            return ResponseEntity.ok(Map.of("status", "ignored"));
        }

        String sessionKey = body != null ? body.get("sessionKey") : null;
        Instant now = Instant.now();

        StaffActivityLog log = null;
        if (sessionKey != null && !sessionKey.isBlank()) {
            log = activityRepo.findBySessionKey(sessionKey.trim()).orElse(null);
            if (log != null && !user.getId().equals(log.getStaffId())) {
                log = null;
            }
        }
        if (log == null) {
            log = activityRepo.findFirstByStaffIdAndStatusOrderByLoginAtDesc(user.getId(), "ACTIVE").orElse(null);
        }

        if (log != null && "ACTIVE".equals(log.getStatus())) {
            log.setLastHeartbeatAt(now);
            activityRepo.save(log);
            return ResponseEntity.ok(Map.of("status", "active", "sessionKey", log.getSessionKey()));
        }

        // If tab survived server restart or prior session timed out while token stays valid in sessionStorage, reopen track
        Staff staff = staffRepo.findById(user.getId()).orElse(null);
        if (staff == null || !staff.isActive()) {
            return ResponseEntity.status(403).body(Map.of("status", "deactivated"));
        }
        StaffActivityLog resumed = new StaffActivityLog();
        resumed.setStaffId(staff.getId());
        resumed.setStaffName(staff.getName());
        resumed.setStaffEmail(staff.getEmail());
        resumed.setStaffMobile(staff.getMobile());
        resumed.setDesignation(staff.getDesignation());
        // Issue a fresh unique sessionKey whenever reopening a session row (never reuse a closed session's unique key)
        resumed.setSessionKey(java.util.UUID.randomUUID().toString());
        resumed.setLoginAt(now);
        resumed.setLastHeartbeatAt(now);
        resumed.setStatus("ACTIVE");
        activityRepo.save(resumed);

        return ResponseEntity.ok(Map.of("status", "active", "sessionKey", resumed.getSessionKey()));
    }

    @PostMapping("/Logout")
    public ResponseEntity<Object> logout(
            @RequestBody(required = false) Map<String, String> body,
            @AuthenticationPrincipal AuthUser user) {
        if (user == null || user.getId() == null) {
            return ResponseEntity.status(401).body(Map.of("status", "failed"));
        }
        if (!"STAFF".equalsIgnoreCase(user.getRole())) {
            return ResponseEntity.ok(Map.of("status", "ignored"));
        }

        String sessionKey = body != null ? body.get("sessionKey") : null;
        String reason = body != null && body.get("reason") != null ? body.get("reason") : "MANUAL_LOGOUT";
        Instant now = Instant.now();

        boolean closedSpecific = false;
        if (sessionKey != null && !sessionKey.isBlank()) {
            StaffActivityLog log = activityRepo.findBySessionKey(sessionKey.trim()).orElse(null);
            if (log != null && user.getId().equals(log.getStaffId()) && "ACTIVE".equals(log.getStatus())) {
                log.setStatus("LOGGED_OUT");
                log.setLogoutAt(now);
                log.setLogoutReason(reason);
                activityRepo.save(log);
                closedSpecific = true;
            }
        }

        if (!closedSpecific) {
            List<StaffActivityLog> activeLogs = activityRepo.findByStaffIdAndStatus(user.getId(), "ACTIVE");
            for (StaffActivityLog log : activeLogs) {
                log.setStatus("LOGGED_OUT");
                log.setLogoutAt(now);
                log.setLogoutReason(reason);
                activityRepo.save(log);
            }
        }

        return ResponseEntity.ok(Map.of("status", "success", "message", "Staff logout recorded"));
    }
}
