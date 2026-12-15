package edu.campus.library;

import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

enum Destination {
    CATALOG("/catalog"), SMART_RECOMMENDATIONS("/recommendations"), LOAN_ANALYSIS("/loan-analysis"),
    DAILY_PICKS("/daily-picks"), ANNOUNCEMENTS("/announcements");

    final String path;

    Destination(String path) {
        this.path = path;
    }

    static Destination fromForm(String value) {
        try {
            return value == null ? null : valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}

final class LibraryPrincipal extends User {
    private final long id;
    private final String displayName;
    private final Role role;
    private final AccountStatus status;
    private final long version;

    LibraryPrincipal(AccountRow row) {
        super(row.loginName(), row.passwordHash(), row.status() == AccountStatus.ENABLED,
                true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + row.role())));
        this.id = row.id();
        this.displayName = row.displayName();
        this.role = row.role();
        this.status = row.status();
        this.version = row.authVersion();
    }

    AccountView account() {
        return new AccountView(id, getUsername(), displayName, role, status);
    }

    boolean stillValid(AccountRow latest) {
        return latest.status() == AccountStatus.ENABLED && latest.authVersion() == version;
    }

    long authVersion() {
        return version;
    }
}

record LoginResult(AccountView account, String nextPath) {
    static LoginResult of(LibraryPrincipal principal, Destination destination) {
        var account = principal.account();
        String fallback = switch (account.role()) {
            case STUDENT -> "/catalog";
            case LIBRARIAN -> "/librarian";
            case ADMIN -> "/admin";
        };
        return new LoginResult(account, destination == null ? fallback : destination.path);
    }
}

@Configuration
class LibrarySecurity {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService users(Accounts accounts) {
        return login -> accounts.byLogin(login).map(LibraryPrincipal::new)
                .orElseThrow(() -> new UsernameNotFoundException("Account not found."));
    }

    @Bean
    CookieCsrfTokenRepository csrfTokens(@Value("${library.auth.secure-cookies}") boolean secureCookies) {
        var tokens = new CookieCsrfTokenRepository();
        tokens.setCookieCustomizer(cookie -> {
            cookie.path("/api").httpOnly(true).sameSite("Lax");
            if (secureCookies) cookie.secure(true);
        });
        return tokens;
    }

    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain api(HttpSecurity http, ObjectMapper json, LibraryJwt jwt,
                            CookieCsrfTokenRepository csrfTokens) throws Exception {
        // Keep JWT requests stateless without re-running the sign-in strategy on every request.
        http.setSharedObject(SessionCreationPolicy.class, SessionCreationPolicy.STATELESS);
        return http.requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.requireExplicitAuthenticationStrategy(true))
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/healthz", "/api/auth/csrf", "/api/auth/options").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register", "/api/auth/logout").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/librarian/**").hasRole("LIBRARIAN")
                        .requestMatchers("/api/me/loans/**").hasRole("STUDENT")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) ->
                                problem(json, res, HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED"))
                        .accessDeniedHandler((req, res, ex) ->
                                problem(json, res, HttpStatus.FORBIDDEN,
                                        ex instanceof CsrfException ? "CSRF_INVALID" : "ACCESS_DENIED")))
                .formLogin(login -> login.loginPage("/login").loginProcessingUrl("/api/auth/login")
                        .successHandler((req, res, auth) -> {
                            var principal = (LibraryPrincipal) auth.getPrincipal();
                            jwt.issue(principal, req, res);
                            res.setContentType("application/json");
                            json.writeValue(res.getOutputStream(), LoginResult.of(principal,
                                    Destination.fromForm(req.getParameter("destination"))));
                        })
                        .failureHandler((req, res, ex) ->
                                problem(json, res, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS")))
                .logout(AbstractHttpConfigurer::disable)
                .addFilterBefore(jwt.filter(), AnonymousAuthenticationFilter.class)
                .build();
    }

    private static void problem(ObjectMapper json, HttpServletResponse response, HttpStatus status, String code)
            throws IOException {
        var body = ProblemDetail.forStatus(status);
        body.setProperty("code", code);
        response.setStatus(status.value());
        response.setContentType("application/problem+json");
        json.writeValue(response.getOutputStream(), body);
    }
}

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class LoginController {
    private final Accounts accounts;
    private final LibrarySettings settings;
    private final LibraryJwt jwt;
    private final CookieCsrfTokenRepository csrfTokens;

    LoginController(Accounts accounts, LibrarySettings settings, LibraryJwt jwt,
                    CookieCsrfTokenRepository csrfTokens) {
        this.accounts = accounts;
        this.settings = settings;
        this.jwt = jwt;
        this.csrfTokens = csrfTokens;
    }

    @GetMapping("/healthz")
    Map<String, String> service() {
        return Map.of("service", "campus-library", "status", "up");
    }

    @GetMapping("/api/auth/options")
    Map<String, Boolean> options() {
        return Map.of("registrationEnabled", settings.registrationEnabled());
    }

    @GetMapping("/api/auth/csrf")
    CsrfToken csrf(CsrfToken token) {
        return token;
    }

    @GetMapping("/api/auth/me")
    AccountView me(@AuthenticationPrincipal LibraryPrincipal principal) {
        return principal.account();
    }

    @PutMapping("/api/auth/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal LibraryPrincipal principal, @Valid @RequestBody PasswordChange input,
                        HttpServletRequest request, HttpServletResponse response) {
        accounts.changePassword(principal, input);
        clearCookies(request, response);
    }

    @PostMapping("/api/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@RequestAttribute(name = LibraryJwt.REQUEST_TOKEN, required = false) Jwt token,
                HttpServletRequest request, HttpServletResponse response) {
        if (token != null) jwt.revoke(token);
        clearCookies(request, response);
    }

    @PostMapping("/api/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    LoginResult register(@AuthenticationPrincipal LibraryPrincipal current, @Valid @RequestBody Signup request,
                         HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        if (current != null) {
            throw ApiFailure.conflict("ALREADY_AUTHENTICATED", "Sign out before creating a student account.");
        }
        var principal = new LibraryPrincipal(accounts.register(request));
        principal.eraseCredentials();
        csrfTokens.saveToken(null, servletRequest, servletResponse);
        jwt.issue(principal, servletRequest, servletResponse);
        return LoginResult.of(principal, request.destination());
    }

    private void clearCookies(HttpServletRequest request, HttpServletResponse response) {
        jwt.clear(request, response);
        csrfTokens.saveToken(null, request, response);
    }
}
