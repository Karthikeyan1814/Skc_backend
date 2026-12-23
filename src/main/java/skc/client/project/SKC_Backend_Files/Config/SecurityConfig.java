package skc.client.project.SKC_Backend_Files.Config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

import skc.client.project.SKC_Backend_Files.Security.JwtFilter;
import skc.client.project.SKC_Backend_Files.Security.RateLimitFilter;

@Configuration
public class SecurityConfig {

    @Autowired
    private JwtFilter jwtfilter;

    @Autowired
    private RateLimitFilter rateLimitFilter;

    @Bean
    SecurityFilterChain securityfilterchain(HttpSecurity http) throws Exception {

        return http
                .cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        .frameOptions(frame -> frame.sameOrigin())
                        .contentTypeOptions(Customizer.withDefaults())
                        .referrerPolicy(rp -> rp.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; frame-ancestors 'self'"))
                )
                .authorizeHttpRequests(auth -> {

                    // Strictly limited public endpoints
                    auth.requestMatchers(
                            "/error",
                            "/robots.txt",
                            "/skc/SignIn/**",
                            "/skc/Public/**",
                            "/Public/**"
                    ).permitAll();

                    // CORS preflight
                    auth.requestMatchers(HttpMethod.OPTIONS, "/**").permitAll();

                    // Developer Control Console routes (Strictly DEV role only)
                    auth.requestMatchers("/skc/Dev/**").hasRole("DEV");

                    // Client registration: Admin & Staff only (no public self-registration)
                    auth.requestMatchers("/skc/register/Client").hasAnyRole("ADMIN", "STAFF");
                    // Admin/Staff registration endpoints: strictly Admin only
                    auth.requestMatchers("/skc/register/**").hasRole("ADMIN");

                    // Membership request submission requires authenticated Client or Admin
                    auth.requestMatchers("/skc/Membership/Request", "/Membership/Request").hasAnyRole("ADMIN", "CLIENT");
                    auth.requestMatchers("/skc/Membership/**", "/Membership/**").hasRole("ADMIN");

                    // Admin & Staff shared client directory and form fields
                    auth.requestMatchers("/skc/Admin/Clients").hasAnyRole("ADMIN", "STAFF");
                    auth.requestMatchers("/skc/Admin/ClientForm/**").hasAnyRole("ADMIN", "STAFF");

                    // Explicitly safeguard Delete Client endpoint - Strictly Admin only
                    auth.requestMatchers("/skc/Admin/Client/Delete/**", "/skc/Client/Delete/**").hasRole("ADMIN");

                    // Admin-only routes
                    auth.requestMatchers("/skc/Admin/**").hasRole("ADMIN");

                    // Staff routes (admin can also access)
                    auth.requestMatchers("/skc/Staff/**").hasAnyRole("ADMIN", "STAFF");

                    // Client billing routes (Strictly Admin and Client only - Staff completely excluded)
                    auth.requestMatchers("/skc/Client/Billing/**").hasAnyRole("ADMIN", "CLIENT");

                    // Client routes
                    auth.requestMatchers("/skc/Client/**").hasAnyRole("ADMIN", "STAFF", "CLIENT");

                    // Everything else requires authentication
                    auth.anyRequest().authenticated();
                })
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtfilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    PasswordEncoder passwordencoder() {
        return new BCryptPasswordEncoder();
    }
}