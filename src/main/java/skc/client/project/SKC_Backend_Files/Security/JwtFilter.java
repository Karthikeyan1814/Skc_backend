package skc.client.project.SKC_Backend_Files.Security;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.jsonwebtoken.Claims;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import jakarta.servlet.FilterChain;
import jakarta.servlet.GenericFilter;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import skc.client.project.SKC_Backend_Files.Repo.AdminRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientActivityLogRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Repo.FirmSettingsRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffRepo;
import skc.client.project.SKC_Backend_Files.Service.CustomeUserDetailService;
import skc.client.project.SKC_Backend_Files.entity.Admin;
import skc.client.project.SKC_Backend_Files.entity.Client;
import skc.client.project.SKC_Backend_Files.entity.ClientActivityLog;
import skc.client.project.SKC_Backend_Files.entity.FirmSettings;
import skc.client.project.SKC_Backend_Files.entity.Staff;

@Component
public class JwtFilter extends GenericFilter {

	@Autowired
	private JwtUtil jwtutil;

	@Autowired
	private CustomeUserDetailService UserServices;

	@Autowired
	private AdminRepo adminRepo;

	@Autowired
	private StaffRepo staffRepo;

	@Autowired
	private ClientRepo clientRepo;

	@Autowired
	private ClientActivityLogRepo clientActivityLogRepo;

	@Autowired
	private FirmSettingsRepo firmSettingsRepo;

	private static final long ACCOUNT_CACHE_TTL_MS = 10_000L;
	private static final long MAINTENANCE_CACHE_TTL_MS = 5_000L;
	private static volatile boolean cachedMaintenanceMode = false;
	private static volatile long cachedMaintenanceCheckedAt = 0L;

	public static void invalidateMaintenanceCache() {
		cachedMaintenanceCheckedAt = 0L;
	}

	private boolean isMaintenanceModeActive() {
		long now = System.currentTimeMillis();
		if ((now - cachedMaintenanceCheckedAt) < MAINTENANCE_CACHE_TTL_MS) {
			return cachedMaintenanceMode;
		}
		boolean active = firmSettingsRepo.findById(1L)
				.map(FirmSettings::getMaintenanceMode)
				.orElse(false);
		cachedMaintenanceMode = active;
		cachedMaintenanceCheckedAt = now;
		return active;
	}
	private static final int MAX_CACHE_ENTRIES = 10_000;
	private record AccountStatusEntry(boolean active, boolean tempPass, long checkedAt) {}
	private static final ConcurrentHashMap<String, AccountStatusEntry> ACCOUNT_STATUS_CACHE = new ConcurrentHashMap<>();

	public static void invalidateAccountCache(String role, Long id) {
		if (role != null && id != null) {
			ACCOUNT_STATUS_CACHE.remove(role.toUpperCase() + ":" + id);
		}
	}

	private AccountStatusEntry getAccountStatusCached(String role, Long id) {
		if (role == null || id == null) return new AccountStatusEntry(true, false, System.currentTimeMillis());
		String cacheKey = role.toUpperCase() + ":" + id;
		long now = System.currentTimeMillis();
		AccountStatusEntry cached = ACCOUNT_STATUS_CACHE.get(cacheKey);
		if (cached != null && (now - cached.checkedAt()) < ACCOUNT_CACHE_TTL_MS) {
			return cached;
		}

		boolean valid = true;
		boolean tempPass = false;
		if ("DEV".equalsIgnoreCase(role)) {
			valid = true;
		} else if ("ADMIN".equalsIgnoreCase(role)) {
			Admin admin = adminRepo.findById(id).orElse(null);
			valid = admin != null && admin.isActive();
		} else if ("STAFF".equalsIgnoreCase(role)) {
			Staff staff = staffRepo.findById(id).orElse(null);
			valid = staff != null && staff.isActive();
		} else if ("CLIENT".equalsIgnoreCase(role)) {
			Client client = clientRepo.findById(id).orElse(null);
			valid = client != null;
			tempPass = client != null && client.isTemppass();
		}

		if (ACCOUNT_STATUS_CACHE.size() > MAX_CACHE_ENTRIES) {
			for (Map.Entry<String, AccountStatusEntry> e : ACCOUNT_STATUS_CACHE.entrySet()) {
				if ((now - e.getValue().checkedAt()) >= ACCOUNT_CACHE_TTL_MS) {
					ACCOUNT_STATUS_CACHE.remove(e.getKey(), e.getValue());
				}
			}
		}
		AccountStatusEntry entry = new AccountStatusEntry(valid, tempPass, now);
		ACCOUNT_STATUS_CACHE.put(cacheKey, entry);
		return entry;
	}

	private boolean isAllowedDuringTempPassword(String uri) {
		if (uri == null) return false;
		return uri.contains("/Client/ChangePassword")
				|| uri.contains("/Client/Status")
				|| uri.contains("/Client/Session/");
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {

		HttpServletRequest req = (HttpServletRequest) request;
		if ("OPTIONS".equalsIgnoreCase(req.getMethod())) {
			chain.doFilter(request, response);
			return;
		}

		String authHeader = req.getHeader("Authorization");

		if (authHeader != null && authHeader.startsWith("Bearer ")) {

			try {

				String token = authHeader.substring(7);
				Claims claims = jwtutil.extractAllClaims(token);
				String username = claims.getSubject();
				String role = claims.get("ROLE", String.class);
				Long id = claims.get("ID", Long.class);
				String sessionKey = claims.get("SESSION_KEY", String.class);

				AccountStatusEntry statusEntry = getAccountStatusCached(role, id);
				boolean accountValid = statusEntry.active();

				// Verify active client session hasn't expired (1-hour limit) or been logged out
				boolean sessionExpiredOrClosed = false;
				if (accountValid && "CLIENT".equalsIgnoreCase(role) && sessionKey != null && !sessionKey.isBlank()) {
					ClientActivityLog sessionLog = clientActivityLogRepo.findBySessionKey(sessionKey).orElse(null);
					if (sessionLog != null) {
						java.time.Instant now = java.time.Instant.now();
						if (!"ACTIVE".equals(sessionLog.getStatus()) || (sessionLog.getExpiresAt() != null && now.isAfter(sessionLog.getExpiresAt()))) {
							sessionExpiredOrClosed = true;
							accountValid = false;
							if ("ACTIVE".equals(sessionLog.getStatus())) {
								sessionLog.setStatus("LOGGED_OUT");
								sessionLog.setLogoutAt(sessionLog.getExpiresAt() != null ? sessionLog.getExpiresAt() : now);
								sessionLog.setLogoutReason("SESSION_EXPIRED_1HR");
								clientActivityLogRepo.save(sessionLog);
							}
						}
					}
				}

				if (accountValid) {
					// Block non-DEV authenticated portal API requests while website is in maintenance mode
					String uri = req.getRequestURI();
					boolean isDevOrPublic = "DEV".equalsIgnoreCase(role)
							|| (uri != null && (uri.contains("/Public/") || uri.contains("/SignIn/") || uri.contains("/Dev/")));
					if (!isDevOrPublic && isMaintenanceModeActive()) {
						if (response instanceof HttpServletResponse httpResp) {
							httpResp.setHeader("X-Maintenance-Mode", "true");
							httpResp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
							httpResp.setContentType("application/json");
							httpResp.getWriter().write("{\"status\":\"MAINTENANCE\",\"maintenanceMode\":true,\"message\":\"The website is undergoing maintenance. Please check the site later.\"}");
							return;
						}
					}

					// Mandatory first-login password reset gate for Client portal
					if ("CLIENT".equalsIgnoreCase(role) && statusEntry.tempPass() && !isAllowedDuringTempPassword(uri)) {
						if (response instanceof HttpServletResponse httpResp) {
							httpResp.setHeader("X-Temp-Password-Required", "true");
							httpResp.setStatus(HttpServletResponse.SC_FORBIDDEN);
							httpResp.setContentType("application/json");
							httpResp.getWriter().write("{\"status\":\"TEMP_PASSWORD_REQUIRED\",\"message\":\"Password reset required on first login before accessing portal features.\"}");
							return;
						}
					}

					UserDetails user;
					if (role != null && id != null) {
						user = new skc.client.project.SKC_Backend_Files.Wrapper.AuthUser(id, username, "", role);
					} else {
						user = UserServices.loadUserByUsername(username);
					}

					UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
							user,
							null,
							user.getAuthorities());

					SecurityContextHolder.getContext().setAuthentication(auth);
				} else if (response instanceof HttpServletResponse httpResp) {
					if (sessionExpiredOrClosed) {
						httpResp.setHeader("X-Token-Expired", "true");
					} else {
						httpResp.setHeader("X-Session-Revoked", "true");
					}
				}

			} catch (io.jsonwebtoken.ExpiredJwtException eje) {
				if (response instanceof HttpServletResponse httpResp) {
					httpResp.setHeader("X-Token-Expired", "true");
				}
			} catch (Exception ignored) {
				// Invalid token - leave SecurityContext unauthenticated
			}

		}
		chain.doFilter(request, response);
	}
}
