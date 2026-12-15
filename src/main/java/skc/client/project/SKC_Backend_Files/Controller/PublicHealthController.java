package skc.client.project.SKC_Backend_Files.Controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * Lightweight zero-database health endpoint for keepalive heartbeats and uptime monitors.
 */
@RestController
@RequestMapping("/skc")
public class PublicHealthController {

    @GetMapping({"/Public/Health", "/Public/Ping"})
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "SKC-Backend-Files",
                "timestamp", Instant.now().toString()
        ));
    }
}
