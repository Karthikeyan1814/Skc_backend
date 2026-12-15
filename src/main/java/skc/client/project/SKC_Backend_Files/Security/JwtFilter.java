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
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Repo.StaffRepo;
import skc.client.project.SKC_Backend_Files.Service.CustomeUserDetailService;
import skc.client.project.SKC_Backend_Files.entity.Admin;
import skc.client.project.SKC_Backend_Files.entity.Client;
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

	private static final long ACCOUNT_CACHE_TTL_MS = 10_000L;
	private static final int MAX_CACHE_ENTRIES = 10_000;
	private record AccountStatusEntry(boolean active, long checkedAt) {}
	private static final ConcurrentHashMap<String, AccountStatusEntry> ACCOUNT_STATUS_CACHE = new ConcurrentHashMap<>();

	public static void invalidateAccountCache(String role, Long id) {
		if (role != null && id != null) {
			ACCOUNT_STATUS_CACHE.remove(role.toUpperCase() + ":" + id);
		}
	}

	private boolean isAccountValidCached(String role, Long id) {
		if (role == null || id == null) return true;
		String cacheKey = role.toUpperCase() + ":" + id;
		long now = System.currentTimeMillis();
		AccountStatusEntry cached = ACCOUNT_STATUS_CACHE.get(cacheKey);
		if (cached != null && (now - cached.checkedAt()) < ACCOUNT_CACHE_TTL_MS) {
			return cached.active();
		}

		boolean valid = true;
		if ("ADMIN".equalsIgnoreCase(role)) {
			Admin admin = adminRepo.findById(id).orElse(null);
			valid = admin != null && admin.isActive();
		} else if ("STAFF".equalsIgnoreCase(role)) {
			Staff staff = staffRepo.findById(id).orElse(null);
			valid = staff != null && staff.isActive();
		} else if ("CLIENT".equalsIgnoreCase(role)) {
			Client client = clientRepo.findById(id).orElse(null);
			valid = client != null;
		}

		if (ACCOUNT_STATUS_CACHE.size() > MAX_CACHE_ENTRIES) {
			for (Map.Entry<String, AccountStatusEntry> e : ACCOUNT_STATUS_CACHE.entrySet()) {
				if ((now - e.getValue().checkedAt()) >= ACCOUNT_CACHE_TTL_MS) {
					ACCOUNT_STATUS_CACHE.remove(e.getKey(), e.getValue());
				}
			}
		}
		ACCOUNT_STATUS_CACHE.put(cacheKey, new AccountStatusEntry(valid, now));
		return valid;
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

				boolean accountValid = isAccountValidCached(role, id);

				if (accountValid) {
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
					httpResp.setHeader("X-Session-Revoked", "true");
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
