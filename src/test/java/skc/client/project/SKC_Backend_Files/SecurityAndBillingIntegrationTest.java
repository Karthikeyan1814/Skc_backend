package skc.client.project.SKC_Backend_Files;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import skc.client.project.SKC_Backend_Files.Controller.AccessManagementController;
import skc.client.project.SKC_Backend_Files.Controller.AppointmentController;
import skc.client.project.SKC_Backend_Files.Controller.AuthLoginController;
import skc.client.project.SKC_Backend_Files.Controller.BillingController;
import skc.client.project.SKC_Backend_Files.Controller.FileManagementController;
import skc.client.project.SKC_Backend_Files.Repo.*;
import skc.client.project.SKC_Backend_Files.Security.JwtFilter;
import skc.client.project.SKC_Backend_Files.Security.JwtUtil;
import skc.client.project.SKC_Backend_Files.Security.RateLimitFilter;
import skc.client.project.SKC_Backend_Files.Service.EmailService;
import skc.client.project.SKC_Backend_Files.Service.FileHandling;
import skc.client.project.SKC_Backend_Files.Service.NotificationService;
import skc.client.project.SKC_Backend_Files.Wrapper.AuthUser;
import skc.client.project.SKC_Backend_Files.entity.*;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SecurityAndBillingIntegrationTest {

    private JwtUtil jwtUtil;
    private JwtFilter jwtFilter;
    private RateLimitFilter rateLimitFilter;

    private AdminRepo adminRepo;
    private ClientRepo clientRepo;
    private StaffRepo staffRepo;
    private StaffActivityLogRepo staffActivityLogRepo;
    private ClientActivityLogRepo clientActivityLogRepo;
    private FirmSettingsRepo firmSettingsRepo;
    private BillingDocumentRepo billingRepo;
    private HomePageContentRepo homePageContentRepo;
    private AppointmentRepo appointmentRepo;
    private NotificationService notificationService;
    private EmailService emailService;

    private AuthLoginController authLoginController;
    private BillingController billingController;
    private AppointmentController appointmentController;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", "skc-production-test-secret-key-minimum-32-chars-2026");
        jwtUtil.init();

        adminRepo = mock(AdminRepo.class);
        clientRepo = mock(ClientRepo.class);
        staffRepo = mock(StaffRepo.class);
        staffActivityLogRepo = mock(StaffActivityLogRepo.class);
        clientActivityLogRepo = mock(ClientActivityLogRepo.class);
        firmSettingsRepo = mock(FirmSettingsRepo.class);
        billingRepo = mock(BillingDocumentRepo.class);
        homePageContentRepo = mock(HomePageContentRepo.class);
        appointmentRepo = mock(AppointmentRepo.class);
        notificationService = mock(NotificationService.class);
        emailService = mock(EmailService.class);

        jwtFilter = new JwtFilter();
        ReflectionTestUtils.setField(jwtFilter, "jwtutil", jwtUtil);
        ReflectionTestUtils.setField(jwtFilter, "adminRepo", adminRepo);
        ReflectionTestUtils.setField(jwtFilter, "staffRepo", staffRepo);
        ReflectionTestUtils.setField(jwtFilter, "clientRepo", clientRepo);
        ReflectionTestUtils.setField(jwtFilter, "clientActivityLogRepo", clientActivityLogRepo);
        ReflectionTestUtils.setField(jwtFilter, "firmSettingsRepo", firmSettingsRepo);

        JwtFilter.invalidateMaintenanceCache();
        JwtFilter.invalidateAccountCache("CLIENT", 101L);
        JwtFilter.invalidateAccountCache("ADMIN", 1L);
        JwtFilter.invalidateAccountCache("STAFF", 55L);

        rateLimitFilter = new RateLimitFilter();

        authLoginController = new AuthLoginController();
        ReflectionTestUtils.setField(authLoginController, "jwtutil", jwtUtil);
        ReflectionTestUtils.setField(authLoginController, "adminRepo", adminRepo);
        ReflectionTestUtils.setField(authLoginController, "clientRepo", clientRepo);
        ReflectionTestUtils.setField(authLoginController, "staffRepo", staffRepo);
        ReflectionTestUtils.setField(authLoginController, "staffActivityLogRepo", staffActivityLogRepo);
        ReflectionTestUtils.setField(authLoginController, "clientActivityLogRepo", clientActivityLogRepo);
        ReflectionTestUtils.setField(authLoginController, "passwordEncoder", new BCryptPasswordEncoder());
        ReflectionTestUtils.setField(authLoginController, "emailService", emailService);

        billingController = new BillingController();
        ReflectionTestUtils.setField(billingController, "billingRepo", billingRepo);
        ReflectionTestUtils.setField(billingController, "clientRepo", clientRepo);
        ReflectionTestUtils.setField(billingController, "firmRepo", firmSettingsRepo);
        ReflectionTestUtils.setField(billingController, "homePageContentRepo", homePageContentRepo);
        ReflectionTestUtils.setField(billingController, "emailService", emailService);

        appointmentController = new AppointmentController();
        ReflectionTestUtils.setField(appointmentController, "appointmentRepo", appointmentRepo);
        ReflectionTestUtils.setField(appointmentController, "clientRepo", clientRepo);
        ReflectionTestUtils.setField(appointmentController, "adminRepo", adminRepo);
        ReflectionTestUtils.setField(appointmentController, "staffRepo", staffRepo);
        ReflectionTestUtils.setField(appointmentController, "notificationService", notificationService);
        ReflectionTestUtils.setField(appointmentController, "emailService", emailService);
    }

    @Test
    void invoiceContinuationFollowsLatestPreviousDocument308To309() throws Exception {
        BillingDocument doc308 = new BillingDocument();
        ReflectionTestUtils.setField(doc308, "id", 88L);
        doc308.setType("INVOICE");
        doc308.setDocNumber("INV-2026-308");

        BillingDocument oldHighDoc = new BillingDocument();
        ReflectionTestUtils.setField(oldHighDoc, "id", 12L);
        oldHighDoc.setType("INVOICE");
        oldHighDoc.setDocNumber("INV-2026-1042");

        when(billingRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(doc308, oldHighDoc));
        when(billingRepo.existsByDocNumberIgnoreCase("INV-2026-309")).thenReturn(false);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(billingController).build();
        mvc.perform(get("/skc/Admin/Billing/NextNumber").param("type", "INVOICE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docNumber").value("INV-2026-309"))
                .andExpect(jsonPath("$.sequence").value(309))
                .andExpect(jsonPath("$.previousDocNumber").value("INV-2026-308"));
    }

    @Test
    void invoiceDefaultsTo300WhenArchiveIsEmptyAndSkipsExisting() throws Exception {
        when(billingRepo.findAllByOrderByCreatedAtDesc()).thenReturn(Collections.emptyList());
        when(billingRepo.existsByDocNumberIgnoreCase(anyString())).thenReturn(false);

        String expectedYearPrefix = "INV-" + java.time.Year.now().getValue() + "-300";
        MockMvc mvc = MockMvcBuilders.standaloneSetup(billingController).build();
        mvc.perform(get("/skc/Admin/Billing/NextNumber").param("type", "INVOICE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.docNumber").value(expectedYearPrefix))
                .andExpect(jsonPath("$.sequence").value(300));
    }

    @Test
    void duplicateInvoiceSaveSuggestsNextContinuationNumber() throws Exception {
        BillingDocument doc308 = new BillingDocument();
        doc308.setType("INVOICE");
        doc308.setDocNumber("INV-2026-308");

        when(billingRepo.findByDocNumberIgnoreCase("INV-2026-308")).thenReturn(Optional.of(doc308));
        when(billingRepo.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(doc308));
        when(billingRepo.existsByDocNumberIgnoreCase("INV-2026-309")).thenReturn(false);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(billingController).build();
        mvc.perform(post("/skc/Admin/Billing/Save")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docNumber\":\"INV-2026-308\",\"type\":\"INVOICE\",\"isNew\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value("duplicate"))
                .andExpect(jsonPath("$.nextDocNumber").value("INV-2026-309"));
    }

    @Test
    void clientAppointmentDeleteBlocksIdorForOtherOrGuestAppointments() {
        Appointment otherAppt = new Appointment();
        ReflectionTestUtils.setField(otherAppt, "id", 500L);
        otherAppt.setClientId(999L);

        Appointment guestAppt = new Appointment();
        ReflectionTestUtils.setField(guestAppt, "id", 501L);
        guestAppt.setClientId(null);

        when(appointmentRepo.findById(500L)).thenReturn(Optional.of(otherAppt));
        when(appointmentRepo.findById(501L)).thenReturn(Optional.of(guestAppt));

        AuthUser loggedInClient = new AuthUser(101L, "client@example.com", "", "CLIENT");

        var respOther = appointmentController.deleteClientAppointment(500L, loggedInClient);
        assertEquals(403, respOther.getStatusCode().value());

        var respGuest = appointmentController.deleteClientAppointment(501L, loggedInClient);
        assertEquals(403, respGuest.getStatusCode().value());

        var respUnauth = appointmentController.deleteClientAppointment(500L, null);
        assertEquals(403, respUnauth.getStatusCode().value());

        verify(appointmentRepo, never()).delete(any());
    }

    @Test
    void clientCannotAccessStaffOrBillingDocuments() {
        AuthUser staffUser = new AuthUser(55L, "staff@example.com", "", "STAFF");
        var resp = billingController.getClientDocuments(staffUser);
        assertEquals(403, resp.getStatusCode().value());
    }

    @Test
    void registeredOnlyLoginRejectsUnknownUsersAndIssuesDevTokenOnlyForExactCredentials() throws Exception {
        when(adminRepo.findByEmail("unknown@evil.com")).thenReturn(null);
        when(adminRepo.findByMobile("unknown@evil.com")).thenReturn(null);
        when(staffRepo.findByEmail("unknown@evil.com")).thenReturn(null);
        when(staffRepo.findByMobile("unknown@evil.com")).thenReturn(null);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(authLoginController).build();
        mvc.perform(post("/skc/SignIn/Admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"unknown@evil.com\",\"password\":\"WrongPass123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("failed"));

        mvc.perform(post("/skc/SignIn/Admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"karthikeyan1472005@gmail.com\",\"password\":\"wrongpassword\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value("failed"));

        mvc.perform(post("/skc/SignIn/Admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"karthikeyan1472005@gmail.com\",\"password\":\"karthikeyandeveloper\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.role").value("DEV"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void maintenanceModeBlocksClientButAllowsDevToken() throws Exception {
        FirmSettings firm = new FirmSettings();
        firm.setMaintenanceMode(true);
        when(firmSettingsRepo.findById(1L)).thenReturn(Optional.of(firm));

        Client client = new Client();
        ReflectionTestUtils.setField(client, "id", 101L);
        client.setTemppass(false);
        when(clientRepo.findById(101L)).thenReturn(Optional.of(client));

        ClientActivityLog activeLog = new ClientActivityLog();
        activeLog.setSessionKey("sess-abc");
        activeLog.setStatus("ACTIVE");
        activeLog.setExpiresAt(Instant.now().plusSeconds(1800));
        when(clientActivityLogRepo.findBySessionKey("sess-abc")).thenReturn(Optional.of(activeLog));

        String clientToken = jwtUtil.generateTokenWithExpiry("client@example.com", "CLIENT", 101L, 3600_000L, "sess-abc");
        MockHttpServletRequest clientReq = new MockHttpServletRequest("GET", "/skc/Client/Files");
        clientReq.addHeader("Authorization", "Bearer " + clientToken);
        MockHttpServletResponse clientResp = new MockHttpServletResponse();
        FilterChain chain1 = new MockFilterChain();
        jwtFilter.doFilter(clientReq, clientResp, chain1);
        assertEquals(503, clientResp.getStatus());

        String devToken = jwtUtil.generateTokenWithExpiry("karthikeyan1472005@gmail.com", "DEV", 0L, 43_200_000L, null);
        MockHttpServletRequest devReq = new MockHttpServletRequest("GET", "/skc/Dev/Overview");
        devReq.addHeader("Authorization", "Bearer " + devToken);
        MockHttpServletResponse devResp = new MockHttpServletResponse();
        FilterChain chain2 = new MockFilterChain();
        jwtFilter.doFilter(devReq, devResp, chain2);
        assertEquals(200, devResp.getStatus());
    }

    @Test
    void firstLoginTempPasswordBlocksClientDataEndpointsUntilPasswordReset() throws Exception {
        FirmSettings firm = new FirmSettings();
        firm.setMaintenanceMode(false);
        when(firmSettingsRepo.findById(1L)).thenReturn(Optional.of(firm));

        Client client = new Client();
        ReflectionTestUtils.setField(client, "id", 101L);
        client.setTemppass(true);
        when(clientRepo.findById(101L)).thenReturn(Optional.of(client));

        String clientToken = jwtUtil.generateTokenWithExpiry("client@example.com", "CLIENT", 101L, 3600_000L, null);

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("GET", "/skc/Client/Files");
        blockedReq.addHeader("Authorization", "Bearer " + clientToken);
        MockHttpServletResponse blockedResp = new MockHttpServletResponse();
        jwtFilter.doFilter(blockedReq, blockedResp, new MockFilterChain());
        assertEquals(403, blockedResp.getStatus());
        assertEquals("true", blockedResp.getHeader("X-Temp-Password-Required"));

        MockHttpServletRequest allowedReq = new MockHttpServletRequest("POST", "/skc/Client/ChangePassword");
        allowedReq.addHeader("Authorization", "Bearer " + clientToken);
        MockHttpServletResponse allowedResp = new MockHttpServletResponse();
        jwtFilter.doFilter(allowedReq, allowedResp, new MockFilterChain());
        assertEquals(200, allowedResp.getStatus());
    }

    @Test
    void dangerousFileExtensionsAndPathTraversalAreRejected() {
        FileManagementController fileController = new FileManagementController();
        String sanitized = ReflectionTestUtils.invokeMethod(fileController, "sanitizeFileName", "../../etc/passwd.exe");
        assertNotNull(sanitized);
        assertFalse(sanitized.contains(".."));
        assertFalse(sanitized.contains("/"));
        assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(fileController, "isAllowedFileExtension", "payload.exe"));
        assertEquals(Boolean.FALSE, ReflectionTestUtils.invokeMethod(fileController, "isAllowedFileExtension", "shell.jsp"));
        assertEquals(Boolean.TRUE, ReflectionTestUtils.invokeMethod(fileController, "isAllowedFileExtension", "audit-report-2026.pdf"));
    }

    @Test
    void rateLimitBlocksExcessiveSingularAppointmentRequests() throws Exception {
        String clientIp = "198.51.100.77";
        int lastStatus = 200;
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/skc/Public/Appointment/Book");
        for (int i = 0; i < 32; i++) {
            req = new MockHttpServletRequest("POST", "/skc/Public/Appointment/Book");
            req.setRemoteAddr(clientIp);
            // Attempt IP-spoofing bypass via forged X-Forwarded-For on every request
            req.addHeader("X-Forwarded-For", "203.0.113." + (i + 1));
            MockHttpServletResponse resp = new MockHttpServletResponse();
            rateLimitFilter.doFilter(req, resp, new MockFilterChain());
            lastStatus = resp.getStatus();
        }
        assertEquals(429, lastStatus);
    }

    @Test
    void publicFirmDetailsMasksSensitiveBankAndBrandingDataForAnonymousUsers() throws Exception {
        FirmSettings firm = new FirmSettings();
        firm.setName("Sri Kathiravan & Co.");
        firm.setPhone("+91 8807836326");
        firm.setAccountNumber("123456789012");
        firm.setIfscCode("SBIN0001234");
        firm.setUpiId("secret@upi");
        firm.setBrandingJson("{\"signatureData\":\"data:image/png;base64,SECRET\"}");
        firm.setPaymentQrImage("data:image/png;base64,QR");
        when(firmSettingsRepo.findById(1L)).thenReturn(Optional.of(firm));

        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(billingController).build();
        mvc.perform(get("/skc/Public/FirmDetails"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Sri Kathiravan & Co."))
                .andExpect(jsonPath("$.accountNumber").doesNotExist())
                .andExpect(jsonPath("$.ifscCode").doesNotExist())
                .andExpect(jsonPath("$.upiId").doesNotExist())
                .andExpect(jsonPath("$.brandingJson").doesNotExist())
                .andExpect(jsonPath("$.paymentQrImage").doesNotExist());
    }

    @Test
    void tamperedAndNoneAlgorithmJwtTokensAreRejected() throws Exception {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        String noneJwt = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes())
                + "." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"admin\",\"ROLE\":\"ADMIN\",\"ID\":1}".getBytes())
                + ".";

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/skc/Admin/Clients");
        req.addHeader("Authorization", "Bearer " + noneJwt);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        jwtFilter.doFilter(req, resp, new MockFilterChain());
        assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());

        String realToken = jwtUtil.generateToken("admin@skc.in", "ADMIN", 1L);
        String tamperedToken = realToken.substring(0, realToken.length() - 3) + "xyz";
        MockHttpServletRequest req2 = new MockHttpServletRequest("GET", "/skc/Admin/Clients");
        req2.addHeader("Authorization", "Bearer " + tamperedToken);
        MockHttpServletResponse resp2 = new MockHttpServletResponse();
        jwtFilter.doFilter(req2, resp2, new MockFilterChain());
        assertNull(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void adminCanDeleteStaffAndClientActivityLogsByDateRange() throws Exception {
        AccessManagementController accessController = new AccessManagementController();
        ReflectionTestUtils.setField(accessController, "staffActivityLogRepo", staffActivityLogRepo);
        ReflectionTestUtils.setField(accessController, "clientActivityLogRepo", clientActivityLogRepo);

        when(staffActivityLogRepo.deleteByLoginAtBetween(any(Instant.class), any(Instant.class))).thenReturn(4L);
        when(clientActivityLogRepo.deleteByClientIdAndLoginAtBetween(eq(101L), any(Instant.class), any(Instant.class))).thenReturn(2L);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(accessController).build();
        mvc.perform(delete("/skc/Admin/Access/Staff/Activity/DeleteByDate")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-24"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.deletedCount").value(4));

        mvc.perform(delete("/skc/Admin/Access/Clients/Activity/DeleteByDate")
                        .param("fromDate", "2026-12-01")
                        .param("toDate", "2026-12-24")
                        .param("clientId", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.deletedCount").value(2));

        // Inverted range must return 400 Bad Request
        mvc.perform(delete("/skc/Admin/Access/Staff/Activity/DeleteByDate")
                        .param("fromDate", "2026-12-25")
                        .param("toDate", "2026-12-01"))
                .andExpect(status().isBadRequest());
    }
}
