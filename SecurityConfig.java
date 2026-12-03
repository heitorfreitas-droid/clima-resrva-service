package br.edu.ucsal.clima.reservas;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Valida o JWT emitido pelo módulo de identidade (mesma chave JWT_SECRET dos demais serviços).
 * Os perfis são lidos das claims "perfis" ou "roles", no mesmo formato usado pelo serviço de Solicitações.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecretKey jwtKey(@Value("${app.security.jwt.secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalArgumentException("JWT_SECRET deve ter pelo menos 32 bytes");
        return Keys.hmacShaKeyFor(bytes);
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, SecretKey key) throws Exception {
        return http
            .csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .addFilterBefore(new JwtFilter(key), UsernamePasswordAuthenticationFilter.class)
            .build();
    }

    static class JwtFilter extends OncePerRequestFilter {
        private final SecretKey key;

        JwtFilter(SecretKey key) {
            this.key = key;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            String header = req.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith("Bearer ")) {
                try {
                    // parseSignedClaims já rejeita assinatura inválida e token expirado.
                    Claims claims = Jwts.parser().verifyWith(key).build()
                        .parseSignedClaims(header.substring(7)).getPayload();
                    if (claims.getSubject() != null && !claims.getSubject().isBlank()) {
                        SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(claims.getSubject(), null, perfis(claims)));
                    }
                } catch (JwtException | IllegalArgumentException invalido) {
                    SecurityContextHolder.clearContext();
                }
            }
            chain.doFilter(req, res);
        }

        private static List<SimpleGrantedAuthority> perfis(Claims claims) {
            List<SimpleGrantedAuthority> roles = new ArrayList<>();
            roles.add(new SimpleGrantedAuthority("ROLE_AUTHENTICATED"));
            Object raw = claims.get("perfis");
            if (raw == null) raw = claims.get("roles");
            if (raw instanceof Collection<?> valores) {
                for (Object valor : valores) {
                    String perfil = String.valueOf(valor).trim().toUpperCase(Locale.ROOT);
                    roles.add(new SimpleGrantedAuthority(perfil.startsWith("ROLE_") ? perfil : "ROLE_" + perfil));
                }
            }
            return roles;
        }
    }
}
