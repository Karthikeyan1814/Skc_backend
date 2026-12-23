package skc.client.project.SKC_Backend_Files.Controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import skc.client.project.SKC_Backend_Files.Repo.AdminRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Repo.FirmSettingsRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffRepo;
import skc.client.project.SKC_Backend_Files.Security.JwtFilter;
import skc.client.project.SKC_Backend_Files.Service.EmailService;
import skc.client.project.SKC_Backend_Files.entity.Admin;
import skc.client.project.SKC_Backend_Files.entity.Client;
import skc.client.project.SKC_Backend_Files.entity.FirmSettings;
import skc.client.project.SKC_Backend_Files.entity.Staff;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@RestController
@RequestMapping("/skc/Dev")
public class DevController {

    @Autowired private FirmSettingsRepo firmRepo;
    @Autowired private ClientRepo clientRepo;
    @Autowired private StaffRepo staffRepo;
    @Autowired private AdminRepo adminRepo;
    @Autowired private EmailService emailService;

    private FirmSettings getOrCreateFirm() {
        return firmRepo.findById(1L).orElseGet(() -> firmRepo.save(new FirmSettings()));
    }

    private Map<String, String> collectUniqueRecipients(String audience) {
        String mode = audience != null ? audience.trim().toUpperCase() : "ALL";
        Map<String, String> emailToName = new LinkedHashMap<>();

        if ("ALL".equals(mode) || "CLIENTS".equals(mode)) {
            for (Client c : clientRepo.findAll()) {
                if (c.getEmail() != null && c.getEmail().trim().contains("@")) {
                    emailToName.putIfAbsent(c.getEmail().trim().toLowerCase(), c.getName() != null ? c.getName() : "Client");
                }
            }
        }
        if ("ALL".equals(mode) || "STAFF".equals(mode)) {
            for (Staff s : staffRepo.findAll()) {
                if (s.getEmail() != null && s.getEmail().trim().contains("@")) {
                    emailToName.putIfAbsent(s.getEmail().trim().toLowerCase(), s.getName() != null ? s.getName() : "Staff Officer");
                }
            }
        }
        if ("ALL".equals(mode) || "ADMINS".equals(mode)) {
            for (Admin a : adminRepo.findAll()) {
                if (a.getEmail() != null && a.getEmail().trim().contains("@")) {
                    emailToName.putIfAbsent(a.getEmail().trim().toLowerCase(), a.getName() != null ? a.getName() : "Administrator");
                }
            }
        }
        return emailToName;
    }

    @GetMapping("/Overview")
    public ResponseEntity<Object> getOverview() {
        FirmSettings firm = getOrCreateFirm();
        long clientEmails = clientRepo.findAll().stream().filter(c -> c.getEmail() != null && c.getEmail().contains("@")).count();
        long staffEmails = staffRepo.findAll().stream().filter(s -> s.getEmail() != null && s.getEmail().contains("@")).count();
        long adminEmails = adminRepo.findAll().stream().filter(a -> a.getEmail() != null && a.getEmail().contains("@")).count();
        int uniqueTotal = collectUniqueRecipients("ALL").size();

        Map<String, Object> res = new HashMap<>();
        res.put("maintenanceMode", Boolean.TRUE.equals(firm.getMaintenanceMode()));
        res.put("maintenanceMessage", firm.getMaintenanceMessage() != null ? firm.getMaintenanceMessage() : "The website is undergoing scheduled maintenance. Please check the site later.");
        res.put("maintenanceUpdatedAt", firm.getMaintenanceUpdatedAt());
        res.put("counts", Map.of(
                "clients", clientEmails,
                "staff", staffEmails,
                "admins", adminEmails,
                "uniqueTotal", uniqueTotal
        ));
        return ResponseEntity.ok(res);
    }

    @PostMapping("/Maintenance/Toggle")
    public ResponseEntity<Object> toggleMaintenance(@RequestBody(required = false) Map<String, Object> body) {
        FirmSettings firm = getOrCreateFirm();
        boolean nextState;
        if (body != null && body.containsKey("enabled")) {
            nextState = Boolean.TRUE.equals(body.get("enabled")) || "true".equalsIgnoreCase(String.valueOf(body.get("enabled")));
        } else {
            nextState = !Boolean.TRUE.equals(firm.getMaintenanceMode());
        }

        if (body != null && body.get("message") != null && !String.valueOf(body.get("message")).isBlank()) {
            firm.setMaintenanceMessage(String.valueOf(body.get("message")).trim());
        }

        firm.setMaintenanceMode(nextState);
        firm.setMaintenanceUpdatedAt(LocalDateTime.now());
        FirmSettings saved = firmRepo.save(firm);
        JwtFilter.invalidateMaintenanceCache();

        Map<String, Object> res = new HashMap<>();
        res.put("status", "success");
        res.put("maintenanceMode", Boolean.TRUE.equals(saved.getMaintenanceMode()));
        res.put("maintenanceMessage", saved.getMaintenanceMessage());
        res.put("maintenanceUpdatedAt", saved.getMaintenanceUpdatedAt());
        res.put("message", nextState ? "Site is now UNDER MAINTENANCE across all portals." : "Site maintenance ended. All portals are LIVE again.");
        return ResponseEntity.ok(res);
    }

    @PostMapping("/BroadcastEmail")
    public ResponseEntity<Object> broadcastEmail(@RequestBody Map<String, String> body) {
        String subject = body.get("subject") != null ? body.get("subject").trim() : "";
        String message = body.get("message") != null ? body.get("message").trim() : "";
        String audience = body.get("audience") != null ? body.get("audience").trim().toUpperCase() : "ALL";

        if (subject.isEmpty() || message.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "failed",
                    "message", "Subject and message are required."
            ));
        }

        Map<String, String> recipients = collectUniqueRecipients(audience);
        if (recipients.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "failed",
                    "message", "No registered email addresses found for the selected audience."
            ));
        }

        // Dispatch automated emails asynchronously so the Developer UI gets immediate feedback
        CompletableFuture.runAsync(() -> {
            int sentCount = 0;
            for (Map.Entry<String, String> entry : recipients.entrySet()) {
                try {
                    emailService.sendDevAutomatedBroadcastEmail(entry.getKey(), entry.getValue(), subject, message);
                    sentCount++;
                } catch (Exception ex) {
                    System.err.println(">>> [DevBroadcast] Failed for " + entry.getKey() + ": " + ex.getMessage());
                }
            }
            System.out.println(">>> [DevBroadcast] Completed automated dispatch to " + sentCount + "/" + recipients.size() + " recipients.");
        });

        return ResponseEntity.ok(Map.of(
                "status", "success",
                "totalQueued", recipients.size(),
                "audience", audience,
                "message", "Automated broadcast email queued for " + recipients.size() + " registered user(s)."
        ));
    }
}
