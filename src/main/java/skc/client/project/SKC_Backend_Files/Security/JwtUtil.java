package skc.client.project.SKC_Backend_Files.Security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import java.security.Key;
import java.util.Date;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

@Component
public class JwtUtil {

	@Value("${JWT_SECRET:${jwt.secret:${jwt.secretKey}}}")
	private String secret;

	private Key key;
	private JwtParser jwtParser;

	@jakarta.annotation.PostConstruct
	public void init() {
		if (secret == null || secret.trim().isEmpty()) {
			throw new IllegalStateException(
				"JWT Secret is not configured. Please set the JWT_SECRET environment variable or jwt.secret in your application.properties."
			);
		}
		this.key = Keys.hmacShaKeyFor(secret.getBytes());
		this.jwtParser = Jwts.parserBuilder().setSigningKey(this.key).build();
	}


	// Token expiration duration: 60 Days (60 * 24 * 60 * 60 * 1000 ms) for Admin/Staff
	public static final long EXPIRATION_TIME_MS = 60L * 24L * 60L * 60L * 1000L;

	// Client token expiration duration: strictly 1 Hour (60 * 60 * 1000 ms)
	public static final long CLIENT_EXPIRATION_TIME_MS = 60L * 60L * 1000L;

	public String generateToken(String username, String role, Long id) {
		long ttl = "CLIENT".equalsIgnoreCase(role) ? CLIENT_EXPIRATION_TIME_MS : EXPIRATION_TIME_MS;
		return generateTokenWithExpiry(username, role, id, ttl, null);
	}

	public String generateTokenWithExpiry(String username, String role, Long id, long expirationMs, String sessionKey) {
		JwtBuilder builder = Jwts.builder()
				.setSubject(username)
				.claim("ROLE", role)
				.claim("ID", id)
				.setIssuedAt(new Date())
				.setExpiration(new Date(System.currentTimeMillis() + expirationMs));
		if (sessionKey != null && !sessionKey.isBlank()) {
			builder.claim("SESSION_KEY", sessionKey);
		}
		return builder.signWith(key, SignatureAlgorithm.HS256).compact();
	}

	public Claims extractAllClaims(String token) {
		JwtParser parser = this.jwtParser != null ? this.jwtParser : Jwts.parserBuilder().setSigningKey(key).build();
		return parser.parseClaimsJws(token).getBody();
	}

	public String extractUsername(String token) {
		return extractAllClaims(token).getSubject();
	}

	public String extractRole(String token) {
		return extractAllClaims(token).get("ROLE", String.class);
	}

	public Long extractId(String token) {
		return extractAllClaims(token).get("ID", Long.class);
	}

	public String extractSessionKey(String token) {
		return extractAllClaims(token).get("SESSION_KEY", String.class);
	}

	public boolean validateToken(
			String token,
			UserDetails userDetails) {

		Claims claims = extractAllClaims(token);
		return claims.getSubject().equals(userDetails.getUsername())
				&& !claims.getExpiration().before(new Date());
	}

}
