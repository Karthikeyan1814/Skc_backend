package skc.client.project.SKC_Backend_Files.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "staff_activity_logs")
public class StaffActivityLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long staffId;

    private String staffName;
    private String staffEmail;
    private String staffMobile;
    private String designation;

    @Column(nullable = false, unique = true)
    private String sessionKey;

    @Column(nullable = false)
    private Instant loginAt;

    private Instant logoutAt;

    @Column(nullable = false)
    private Instant lastHeartbeatAt;

    private String ipAddress;

    @Column(nullable = false)
    private String status = "ACTIVE"; // ACTIVE | LOGGED_OUT

    private String logoutReason; // MANUAL_LOGOUT | TAB_CLOSED | SESSION_EXPIRED | ADMIN_DEACTIVATED

    public StaffActivityLog() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getStaffId() { return staffId; }
    public void setStaffId(Long staffId) { this.staffId = staffId; }

    public String getStaffName() { return staffName; }
    public void setStaffName(String staffName) { this.staffName = staffName; }

    public String getStaffEmail() { return staffEmail; }
    public void setStaffEmail(String staffEmail) { this.staffEmail = staffEmail; }

    public String getStaffMobile() { return staffMobile; }
    public void setStaffMobile(String staffMobile) { this.staffMobile = staffMobile; }

    public String getDesignation() { return designation; }
    public void setDesignation(String designation) { this.designation = designation; }

    public String getSessionKey() { return sessionKey; }
    public void setSessionKey(String sessionKey) { this.sessionKey = sessionKey; }

    public Instant getLoginAt() { return loginAt; }
    public void setLoginAt(Instant loginAt) { this.loginAt = loginAt; }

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
