package skc.client.project.SKC_Backend_Files.Controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import skc.client.project.SKC_Backend_Files.Repo.FirmSettingsRepo;
import skc.client.project.SKC_Backend_Files.entity.FirmSettings;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Lightweight zero-database health endpoint for keepalive heartbeats and public site status.
 */
@RestController
@RequestMapping("/skc")
public class PublicHealthController {

    @Autowired
    private FirmSettingsRepo firmSettingsRepo;

    @GetMapping({"/Public/Health", "/Public/Ping"})
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "SKC-Backend-Files",
                "timestamp", Instant.now().toString()
        ));
    }

    @GetMapping({"/Public/Maintenance", "/Public/SiteStatus"})
    public ResponseEntity<Map<String, Object>> getMaintenanceStatus() {
        FirmSettings firm = firmSettingsRepo.findById(1L).orElse(null);
        boolean active = firm != null && Boolean.TRUE.equals(firm.getMaintenanceMode());
        String msg = (firm != null && firm.getMaintenanceMessage() != null && !firm.getMaintenanceMessage().isBlank())
                ? firm.getMaintenanceMessage()
                : "The website is undergoing scheduled maintenance. Please check the site later.";

        Map<String, Object> res = new HashMap<>();
        res.put("maintenanceMode", active);
        res.put("message", msg);
        res.put("updatedAt", firm != null && firm.getMaintenanceUpdatedAt() != null ? firm.getMaintenanceUpdatedAt().toString() : null);
        return ResponseEntity.ok(res);
    }
}
