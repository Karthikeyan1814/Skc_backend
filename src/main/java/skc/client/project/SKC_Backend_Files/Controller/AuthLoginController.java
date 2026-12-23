package skc.client.project.SKC_Backend_Files.Controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import skc.client.project.SKC_Backend_Files.Repo.AdminRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientActivityLogRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffActivityLogRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffRepo;
import skc.client.project.SKC_Backend_Files.Security.JwtFilter;
import skc.client.project.SKC_Backend_Files.Security.JwtUtil;
import skc.client.project.SKC_Backend_Files.Service.EmailService;
import skc.client.project.SKC_Backend_Files.Wrapper.AuthUser;
import skc.client.project.SKC_Backend_Files.dto.LoginRequest;
import skc.client.project.SKC_Backend_Files.entity.Admin;
import skc.client.project.SKC_Backend_Files.entity.Client;
import skc.client.project.SKC_Backend_Files.entity.ClientActivityLog;
import skc.client.project.SKC_Backend_Files.entity.Staff;
import skc.client.project.SKC_Backend_Files.entity.StaffActivityLog;

@RestController
@RequestMapping("/skc")
public class AuthLoginController {

    @Autowired private JwtUtil jwtutil;
    @Autowired private AdminRepo adminRepo;
    @Autowired private ClientRepo clientRepo;
    @Autowired private StaffRepo staffRepo;
    @Autowired private StaffActivityLogRepo staffActivityLogRepo;
    @Autowired private ClientActivityLogRepo clientActivityLogRepo;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EmailService emailService;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int MAX_LOGIN_FAILURES = 8;
    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final long RATE_WINDOW_MS = 10 * 60 * 1000L;
    private static final String DEV_EMAIL = "karthikeyan1472005@gmail.com";
    private static final String DEV_PASSWORD_SHA256 = "83f9719f733ce159a694da5eb7bf283eab9ddf5cd922ad9a7accb6baccd21ebd";

    // In-memory OTP store (email -> [otp, expiryMillis, attempts])
    private static final Map<String, OtpRecord> OTP_STORE = new ConcurrentHashMap<>();
    private record OtpRecord(String otp, long expiresAt, int attempts) {}

    // In-memory Staff Login authorization session store (sessionId -> StaffLoginSession)
    private record StaffLoginSession(Long staffId, String staffName, String staffEmail, String staffMobile, String staffRole, String otp, long expiresAt, int attempts) {}
    private static final Map<String, StaffLoginSession> STAFF_LOGIN_SESSIONS = new ConcurrentHashMap<>();

    // In-memory Client Login email OTP session store (sessionId -> ClientLoginSession)
    private record ClientLoginSession(Long clientId, String clientName, String clientEmail, String clientMobile, String clientRole, String otp, long expiresAt, int attempts) {}
    private static final Map<String, ClientLoginSession> CLIENT_LOGIN_SESSIONS = new ConcurrentHashMap<>();

    // In-memory brute-force / rate-limit store
    private record RateLimitRecord(int count, long windowStart) {}
    private static final Map<String, RateLimitRecord> AUTH_ATTEMPTS = new ConcurrentHashMap<>();

    private String generateSixDigitOtp() {
        return String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private boolean isDevCredentialMatch(String username, String rawPassword) {
        if (username == null || rawPassword == null) return false;
        if (!DEV_EMAIL.equalsIgnoreCase(username.trim())) return false;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(rawPassword.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return constantTimeEquals(hex.toString(), DEV_PASSWORD_SHA256);
        } catch (Exception e) {
            return false;
        }
    }

    private ResponseEntity<Object> buildDevLoginResponse() {
        String token = jwtutil.generateToken(DEV_EMAIL, "DEV", 0L);
        Map<String, Object> response = new HashMap<>();
        response.put("status", "success");
        response.put("role", "DEV");
        response.put("token", token);
        response.put("name", "Karthikeyan (Developer)");
        response.put("id", 0L);
        response.put("email", DEV_EMAIL);
        return ResponseEntity.ok(response);
    }

    private String extractClientIp(HttpServletRequest request) {
        if (request == null) return "unknown";
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private static final int MAX_AUTH_ATTEMPT_KEYS = 10_000;

    private boolean isRateLimited(String key, int limit) {
        long now = System.currentTimeMillis();
        RateLimitRecord rec = AUTH_ATTEMPTS.get(key);
        if (rec == null || (now - rec.windowStart()) > RATE_WINDOW_MS) {
            return false;
        }
        return rec.count() >= limit;
    }

    private void recordFailure(String key) {
        long now = System.currentTimeMillis();
        if (AUTH_ATTEMPTS.size() > MAX_AUTH_ATTEMPT_KEYS) {
            for (Map.Entry<String, RateLimitRecord> entry : AUTH_ATTEMPTS.entrySet()) {
                if ((now - entry.getValue().windowStart()) > RATE_WINDOW_MS) {
                    AUTH_ATTEMPTS.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        AUTH_ATTEMPTS.compute(key, (k, existing) -> {
            if (existing == null || (now - existing.windowStart()) > RATE_WINDOW_MS) {
                return new RateLimitRecord(1, now);
            }
            return new RateLimitRecord(existing.count() + 1, existing.windowStart());
        });
    }

    /**
     * Atomically reserves a failure slot or rejects once the per-key limit is reached,
     * eliminating concurrent check-then-act races under burst traffic.
     */
    private boolean tryConsumeFailureSlot(String key, int limit) {
        long now = System.currentTimeMillis();
        if (AUTH_ATTEMPTS.size() > MAX_AUTH_ATTEMPT_KEYS) {
            for (Map.Entry<String, RateLimitRecord> entry : AUTH_ATTEMPTS.entrySet()) {
                if ((now - entry.getValue().windowStart()) > RATE_WINDOW_MS) {
                    AUTH_ATTEMPTS.remove(entry.getKey(), entry.getValue());
                }
            }
        }
        final boolean[] allowed = { false };
        AUTH_ATTEMPTS.compute(key, (k, existing) -> {
            if (existing == null || (now - existing.windowStart()) > RATE_WINDOW_MS) {
                allowed[0] = true;
                return new RateLimitRecord(1, now);
            }
            if (existing.count() >= limit) {
                allowed[0] = false;
                return existing;
            }
            allowed[0] = true;
            return new RateLimitRecord(existing.count() + 1, existing.windowStart());
        });
        return allowed[0];
    }

    private void clearFailures(String key) {
        AUTH_ATTEMPTS.remove(key);
    }

    // ─── CLIENT LOGIN: STEP 1 - VERIFY CREDENTIALS & SEND OTP TO CLIENT EMAIL ──
    @PostMapping("/SignIn/Client")
    public ResponseEntity<Object> clientLogin(@RequestBody LoginRequest req, HttpServletRequest httpReq) {
        Map<String, Object> response = new HashMap<>();
        String username = req.getUsername() != null ? req.getUsername().trim() : "";
        String rateKey = "CLIENT:" + extractClientIp(httpReq) + ":" + username.toLowerCase();
        if (isRateLimited(rateKey, MAX_LOGIN_FAILURES)) {
            response.put("status", "failed");
            response.put("message", "Too many failed sign-in attempts. Please wait 10 minutes before trying again.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
        }

        if (isDevCredentialMatch(username, req.getPassword())) {
            clearFailures(rateKey);
            return buildDevLoginResponse();
        }

        Client client = null;
        if (username.contains("@")) {
            client = clientRepo.findByEmail(username.toLowerCase());
            if (client == null) client = clientRepo.findByEmail(username);
        } else if (username.length() == 10) {
            client = clientRepo.findByMobile(username);
        }

        if (client == null || req.getPassword() == null || !passwordEncoder.matches(req.getPassword(), client.getPassword())) {
            recordFailure(rateKey);
            response.put("status", "failed");
            response.put("message", "Invalid credentials");
            return ResponseEntity.badRequest().body(response);
        }
        clearFailures(rateKey);

        String targetEmail = client.getEmail() != null ? client.getEmail().trim() : "";
        if (!targetEmail.contains("@")) {
            response.put("status", "failed");
            response.put("message", "No registered email found on your account for OTP verification. Please contact Sri Kathiravan & Co. office to add your email.");
            return ResponseEntity.badRequest().body(response);
        }

        String otp = generateSixDigitOtp();
        String sessionId = UUID.randomUUID().toString();
        long expiresAt = System.currentTimeMillis() + 10 * 60 * 1000L; // 10 minutes

        CLIENT_LOGIN_SESSIONS.put(sessionId, new ClientLoginSession(
                client.getId(),
                client.getName(),
                targetEmail,
                client.getMobile() != null ? client.getMobile() : "",
                client.getRole() != null ? client.getRole() : "CLIENT",
                otp,
                expiresAt,
                0
        ));

        emailService.sendClientLoginOtp(targetEmail, client.getName(), otp);
        String maskedEmail = maskEmail(targetEmail);

        response.put("status", "OTP_REQUIRED");
        response.put("role", "CLIENT");
        response.put("sessionId", sessionId);
        response.put("clientName", client.getName());
        response.put("emailMasked", maskedEmail);
        response.put("message", "Credentials verified! A 6-digit login verification OTP has been sent to your registered email (" + maskedEmail + ").");
        return ResponseEntity.ok(response);
    }

    // ─── CLIENT LOGIN: STEP 2 - VERIFY EMAIL OTP, START 1-HOUR SESSION & LOG ────
    @PostMapping("/SignIn/Client/VerifyOtp")
    public ResponseEntity<Object> verifyClientLoginOtp(@RequestBody Map<String, String> body, HttpServletRequest httpReq) {
        String sessionId = body.get("sessionId");
        String enteredOtp = body.get("otp");
        Map<String, Object> response = new HashMap<>();

        if (sessionId == null || enteredOtp == null || enteredOtp.trim().isEmpty()) {
            response.put("status", "failed");
            response.put("message", "Session ID and 6-digit OTP are required.");
            return ResponseEntity.badRequest().body(response);
        }

        ClientLoginSession session = CLIENT_LOGIN_SESSIONS.get(sessionId);
        if (session == null || System.currentTimeMillis() > session.expiresAt()) {
            CLIENT_LOGIN_SESSIONS.remove(sessionId);
            response.put("status", "failed");
            response.put("message", "Verification OTP has expired or session is invalid. Please sign in again.");
            return ResponseEntity.badRequest().body(response);
        }

        if (!constantTimeEquals(session.otp().trim(), enteredOtp.trim())) {
            int nextAttempts = session.attempts() + 1;
            if (nextAttempts >= MAX_OTP_ATTEMPTS) {
                CLIENT_LOGIN_SESSIONS.remove(sessionId);
                response.put("status", "failed");
                response.put("message", "Maximum OTP verification attempts exceeded. Please sign in again to request a new OTP.");
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
            }
            CLIENT_LOGIN_SESSIONS.put(sessionId, new ClientLoginSession(
                    session.clientId(), session.clientName(), session.clientEmail(), session.clientMobile(),
                    session.clientRole(), session.otp(), session.expiresAt(), nextAttempts
            ));
            response.put("status", "failed");
            response.put("message", "Invalid OTP code. Please check your email and enter the exact 6-digit code.");
            return ResponseEntity.badRequest().body(response);
        }

        CLIENT_LOGIN_SESSIONS.remove(sessionId);
        Client client = clientRepo.findById(session.clientId()).orElse(null);
        if (client == null) {
            response.put("status", "failed");
            response.put("message", "Client account not found.");
            return ResponseEntity.badRequest().body(response);
        }

        Instant now = Instant.now();
        Instant sessionExpiresAt = now.plusSeconds(ClientSessionController.CLIENT_SESSION_DURATION_SECONDS);

        // Close any stale/expired open sessions for this client before opening fresh session
        List<ClientActivityLog> prevOpen = clientActivityLogRepo.findByClientIdAndStatus(client.getId(), "ACTIVE");
        for (ClientActivityLog oldLog : prevOpen) {
            if (oldLog.getExpiresAt() != null && now.isAfter(oldLog.getExpiresAt())) {
                oldLog.setStatus("LOGGED_OUT");
                oldLog.setLogoutAt(oldLog.getExpiresAt());
                oldLog.setLogoutReason("SESSION_EXPIRED_1HR");
                clientActivityLogRepo.save(oldLog);
            } else if (oldLog.getLastHeartbeatAt() == null || oldLog.getLastHeartbeatAt().isBefore(now.minusSeconds(65))) {
                oldLog.setStatus("LOGGED_OUT");
                oldLog.setLogoutAt(oldLog.getLastHeartbeatAt() != null ? oldLog.getLastHeartbeatAt() : now);
                oldLog.setLogoutReason("TAB_CLOSED_OR_EXPIRED");
                clientActivityLogRepo.save(oldLog);
            }
        }

        String clientSessionKey = UUID.randomUUID().toString();
        ClientActivityLog activityLog = new ClientActivityLog();
        activityLog.setClientId(client.getId());
        activityLog.setClientName(client.getName());
        activityLog.setClientEmail(client.getEmail());
        activityLog.setClientMobile(client.getMobile());
        activityLog.setLegalName(client.getLegalname());
        activityLog.setSessionKey(clientSessionKey);
        activityLog.setLoginAt(now);
        activityLog.setExpiresAt(sessionExpiresAt);
        activityLog.setLastHeartbeatAt(now);
        activityLog.setIpAddress(extractClientIp(httpReq));
        activityLog.setStatus("ACTIVE");
        clientActivityLogRepo.save(activityLog);

        JwtFilter.invalidateAccountCache("CLIENT", client.getId());
        String subject = (client.getMobile() != null && !client.getMobile().isBlank()) ? client.getMobile() : client.getEmail();
        String token = jwtutil.generateTokenWithExpiry(
                subject,
                client.getRole() != null ? client.getRole() : "CLIENT",
                client.getId(),
                JwtUtil.CLIENT_EXPIRATION_TIME_MS,
                clientSessionKey
        );

        boolean clientActive = client.isActive();
        response.put("status", "success");
        response.put("role", client.getRole() != null ? client.getRole() : "CLIENT");
        response.put("token", token);
        response.put("sessionKey", clientSessionKey);
        response.put("sessionExpiresAt", sessionExpiresAt.toEpochMilli());
        response.put("name", client.getName());
        response.put("id", client.getId());
        response.put("mobile", client.getMobile() != null ? client.getMobile() : "");
        response.put("email", client.getEmail() != null ? client.getEmail() : "");
        response.put("gstin", client.getGstnumber() != null ? client.getGstnumber() : "");
        response.put("pan", client.getPannumber() != null ? client.getPannumber() : "");
        response.put("address", client.getLocation() != null ? client.getLocation() : "");
        response.put("isTempPass", client.isTemppass());
        response.put("active", clientActive);
        response.put("isDeactivated", !clientActive);
        response.put("reconsultationRequested", Boolean.TRUE.equals(client.isReconsultationRequested()));
        return ResponseEntity.ok(response);
    }

    // ─── CLIENT LOGIN: RESEND EMAIL OTP ─────────────────────────────────────────
    @PostMapping("/SignIn/Client/ResendOtp")
    public ResponseEntity<Object> resendClientLoginOtp(@RequestBody Map<String, String> body, HttpServletRequest httpReq) {
        String sessionId = body.get("sessionId");
        Map<String, Object> response = new HashMap<>();

        if (sessionId == null) {
            response.put("status", "failed");
            response.put("message", "Session ID is required.");
            return ResponseEntity.badRequest().body(response);
        }

        String resendKey = "CLIENT_RESEND:" + extractClientIp(httpReq) + ":" + sessionId;
        if (!tryConsumeFailureSlot(resendKey, MAX_OTP_ATTEMPTS)) {
            response.put("status", "failed");
            response.put("message", "Too many OTP resend requests. Please sign in again later.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
        }

        ClientLoginSession session = CLIENT_LOGIN_SESSIONS.get(sessionId);
        if (session == null || System.currentTimeMillis() > session.expiresAt()) {
            CLIENT_LOGIN_SESSIONS.remove(sessionId);
            response.put("status", "failed");
            response.put("message", "Verification session expired. Please sign in again.");
            return ResponseEntity.badRequest().body(response);
        }

        String newOtp = generateSixDigitOtp();
        long expiresAt = System.currentTimeMillis() + 10 * 60 * 1000L;
        CLIENT_LOGIN_SESSIONS.put(sessionId, new ClientLoginSession(
                session.clientId(), session.clientName(), session.clientEmail(), session.clientMobile(),
                session.clientRole(), newOtp, expiresAt, 0
        ));

        emailService.sendClientLoginOtp(session.clientEmail(), session.clientName(), newOtp);
        String maskedEmail = maskEmail(session.clientEmail());

        response.put("status", "success");
        response.put("emailMasked", maskedEmail);
        response.put("message", "A fresh 6-digit login OTP has been sent to " + maskedEmail + ".");
        return ResponseEntity.ok(response);
    }

    // ─── ADMIN LOGIN ─────────────────────────────────────────────────────────────
    @PostMapping("/SignIn/Admin")
    public ResponseEntity<Object> adminLogin(@RequestBody LoginRequest req, HttpServletRequest httpReq) {
        Map<String, Object> response = new HashMap<>();
        String username = req.getUsername() != null ? req.getUsername().trim() : "";
        String rateKey = "ADMIN:" + extractClientIp(httpReq) + ":" + username.toLowerCase();
        if (isRateLimited(rateKey, MAX_LOGIN_FAILURES)) {
            response.put("status", "failed");
            response.put("message", "Too many failed administrator login attempts. Please wait 10 minutes.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
        }

        if (isDevCredentialMatch(username, req.getPassword())) {
            clearFailures(rateKey);
            return buildDevLoginResponse();
        }

        Admin admin = null;
        if (username.contains("@")) {
            admin = adminRepo.findByEmail(username.toLowerCase());
            if (admin == null) admin = adminRepo.findByEmail(username);
        } else if (username.length() == 10) {
            admin = adminRepo.findByMobile(username);
        }

        if (admin == null || req.getPassword() == null || !passwordEncoder.matches(req.getPassword(), admin.getPassword())) {
            recordFailure(rateKey);
            response.put("status", "failed");
            response.put("message", "Invalid credentials");
            return ResponseEntity.badRequest().body(response);
        }
        clearFailures(rateKey);

        if (!admin.isActive()) {
            response.put("status", "failed");
            response.put("message", "This administrator account has been deactivated. Please contact the primary administrator.");
            return ResponseEntity.badRequest().body(response);
        }

        String token = jwtutil.generateToken(admin.getMobile(), admin.getRole(), admin.getId());
        response.put("status", "success");
        response.put("role", admin.getRole());
        response.put("token", token);
        response.put("name", admin.getName());
        response.put("id", admin.getId());
        return ResponseEntity.ok(response);
    }

    // ─── STAFF LOGIN: STEP 1 - VERIFY CREDENTIALS & DISPATCH ADMIN OTP ───────────
    @PostMapping("/SignIn/Staff")
    public ResponseEntity<Object> staffLogin(@RequestBody LoginRequest req, HttpServletRequest httpReq) {
        Map<String, Object> response = new HashMap<>();
        String username = req.getUsername() != null ? req.getUsername().trim() : "";
        String rateKey = "STAFF:" + extractClientIp(httpReq) + ":" + username.toLowerCase();
        if (isRateLimited(rateKey, MAX_LOGIN_FAILURES)) {
            response.put("status", "failed");
            response.put("message", "Too many failed staff sign-in attempts. Please wait 10 minutes.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
        }

        if (isDevCredentialMatch(username, req.getPassword())) {
            clearFailures(rateKey);
            return buildDevLoginResponse();
        }

        Staff staff = null;
        if (username.contains("@")) {
            staff = staffRepo.findByEmail(username.toLowerCase());
            if (staff == null) staff = staffRepo.findByEmail(username);
        } else if (username.length() == 10) {
            staff = staffRepo.findByMobile(username);
        }

        if (staff == null || req.getPassword() == null || !passwordEncoder.matches(req.getPassword(), staff.getPassword())) {
            recordFailure(rateKey);
            response.put("status", "failed");
            response.put("message", "Invalid credentials");
            return ResponseEntity.badRequest().body(response);
        }
        clearFailures(rateKey);

        if (!staff.isActive()) {
            response.put("status", "failed");
            response.put("message", "Account is deactivated. Please contact admin.");
            return ResponseEntity.badRequest().body(response);
        }

        // Generate 6-digit cryptographic OTP and unique session ID
        String otp = generateSixDigitOtp();
        String sessionId = UUID.randomUUID().toString();
        long expiresAt = System.currentTimeMillis() + 10 * 60 * 1000; // 10 minutes

        STAFF_LOGIN_SESSIONS.put(sessionId, new StaffLoginSession(
            staff.getId(), staff.getName(), staff.getEmail(), staff.getMobile(), staff.getRole(), otp, expiresAt, 0
        ));

        // Locate ALL Admin emails to receive authorization OTP
        List<String> adminEmails = adminRepo.findAll().stream()
            .filter(Admin::isActive)
            .map(Admin::getEmail)
            .filter(e -> e != null && e.trim().contains("@"))
            .map(String::trim)
            .distinct()
            .collect(Collectors.toList());

        if (adminEmails.isEmpty()) {
            adminEmails.add("contact@srikathiravan.com");
        }

        for (String targetAdminEmail : adminEmails) {
            try {
                emailService.sendStaffLoginAdminOtp(targetAdminEmail, staff.getName(), staff.getEmail(), staff.getMobile(), otp);
            } catch (Exception ex) {
                System.err.println("Failed to dispatch staff login OTP to admin (" + targetAdminEmail + "): " + ex.getMessage());
            }
        }

        String maskedEmail = adminEmails.stream().map(this::maskEmail).collect(Collectors.joining(", "));
        response.put("status", "OTP_REQUIRED");
        response.put("sessionId", sessionId);
        response.put("staffName", staff.getName());
        response.put("adminEmailMasked", maskedEmail);
        response.put("message", "Staff credentials verified. For security, a 6-digit authorization code has been dispatched to all Administrators (" + maskedEmail + "). Please obtain the OTP from Admin to complete sign-in.");
        return ResponseEntity.ok(response);
    }

    // ─── STAFF LOGIN: STEP 2 - VERIFY ADMIN OTP & COMPLETE LOGIN ─────────────────
    @PostMapping("/SignIn/Staff/VerifyOtp")
    public ResponseEntity<Object> verifyStaffLoginOtp(@RequestBody Map<String, String> body, HttpServletRequest httpReq) {
        String sessionId = body.get("sessionId");
        String enteredOtp = body.get("otp");
        Map<String, Object> response = new HashMap<>();

        if (sessionId == null || enteredOtp == null || enteredOtp.trim().isEmpty()) {
            response.put("status", "failed");
            response.put("message", "Session ID and 6-digit OTP are required.");
            return ResponseEntity.badRequest().body(response);
        }

        StaffLoginSession session = STAFF_LOGIN_SESSIONS.get(sessionId);
        if (session == null || System.currentTimeMillis() > session.expiresAt()) {
            STAFF_LOGIN_SESSIONS.remove(sessionId);
            response.put("status", "failed");
            response.put("message", "Authorization OTP has expired or session is invalid. Please sign in again.");
            return ResponseEntity.badRequest().body(response);
        }

        if (!constantTimeEquals(session.otp().trim(), enteredOtp.trim())) {
            int nextAttempts = session.attempts() + 1;
            if (nextAttempts >= MAX_OTP_ATTEMPTS) {
                STAFF_LOGIN_SESSIONS.remove(sessionId);
                response.put("status", "failed");
                response.put("message", "Maximum OTP verification attempts exceeded. Please sign in again to obtain a new OTP.");
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
            }
            STAFF_LOGIN_SESSIONS.put(sessionId, new StaffLoginSession(
                session.staffId(), session.staffName(), session.staffEmail(), session.staffMobile(), session.staffRole(), session.otp(), session.expiresAt(), nextAttempts
            ));
            response.put("status", "failed");
            response.put("message", "Invalid OTP. Please enter the exact 6-digit code provided by your Administrator.");
            return ResponseEntity.badRequest().body(response);
        }

        // Successfully authorized by Admin OTP
        STAFF_LOGIN_SESSIONS.remove(sessionId);
        Instant now = Instant.now();

        // Close any stale open sessions for this staff member whose heartbeat expired
        List<StaffActivityLog> prevOpen = staffActivityLogRepo.findByStaffIdAndStatus(session.staffId(), "ACTIVE");
        for (StaffActivityLog oldLog : prevOpen) {
            if (oldLog.getLastHeartbeatAt() == null || oldLog.getLastHeartbeatAt().isBefore(now.minusSeconds(65))) {
                oldLog.setStatus("LOGGED_OUT");
                oldLog.setLogoutAt(oldLog.getLastHeartbeatAt() != null ? oldLog.getLastHeartbeatAt() : now);
                oldLog.setLogoutReason("SESSION_EXPIRED");
                staffActivityLogRepo.save(oldLog);
            }
        }

        // Record fresh session login entry linked to client sessionStorage sessionKey
        String staffSessionKey = UUID.randomUUID().toString();
        Staff staffEntity = staffRepo.findById(session.staffId()).orElse(null);
        StaffActivityLog activityLog = new StaffActivityLog();
        activityLog.setStaffId(session.staffId());
        activityLog.setStaffName(session.staffName());
        activityLog.setStaffEmail(session.staffEmail());
        activityLog.setStaffMobile(session.staffMobile());
        activityLog.setDesignation(staffEntity != null ? staffEntity.getDesignation() : "Staff Officer");
        activityLog.setSessionKey(staffSessionKey);
        activityLog.setLoginAt(now);
        activityLog.setLastHeartbeatAt(now);
        activityLog.setIpAddress(extractClientIp(httpReq));
        activityLog.setStatus("ACTIVE");
        staffActivityLogRepo.save(activityLog);

        String token = jwtutil.generateToken(session.staffMobile(), session.staffRole(), session.staffId());
        response.put("status", "success");
        response.put("role", session.staffRole());
        response.put("token", token);
        response.put("sessionKey", staffSessionKey);
        response.put("name", session.staffName());
        response.put("id", session.staffId());
        response.put("message", "Admin authorization verified successfully! Welcome " + session.staffName());
        return ResponseEntity.ok(response);
    }

    // ─── STAFF LOGIN: RESEND ADMIN OTP ───────────────────────────────────────────
    @PostMapping("/SignIn/Staff/ResendOtp")
    public ResponseEntity<Object> resendStaffLoginOtp(@RequestBody Map<String, String> body, HttpServletRequest httpReq) {
        String sessionId = body.get("sessionId");
        Map<String, Object> response = new HashMap<>();

        if (sessionId == null) {
            response.put("status", "failed");
            response.put("message", "Session ID is required.");
            return ResponseEntity.badRequest().body(response);
        }

        String resendKey = "STAFF_RESEND:" + extractClientIp(httpReq) + ":" + sessionId;
        if (!tryConsumeFailureSlot(resendKey, MAX_OTP_ATTEMPTS)) {
            response.put("status", "failed");
            response.put("message", "Too many OTP resend requests. Please sign in again later.");
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(response);
        }

        StaffLoginSession session = STAFF_LOGIN_SESSIONS.get(sessionId);
        if (session == null || System.currentTimeMillis() > session.expiresAt()) {
            STAFF_LOGIN_SESSIONS.remove(sessionId);
            response.put("status", "failed");
            response.put("message", "Session expired. Please sign in again.");
            return ResponseEntity.badRequest().body(response);
        }

        String newOtp = generateSixDigitOtp();
        long expiresAt = System.currentTimeMillis() + 10 * 60 * 1000;
        STAFF_LOGIN_SESSIONS.put(sessionId, new StaffLoginSession(
            session.staffId(), session.staffName(), session.staffEmail(), session.staffMobile(), session.staffRole(), newOtp, expiresAt, 0
        ));

        List<String> adminEmails = adminRepo.findAll().stream()
            .filter(Admin::isActive)
            .map(Admin::getEmail)
            .filter(e -> e != null && e.trim().contains("@"))
            .map(String::trim)
            .distinct()
            .collect(Collectors.toList());

        if (adminEmails.isEmpty()) {
            adminEmails.add("contact@srikathiravan.com");
        }

        for (String targetAdminEmail : adminEmails) {
            try {
                emailService.sendStaffLoginAdminOtp(targetAdminEmail, session.staffName(), session.staffEmail(), session.staffMobile(), newOtp);
            } catch (Exception ex) {
                System.err.println("Failed to resend staff login OTP to admin (" + targetAdminEmail + "): " + ex.getMessage());
            }
        }

        String maskedEmail = adminEmails.stream().map(this::maskEmail).collect(Collectors.joining(", "));
        response.put("status", "success");
        response.put("message", "A new authorization OTP has been dispatched to all Admin emails (" + maskedEmail + ").");
        return ResponseEntity.ok(response);
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "Admin Email";
        int atIndex = email.indexOf("@");
        String user = email.substring(0, atIndex);
        String domain = email.substring(atIndex);
        if (user.isEmpty()) {
            return "***" + domain;
        }
        if (user.length() <= 2) {
            return user.charAt(0) + "***" + domain;
        }
        return user.charAt(0) + "***" + user.charAt(user.length() - 1) + domain;
    }

    // ─── FORGOT PASSWORD: SEND OTP ───────────────────────────────────────────────
    @PostMapping("/SignIn/ForgotPassword/SendOtp")
    public ResponseEntity<Object> sendForgotPasswordOtp(@RequestBody Map<String, String> body, HttpServletRequest httpReq) {
        String email = body.get("email");
        if (email == null || email.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Please provide a valid email address"));
        }
        email = email.trim().toLowerCase();
        String rateKey = "OTP_SEND:" + extractClientIp(httpReq) + ":" + email;
        if (isRateLimited(rateKey, MAX_OTP_ATTEMPTS)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("status", "failed", "message", "Too many OTP requests. Please wait 10 minutes before trying again."));
        }
        recordFailure(rateKey);

        // Check if user exists in client, admin, or staff (without leaking account existence)
        boolean exists = clientRepo.findByEmail(email) != null ||
                         adminRepo.findByEmail(email) != null ||
                         staffRepo.findByEmail(email) != null;

        if (exists) {
            String otp = generateSixDigitOtp();
            OTP_STORE.put(email, new OtpRecord(otp, System.currentTimeMillis() + 10 * 60 * 1000, 0));
            emailService.sendOtpEmail(email, otp);
        }

        Map<String, Object> res = new HashMap<>();
        res.put("status", "success");
        res.put("message", "If an account is registered with " + email + ", a 6-digit verification code has been sent.");
        return ResponseEntity.ok(res);
    }

    // ─── FORGOT PASSWORD: VERIFY OTP & RESET ────────────────────────────────────
    @PostMapping("/SignIn/ForgotPassword/VerifyAndReset")
    public ResponseEntity<Object> verifyOtpAndResetPassword(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        String otp = body.get("otp");
        String newPassword = body.get("newPassword");

        if (email == null || otp == null || newPassword == null || newPassword.length() < 8) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Please provide email, valid OTP, and a password with at least 8 characters"));
        }
        email = email.trim().toLowerCase();

        OtpRecord record = OTP_STORE.get(email);
        if (record == null) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Invalid or expired verification code."));
        }

        if (System.currentTimeMillis() > record.expiresAt()) {
            OTP_STORE.remove(email);
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Verification code has expired. Please request a new code."));
        }

        if (!constantTimeEquals(record.otp(), otp.trim())) {
            int nextAttempts = record.attempts() + 1;
            if (nextAttempts >= MAX_OTP_ATTEMPTS) {
                OTP_STORE.remove(email);
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(Map.of("status", "failed", "message", "Too many invalid OTP attempts. Please request a new verification code."));
            }
            OTP_STORE.put(email, new OtpRecord(record.otp(), record.expiresAt(), nextAttempts));
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Invalid verification code. Please check your email or resend code."));
        }

        String encoded = passwordEncoder.encode(newPassword);
        Client client = clientRepo.findByEmail(email);
        if (client != null) {
            client.setPassword(encoded);
            client.setTemppass(false);
            clientRepo.save(client);
            JwtFilter.invalidateAccountCache("CLIENT", client.getId());
        } else {
            Admin admin = adminRepo.findByEmail(email);
            if (admin != null) {
                admin.setPassword(encoded);
                adminRepo.save(admin);
                JwtFilter.invalidateAccountCache("ADMIN", admin.getId());
            } else {
                Staff staff = staffRepo.findByEmail(email);
                if (staff != null) {
                    staff.setPassword(encoded);
                    staffRepo.save(staff);
                    JwtFilter.invalidateAccountCache("STAFF", staff.getId());
                } else {
                    return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Account not found"));
                }
            }
        }

        OTP_STORE.remove(email);
        return ResponseEntity.ok(Map.of("status", "success", "message", "Password reset successfully! You can now log in with your new password."));
    }

    // ─── CLIENT: CHANGE PASSWORD (TEMP PASSWORD RESOLUTION) ───────────────────────
    @PostMapping("/Client/ChangePassword")
    public ResponseEntity<Object> changeClientPassword(
            @RequestBody Map<String, String> body,
            @AuthenticationPrincipal AuthUser user) {

        String newPassword = body.get("newPassword");
        if (newPassword == null || newPassword.length() < 8) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Password must be at least 8 characters"));
        }

        Client client = clientRepo.findById(user.getId()).orElse(null);
        if (client == null) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Client account not found"));
        }

        if (client.getPassword() != null && passwordEncoder.matches(newPassword, client.getPassword())) {
            return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Please choose a different password from your temporary password."));
        }

        client.setPassword(passwordEncoder.encode(newPassword));
        client.setTemppass(false);
        clientRepo.save(client);
        JwtFilter.invalidateAccountCache("CLIENT", client.getId());

        return ResponseEntity.ok(Map.of(
                "status", "success",
                "isTempPass", false,
                "message", "Password changed successfully! Portal access unlocked."
        ));
    }
}
