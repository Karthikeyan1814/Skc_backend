package skc.client.project.SKC_Backend_Files.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "client_activity_logs")
public class ClientActivityLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long clientId;

    private String clientName;
    private String clientEmail;
    private String clientMobile;
    private String legalName;

    @Column(nullable = false, unique = true)
    private String sessionKey;

    @Column(nullable = false)
    private Instant loginAt;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant logoutAt;

    @Column(nullable = false)
    private Instant lastHeartbeatAt;

    private String ipAddress;

    @Column(nullable = false)
    private String status = "ACTIVE"; // ACTIVE | LOGGED_OUT

    private String logoutReason; // MANUAL_LOGOUT | TAB_CLOSED | TAB_CLOSED_OR_EXPIRED | SESSION_EXPIRED_1HR | ADMIN_DEACTIVATED

    public ClientActivityLog() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getClientId() { return clientId; }
    public void setClientId(Long clientId) { this.clientId = clientId; }

    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }

    public String getClientEmail() { return clientEmail; }
    public void setClientEmail(String clientEmail) { this.clientEmail = clientEmail; }

    public String getClientMobile() { return clientMobile; }
    public void setClientMobile(String clientMobile) { this.clientMobile = clientMobile; }

    public String getLegalName() { return legalName; }
    public void setLegalName(String legalName) { this.legalName = legalName; }

    public String getSessionKey() { return sessionKey; }
    public void setSessionKey(String sessionKey) { this.sessionKey = sessionKey; }

    public Instant getLoginAt() { return loginAt; }
    public void setLoginAt(Instant loginAt) { this.loginAt = loginAt; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }

    public Instant getLogoutAt() { return logoutAt; }
    public void setLogoutAt(Instant logoutAt) { this.logoutAt = logoutAt; }

    public Instant getLastHeartbeatAt() { return lastHeartbeatAt; }
    public void setLastHeartbeatAt(Instant lastHeartbeatAt) { this.lastHeartbeatAt = lastHeartbeatAt; }

    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getLogoutReason() { return logoutReason; }
    public void setLogoutReason(String logoutReason) { this.logoutReason = logoutReason; }
}
