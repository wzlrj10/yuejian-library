package edu.campus.library;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class LibraryJwt {
    static final String COOKIE = "LIBRARY_AUTH";
    static final String REQUEST_TOKEN = "library.auth.jwt";
    private static final String ISSUER = "campus-library";
    private static final String VERSION = "auth_version";
    private static final Duration LIFETIME = Duration.ofMinutes(30);
    private static final JwsHeader HEADER = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
    private final Accounts accounts;
    private final LibrarySql sql;
    private final Clock clock;
    private final boolean secureCookies;
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;

    LibraryJwt(Accounts accounts, LibrarySql sql, Clock clock,
               @Value("${library.auth.jwt-secret}") String secret,
               @Value("${library.auth.secure-cookies}") boolean secureCookies) {
        this.accounts = accounts;
        this.sql = sql;
        this.clock = clock;
        this.secureCookies = secureCookies;
        var key = new SecretKeySpec(signingKey(secret), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        var verifier = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var timestamp = new JwtTimestampValidator(Duration.ZERO);
        timestamp.setClock(clock);
        verifier.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamp, new JwtIssuerValidator(ISSUER)));
        this.decoder = verifier;
    }

    void issue(LibraryPrincipal principal, HttpServletRequest request, HttpServletResponse response) {
        var now = clock.instant();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(Long.toString(principal.account().id()))
                .id(UUID.randomUUID().toString()).issuedAt(now).expiresAt(now.plus(LIFETIME))
                .claim(VERSION, Long.toString(principal.authVersion())).build();
        writeCookie(request, response, encoder.encode(JwtEncoderParameters.from(HEADER, claims)).getTokenValue(), LIFETIME);
    }

    void clear(HttpServletRequest request, HttpServletResponse response) {
        writeCookie(request, response, "", Duration.ZERO);
    }

    void revoke(Jwt token) {
        var now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        sql.db.sql("DELETE FROM revoked_jwt WHERE expires_at < :now").param("now", now).update();
        try {
            sql.db.sql("INSERT INTO revoked_jwt(token_id, expires_at) VALUES (:id, :expiry)")
                    .param("id", token.getId()).param("expiry", token.getExpiresAt().atOffset(ZoneOffset.UTC)).update();
        } catch (DuplicateKeyException ignored) {
            // A concurrent logout already revoked this token.
        }
    }

    OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                if (SecurityContextHolder.getContext().getAuthentication() == null) authenticate(req);
                chain.doFilter(req, res);
            }
        };
    }

    private void authenticate(HttpServletRequest request) {
        var cookie = WebUtils.getCookie(request, COOKIE);
        if (cookie == null || cookie.getValue().isBlank()) return;
        Jwt token;
        long accountId;
        try {
            token = decoder.decode(cookie.getValue());
            accountId = Long.parseLong(token.getSubject());
        } catch (JwtException | NumberFormatException invalid) {
            return;
        }
        if (token.getId() == null || token.getExpiresAt() == null
                || !clock.instant().isBefore(token.getExpiresAt())) return;
        accounts.forToken(accountId, token.getId())
                .filter(row -> row.status() == AccountStatus.ENABLED
                        && Long.toString(row.authVersion()).equals(token.getClaimAsString(VERSION)))
                .ifPresent(row -> {
                    var principal = new LibraryPrincipal(row);
                    principal.eraseCredentials();
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                            principal, null, principal.getAuthorities()));
                    SecurityContextHolder.setContext(context);
                    request.setAttribute(REQUEST_TOKEN, token);
                });
    }

    private void writeCookie(HttpServletRequest request, HttpServletResponse response, String value, Duration age) {
        var cookie = ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookies || request.isSecure())
                .sameSite("Lax").path("/api").maxAge(age).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    private static byte[] signingKey(String value) {
        if (value.isBlank()) {
            var generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            return generated;
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(value.strip());
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("LIBRARY_JWT_SECRET must be Base64.");
        }
        if (key.length < 32) throw new IllegalArgumentException("LIBRARY_JWT_SECRET must decode to at least 32 bytes.");
        return key;
    }
}
