package dev.biribiri.elysium.auth.internal;

import dev.biribiri.elysium.actor.ActiveAccounts;
import dev.biribiri.elysium.actor.ActorService;
import dev.biribiri.elysium.actor.InstanceProperties;
import dev.biribiri.elysium.auth.Permission;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.authentication.ClientSecretAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationConsentAuthenticationToken;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.RequestMatcherDelegatingAccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.preauth.AbstractPreAuthenticatedProcessingFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.PreFlightRequestHandler;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.NoHandlerFoundException;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static org.springframework.security.config.Customizer.withDefaults;
import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/**
 * Decides which requests need someone to be logged in, and how they log in. Each part of the server has its own filter
 * chain, and anything that no chain allows is denied.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
class SecurityConfig {

    static final String AUTHORIZE_PATH = "/oauth/authorize";
    static final String TOKEN_PATH = "/oauth/token";
    static final String REVOKE_PATH = "/oauth/revoke";
    static final String CONSENT_PATH = "/oauth/consent";
    static final String AUTHORIZED_APPS_PATH = "/oauth/authorized_applications";
    static final String REVOKE_AUTHORIZED_APP_PATH = AUTHORIZED_APPS_PATH + "/{id}/revoke";
    static final String LOGIN_PATH = "/login";
    static final String SIGNUP_PATH = "/signup";
    static final String SIGNUP_VERIFY_PATH = SIGNUP_PATH + "/verify";
    static final String PASSWORD_RESET_PATH = "/password-reset";
    static final String PASSWORD_RESET_VERIFY_PATH = PASSWORD_RESET_PATH + "/verify";

    /**
     * Pleroma's endpoint for asking for a password reset email, which pleroma-fe calls with no CSRF token.
     */
    static final String PASSWORD_RESET_REQUEST_PATH = "/auth/password";
    static final String DELETE_ACCOUNT_PATH = "/settings/delete-account";
    static final String SETTINGS_PATH = "/settings";
    static final String CHANGE_PASSWORD_PATH = SETTINGS_PATH + "/password";
    static final String ALIASES_PATH = SETTINGS_PATH + "/aliases";
    static final String ALIASES_REMOVE_PATH = ALIASES_PATH + "/remove";
    static final String MOVE_PATH = SETTINGS_PATH + "/move";
    static final String MOVE_CANCEL_PATH = MOVE_PATH + "/cancel";
    /** Served by {@code content}, which owns the statuses it deletes. */
    static final String POST_CLEANUP_PATH = SETTINGS_PATH + "/post-cleanup";
    /** Served by {@code graph}, which owns the follows, blocks, and mutes these import and export. */
    static final String IMPORTS_PATH = SETTINGS_PATH + "/imports";
    static final String EXPORTS_PATH = SETTINGS_PATH + "/exports/*";
    /** Served by {@code backup}. */
    static final String BACKUPS_PATH = SETTINGS_PATH + "/backups";
    static final String BACKUP_DOWNLOAD_PATH = BACKUPS_PATH + "/*";
    static final String WARNINGS_PATH = SETTINGS_PATH + "/warnings";
    static final String WARNING_PATH = WARNINGS_PATH + "/{id}";
    static final String WARNING_APPEAL_PATH = WARNING_PATH + "/appeal";
    /** Where Mastodon's web client links the notification of a warning. */
    static final String STRIKES_PATH = "/disputes/strikes";
    static final String STRIKE_PATH = STRIKES_PATH + "/{id}";
    /** The emailed link to a warning, which needs no login, since the account may not be able to. */
    static final String WARNING_LINK_PATH = "/appeal";
    static final String TWO_FACTOR_LOGIN_PATH = LOGIN_PATH + "/two-factor";
    static final String TWO_FACTOR_SETTINGS_PATH = SETTINGS_PATH + "/two-factor";
    static final String TWO_FACTOR_SETUP_PATH = TWO_FACTOR_SETTINGS_PATH + "/setup";
    static final String TWO_FACTOR_CONFIRM_PATH = TWO_FACTOR_SETTINGS_PATH + "/confirm";
    static final String TWO_FACTOR_DISABLE_PATH = TWO_FACTOR_SETTINGS_PATH + "/disable";
    static final String RECOVERY_CODES_PATH = TWO_FACTOR_SETTINGS_PATH + "/recovery-codes";
    static final String FOLLOW_PATH = "/follow";
    static final String UNFOLLOW_PATH = "/unfollow";
    static final String REMOTE_FOLLOW_PATH = "/users/*/remote-follow";
    static final String AUTHORIZE_INTERACTION_PATH = "/authorize_interaction";

    static final String METADATA_PATH = "/.well-known/oauth-authorization-server";
    static final String APP_REGISTRATION_PATH = "/api/v1/apps";

    /**
     * Takes the token of a sign-up that's waiting for its address to be confirmed, which the API otherwise refuses, so it
     * reads its token itself, in {@link SignUpsFromApps}.
     */
    static final String EMAIL_CONFIRMATIONS_PATH = "/api/v1/emails/confirmations";

    /**
     * Pages for admins, which all go under this path so that they're covered by one rule.
     */
    private static final String ADMIN_PATHS = "/admin/**";

    /**
     * The job UI's own API, which it calls from the browser. See {@link #sameOriginJobApiRequests}.
     */
    private static final String JOB_API_PATHS = "/admin/db-scheduler-api/**";

    private static final String[] PUBLIC_PATHS = {
            "/", "/.well-known/webfinger", "/.well-known/nodeinfo", "/nodeinfo/2.0", "/nodeinfo/2.1",
            "/nodeinfo/2.0.json", "/nodeinfo/2.1.json", "/users/*",
            "/users/*/with_replies", "/users/*/media", "/users/*/followers", "/users/*/following", "/tags/*", "/directory",
            "/search", "/users/*/outbox", "/users/*/collections/featured", "/users/*/collections/tags",
            "/users/*/statuses/*", "/users/*/statuses/*/likes", "/users/*/statuses/*/shares",
            "/users/*/statuses/*/context",
            "/users/*/quote_authorizations/*", "/emojis/*", "/actor", "/actor/outbox", "/actuator/health", "/actuator/health/**",
            "/images/*", "/css/*", "/js/*", "/media/*", "/media_proxy/**", "/api-docs/**", "/api-docs.yaml"
    };

    /**
     * API endpoints that can be read without a token. A token is still checked if the request includes one. An account is
     * matched by an ID's characters, so that paths such as {@code verify_credentials} still need a token.
     */
    private static final String[] PUBLIC_API_PATHS = {
            "/api/v1/instance", "/api/v1/instance/peers", "/api/v1/instance/rules", "/api/v1/instance/activity",
            "/api/v1/instance/extended_description", "/api/v1/instance/domain_blocks",
            "/api/v1/instance/translation_languages",
            "/api/v2/instance",
            "/api/pleroma/frontend_configurations",
            "/api/v1/statuses", "/api/v1/statuses/*", "/api/v1/statuses/*/context",
            "/api/v1/statuses/*/history", "/api/v1/statuses/*/favourited_by", "/api/v1/statuses/*/reblogged_by",
            "/api/v1/polls/*", "/api/v1/custom_emojis", "/api/v1/pleroma/emoji", "/api/pleroma/emoji",
            "/api/pleroma/emoji.json",
            "/api/v1/pleroma/statuses/*/reactions", "/api/v1/pleroma/statuses/*/reactions/*",
            "/api/v1/accounts/*/statuses",
            "/api/v1/timelines/public", "/api/v1/timelines/bubble", "/api/v1/timelines/tag/*",
            "/api/v1/timelines/link", "/api/v1/tags/*",
            "/api/v1/accounts", "/api/v1/accounts/{id:[0-9a-fA-F-]+}", "/api/v1/accounts/{id:[0-9a-fA-F-]+}/followers",
            "/api/v1/accounts/{id:[0-9a-fA-F-]+}/following", "/api/v1/accounts/{id:[0-9a-fA-F-]+}/featured_tags",
            "/api/v1/accounts/{id:[0-9a-fA-F-]+}/endorsements",
            "/api/v1/accounts/lookup", "/api/v1/accounts/search",
            "/api/v2/search", "/api/v1/directory",
            "/api/v1/trends/tags", "/api/v1/trends/statuses", "/api/v1/trends/links",
            // The WebSocket decides what each subscription needs, and the other streams need what their timelines do.
            "/api/v1/streaming", "/api/v1/streaming/health", "/api/v1/streaming/public", "/api/v1/streaming/public/*",
            "/api/v1/streaming/hashtag", "/api/v1/streaming/hashtag/local"
    };

    /**
     * Metadata Spring always publishes, but which describes things this server doesn't offer.
     */
    private static final Set<String> UNSUPPORTED_METADATA = Set.of(
            "jwks_uri",
            "introspection_endpoint",
            "introspection_endpoint_auth_methods_supported",
            "tls_client_certificate_bound_access_tokens",
            "dpop_signing_alg_values_supported");

    /**
     * Checks passwords for the login form. It's declared so that accounts with two-factor login stop after their password, with
     * {@link TwoFactorRequiredException}. Being the only provider bean, it replaces the one Spring Boot would make, so there's no
     * other provider that could log someone in with only a password.
     */
    @Bean
    DaoAuthenticationProvider passwordLogins(
            LocalAccounts accounts, PasswordEncoder passwordEncoder, TwoFactorAccounts twoFactor) {
        var provider = new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(passwordEncoder);
        // Replaces the default checks, which would say an account is disabled before its password is checked, to anyone who
        // guesses its username. Accounts here are never locked or expired.
        provider.setPreAuthenticationChecks(user -> {
        });
        // Replaces the default check, which is only that the password hasn't expired, and passwords here never do.
        provider.setPostAuthenticationChecks(user -> {
            if (!user.isEnabled()) {
                throw new DisabledException("Your login is currently disabled");
            }
            // A logged in user's name is their actor ID: see LocalAccounts.loadUserByUsername.
            var actorId = UUID.fromString(user.getUsername());
            if (twoFactor.isEnabled(actorId)) {
                throw new TwoFactorRequiredException(actorId);
            }
        });
        return provider;
    }

    /**
     * Handles the management server's own port, which only exists when an admin gives it one, and which they're told to
     * keep private. Nothing on it logs in, so scrapers need no credentials. Only health and metrics are allowed, so that
     * exposing another endpoint, such as {@code env}, doesn't publish it to whoever can reach the port.
     */
    @Bean
    @Order(0)
    SecurityFilterChain managementPortChain(HttpSecurity http, ManagementPort managementPort) {
        return http
                .securityMatcher(managementPort)
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/prometheus")
                        .permitAll()
                        .anyRequest().denyAll())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(new Http403ForbiddenEntryPoint()))
                .build();
    }

    /**
     * Handles the OAuth endpoints. This names them explicitly rather than using the configurer's own matcher, because
     * that would also expose the token introspection endpoint. That endpoint can't be turned off and doesn't check
     * which client owns a token, so here it falls through to the default chain and is denied.
     */
    @Bean
    @Order(1)
    SecurityFilterChain authorizationServerChain(
            HttpSecurity http,
            InstanceProperties instance,
            OAuthResponses responses,
            PermissionAccess permissionAccess,
            ActorService actors,
            LocalAccounts accounts,
            ActiveAccounts activeAccounts,
            JsonMapper json) {
        // Only the link an app sends someone to is a page to return to. A consent sent after the session expired has its
        // parameters in the body, so returning to its URL would only show an error, and a client's call isn't a page.
        var requestCache = new SavedPageCookie(new BrowserCookies(instance));
        requestCache.setRequestMatcher(pathPattern(HttpMethod.GET, AUTHORIZE_PATH));
        return http
                .securityMatcher(authorizationServerRequests())
                .addFilterAfter(new ActiveAccountFilter(actors, accounts, activeAccounts), SecurityContextHolderFilter.class)
                .addFilterBefore(new JsonTokenRequestFilter(json, responses), AbstractPreAuthenticatedProcessingFilter.class)
                // Spring adds the authorization endpoint at the same position when the chain is built, so this runs before it.
                .addFilterBefore(new ForceLoginFilter(), AbstractPreAuthenticatedProcessingFilter.class)
                .cors(cors -> cors.configurationSource(clientCors()))
                // The consent form is shown by the default chain and sent here, so both need the same tokens.
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokens(instance)))
                .requestCache(cache -> cache.requestCache(requestCache))
                .oauth2AuthorizationServer(server -> configure(server, instance, responses, permissionAccess))
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(
                        new ClientOrLoginEntryPoint(new LoginUrlAuthenticationEntryPoint(LOGIN_PATH), responses)))
                .build();
    }

    /**
     * Handles the client API, which authenticates every request with a bearer token and keeps no session.
     */
    @Bean
    @Order(2)
    SecurityFilterChain apiChain(
            HttpSecurity http,
            OpaqueTokenIntrospector introspector,
            OAuthResponses responses,
            AnonymousApiLimit anonymousLimit,
            ObjectProvider<HandlerMapping> handlerMappings) {
        // No security filter serves anything under /api, so every path that exists has a controller.
        var unmapped = new UnmappedRequests(handlerMappings, _ -> false);
        var emailConfirmations = pathPattern(HttpMethod.POST, EMAIL_CONFIRMATIONS_PATH);
        var tokens = new StreamingTokenResolver();
        return http
                .securityMatcher("/api/**")
                .addFilterBefore(new AnonymousApiLimitFilter(anonymousLimit, responses), AuthorizationFilter.class)
                .cors(cors -> cors.configurationSource(clientCors()))
                // There's no session to protect, and app registration is called with no credentials at all.
                .csrf(AbstractHttpConfigurer::disable)
                // Browsers also send the website's cookie when a frontend shares its domain. Spring Security would give that
                // session a new ID for every token, and ActiveAccountFilter ends a login whose ID has changed.
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                        .sessionFixation(fixation -> fixation.none()))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.POST, APP_REGISTRATION_PATH).permitAll()
                        .requestMatchers(emailConfirmations).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_API_PATHS).permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_API_PATHS).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(server -> server
                        .opaqueToken(token -> token.introspector(introspector))
                        .bearerTokenResolver(request -> emailConfirmations.matches(request) ? null : tokens.resolve(request))
                        .authenticationEntryPoint((request, response, failure) -> {
                            var unusable = unusableLogin(failure);
                            if (unmapped.matches(request)) {
                                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                            } else if (unusable != null) {
                                responses.unusableLogin(response, Objects.requireNonNull(unusable.getMessage()));
                            } else {
                                responses.invalidToken(response);
                            }
                        })
                        .accessDeniedHandler((request, response, _) -> {
                            if (unmapped.matches(request)) {
                                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                            } else {
                                responses.insufficientScope(response);
                            }
                        }))
                .build();
    }

    /**
     * Spring wraps what the introspector throws in its own exception, so the reason has to be found among the causes.
     */
    private static @Nullable UnusableLoginTokenException unusableLogin(Throwable failure) {
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnusableLoginTokenException unusable) {
                return unusable;
            }
        }
        return null;
    }

    /**
     * Handles deliveries from other servers, which the {@code federation} module checks the signatures of. They're never
     * logged in, so there's no session to create, or for CSRF to protect.
     */
    @Bean
    @Order(3)
    SecurityFilterChain inboxChain(HttpSecurity http) {
        return http
                .securityMatcher(new OrRequestMatcher(
                        pathPattern(HttpMethod.POST, "/inbox"),
                        pathPattern(HttpMethod.POST, "/actor/inbox"),
                        pathPattern(HttpMethod.POST, "/users/*/inbox")))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .build();
    }

    /**
     * Handles everything else: public documents, and the HTML login, sign-up and consent pages. Anything not listed
     * here is denied. Allowing any authenticated user instead would let anyone who signs up read internal endpoints.
     */
    @Bean
    @Order(4)
    SecurityFilterChain defaultChain(
            HttpSecurity http,
            AuthRateLimits limits,
            PermissionAccess permissionAccess,
            InstanceProperties instance,
            ActorService actors,
            LocalAccounts accounts,
            ActiveAccounts activeAccounts,
            TwoFactorAccounts twoFactor,
            ObjectProvider<HandlerMapping> handlerMappings,
            PreFlightRequestHandler mvcPreFlights) {
        var unmapped = new UnmappedRequests(handlerMappings, new OrRequestMatcher(
                pathPattern(HttpMethod.POST, LOGIN_PATH),
                pathPattern(HttpMethod.POST, "/logout"),
                pathPattern(HttpMethod.POST, TWO_FACTOR_LOGIN_PATH)));
        var pagesNeedingLogin = new OrRequestMatcher(
                adminPageRequests(),
                pathPattern(HttpMethod.GET, DELETE_ACCOUNT_PATH),
                pathPattern(HttpMethod.GET, SETTINGS_PATH),
                pathPattern(HttpMethod.GET, CHANGE_PASSWORD_PATH),
                pathPattern(HttpMethod.GET, ALIASES_PATH),
                pathPattern(HttpMethod.GET, MOVE_PATH),
                pathPattern(HttpMethod.GET, POST_CLEANUP_PATH),
                pathPattern(HttpMethod.GET, IMPORTS_PATH),
                pathPattern(HttpMethod.GET, EXPORTS_PATH),
                pathPattern(HttpMethod.GET, BACKUPS_PATH),
                pathPattern(HttpMethod.GET, BACKUP_DOWNLOAD_PATH),
                pathPattern(HttpMethod.GET, WARNINGS_PATH),
                pathPattern(HttpMethod.GET, WARNING_PATH),
                pathPattern(HttpMethod.GET, STRIKES_PATH),
                pathPattern(HttpMethod.GET, STRIKE_PATH),
                pathPattern(HttpMethod.GET, TWO_FACTOR_SETTINGS_PATH),
                pathPattern(HttpMethod.GET, AUTHORIZED_APPS_PATH),
                // Where other servers' remote follow sends a user, who comes back here after logging in.
                pathPattern(HttpMethod.GET, AUTHORIZE_INTERACTION_PATH));

        // Reads the request saved by the authorization server chain, but never replaces it, so a request denied here
        // can't lose a pending authorization. It only saves a page if nothing is waiting, so that logging in can return to
        // that page.
        var requestCache = new SavedPageCookie(new BrowserCookies(instance));
        requestCache.setRequestMatcher(
                request -> pagesNeedingLogin.matches(request) && requestCache.getRequest(request, null) == null);

        var redirects = new DefaultRedirectStrategy();

        // Setting a success handler replaces Spring's default one, which is also what it would give this request cache.
        var savedRequests = new SavedRequestAwareAuthenticationSuccessHandler();
        savedRequests.setRequestCache(requestCache);
        // Both for the login form, and for a code after it.
        AuthenticationSuccessHandler loginSuccess = (request, response, authentication) -> {
            limits.loginSucceeded(request);
            LoginGenerationFilter.loggedIn(request);
            savedRequests.onAuthenticationSuccess(request, response, authentication);
        };

        return http
                .addFilterAfter(new ActiveAccountFilter(actors, accounts, activeAccounts), SecurityContextHolderFilter.class)
                // Runs after the CSRF filter, so requests without a valid token don't use up anyone's attempts.
                .addFilterBefore(new LoginRateLimitFilter(limits), UsernamePasswordAuthenticationFilter.class)
                // After the rate limit, as filters at the same position run in the order they're added.
                .addFilterBefore(new LoginGenerationFilter(accounts), UsernamePasswordAuthenticationFilter.class)
                // Applies Spring MVC's CORS settings, including to preflight requests: @CrossOrigin on controllers, and
                // the mappings in WebMvcConfigurer classes. Spring MVC throws for a preflight request to a path it has no
                // handler for, such as the authorization endpoint, which a filter serves, and that would be an error.
                // Answering it without CORS headers refuses it instead, as for a handler with no CORS settings.
                .cors(cors -> cors.preFlightRequestHandler((request, response) -> {
                    try {
                        mvcPreFlights.handlePreFlight(request, response);
                    } catch (NoHandlerFoundException _) {
                        response.setStatus(HttpServletResponse.SC_OK);
                    }
                }))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokens(instance))
                        .ignoringRequestMatchers(sameOriginJobApiRequests(instance))
                        // It needs no login, and answers the same whatever it's sent, so another site gains nothing.
                        .ignoringRequestMatchers(pathPattern(HttpMethod.POST, PASSWORD_RESET_REQUEST_PATH)))
                .authorizeHttpRequests(requests -> requests
                        // Lets Spring's error handling keep its original status instead of turning it into a 403.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.HEAD, PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, SIGNUP_PATH, SIGNUP_VERIFY_PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, SIGNUP_PATH, SIGNUP_VERIFY_PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, PASSWORD_RESET_PATH, PASSWORD_RESET_VERIFY_PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, PASSWORD_RESET_PATH, PASSWORD_RESET_VERIFY_PATH,
                                PASSWORD_RESET_REQUEST_PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, WARNING_LINK_PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, WARNING_LINK_PATH).permitAll()
                        // Submitting it is handled by TwoFactorLoginFilter, before this.
                        .requestMatchers(HttpMethod.GET, TWO_FACTOR_LOGIN_PATH).permitAll()
                        .requestMatchers(HttpMethod.GET, CONSENT_PATH).authenticated()
                        // A visitor from another server is sent to their own server to follow, so needs no account here.
                        .requestMatchers(HttpMethod.POST, REMOTE_FOLLOW_PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, FOLLOW_PATH, UNFOLLOW_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, AUTHORIZE_INTERACTION_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, DELETE_ACCOUNT_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, DELETE_ACCOUNT_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, SETTINGS_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, SETTINGS_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, CHANGE_PASSWORD_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, CHANGE_PASSWORD_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, ALIASES_PATH, MOVE_PATH, POST_CLEANUP_PATH, IMPORTS_PATH,
                                EXPORTS_PATH, BACKUPS_PATH, BACKUP_DOWNLOAD_PATH, WARNINGS_PATH, WARNING_PATH, STRIKES_PATH,
                                STRIKE_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, ALIASES_PATH, ALIASES_REMOVE_PATH, MOVE_PATH, MOVE_CANCEL_PATH,
                                POST_CLEANUP_PATH, IMPORTS_PATH, BACKUPS_PATH, WARNING_APPEAL_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, TWO_FACTOR_SETTINGS_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, TWO_FACTOR_SETUP_PATH, TWO_FACTOR_CONFIRM_PATH,
                                TWO_FACTOR_DISABLE_PATH, RECOVERY_CODES_PATH).authenticated()
                        .requestMatchers(HttpMethod.GET, AUTHORIZED_APPS_PATH).authenticated()
                        .requestMatchers(HttpMethod.POST, REVOKE_AUTHORIZED_APP_PATH).authenticated()
                        // Not hasRole: see PermissionAccess.
                        .requestMatchers("/admin").access(permissionAccess.staff())
                        .requestMatchers("/admin/reports/**", "/admin/statuses/**")
                        .access(permissionAccess.require(Permission.MANAGE_REPORTS))
                        // Both also need what the accounts page does, since they show it again when they refuse something.
                        .requestMatchers("/admin/accounts/*/delete")
                        .access(permissionAccess.require(Permission.MANAGE_USERS, Permission.DELETE_USER_DATA))
                        .requestMatchers("/admin/accounts/*/role")
                        .access(permissionAccess.require(Permission.MANAGE_USERS, Permission.MANAGE_ROLES))
                        .requestMatchers("/admin/roles/**").access(permissionAccess.require(Permission.MANAGE_ROLES))
                        .requestMatchers("/admin/accounts/**", "/admin/sign-ups/**", "/admin/appeals/**")
                        .access(permissionAccess.require(Permission.MANAGE_USERS))
                        .requestMatchers("/admin/trends/**").access(permissionAccess.require(Permission.MANAGE_TAXONOMIES))
                        .requestMatchers("/admin/domain-blocks/**", "/admin/domain-allows/**", "/admin/bubble/**")
                        .access(permissionAccess.require(Permission.MANAGE_FEDERATION))
                        .requestMatchers("/admin/ip-blocks/**", "/admin/email-domain-blocks/**", "/admin/email-blocks/**")
                        .access(permissionAccess.require(Permission.MANAGE_BLOCKS))
                        .requestMatchers("/admin/invites/**").access(permissionAccess.require(Permission.MANAGE_INVITES))
                        .requestMatchers("/admin/rules/**").access(permissionAccess.require(Permission.MANAGE_RULES))
                        .requestMatchers("/admin/announcements/**")
                        .access(permissionAccess.require(Permission.MANAGE_ANNOUNCEMENTS))
                        .requestMatchers("/admin/custom-emojis/**")
                        .access(permissionAccess.require(Permission.MANAGE_CUSTOM_EMOJIS))
                        .requestMatchers("/admin/branding/**", "/admin/description", "/admin/background/**")
                        .access(permissionAccess.require(Permission.MANAGE_SETTINGS))
                        .requestMatchers("/admin/db-scheduler/**", JOB_API_PATHS)
                        .access(permissionAccess.require(Permission.VIEW_DEVOPS))
                        // So that a new page is only for admins until it's given a permission above.
                        .requestMatchers(ADMIN_PATHS).access(permissionAccess.all())
                        .anyRequest().denyAll())
                .requestCache(cache -> cache.requestCache(requestCache))
                .with(new TwoFactorLoginFilter.Configurer(actors, accounts, twoFactor, limits, loginSuccess), withDefaults())
                .formLogin(login -> login
                        .loginPage(LOGIN_PATH)
                        .successHandler(loginSuccess)
                        .failureHandler((request, response, failure) -> {
                            if (failure instanceof TwoFactorRequiredException required) {
                                // The password was right. Whether the code is counts separately.
                                limits.loginNotCounted(request);
                                // The account exists, so its generation was read.
                                TwoFactorChallenge.start(request, required.actorId(),
                                        LoginGenerationFilter.generationBeingLoggedIn(request).orElseThrow());
                                redirects.sendRedirect(request, response, TWO_FACTOR_LOGIN_PATH);
                                return;
                            }
                            // Unknown usernames are reported as bad credentials too.
                            if (failure instanceof BadCredentialsException) {
                                limits.loginFailed(request);
                            } else {
                                limits.loginNotCounted(request);
                            }
                            // Not one of Spring's failure handlers, which keep the exception in the session. It has the
                            // submitted password in it, and sessions are stored in the database.
                            redirects.sendRedirect(request, response, LOGIN_PATH
                                    + switch (failure) {
                                        case PasswordHashingBusyException _ -> "?busy";
                                        case DisabledException _ -> "?disabled";
                                        default -> "?error";
                                    });
                        })
                        .permitAll())
                // A saved page was dropped with the session before it moved to a cookie. Without this, the next person to log in
                // on a shared browser would be sent to it, such as the last person's pending authorization.
                .logout(logout -> logout.addLogoutHandler(
                        (request, response, _) -> requestCache.removeRequest(request, response)))
                // Sessions expire, so an admin who reloads a page needs a way back in. Other requests get
                // a bare 403. The job UI's API calls are among them, because they couldn't use a login page as a response.
                .exceptionHandling(exceptions -> exceptions
                        .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint(LOGIN_PATH), pagesNeedingLogin)
                        .defaultAuthenticationEntryPointFor(UnmappedRequests.notFoundEntryPoint(), unmapped)
                        .defaultAuthenticationEntryPointFor(new Http403ForbiddenEntryPoint(), _ -> true)
                        // Not defaultAccessDeniedHandlerFor, which applies its only handler to every request.
                        .accessDeniedHandler(new RequestMatcherDelegatingAccessDeniedHandler(
                                new LinkedHashMap<>(Map.of(unmapped, UnmappedRequests.notFoundHandler())),
                                new AccessDeniedHandlerImpl())))
                .build();
    }

    private static void configure(
            OAuth2AuthorizationServerConfigurer server,
            InstanceProperties instance,
            OAuthResponses responses,
            PermissionAccess permissionAccess) {
        server.authorizationEndpoint(endpoint -> endpoint
                        .authorizationRequestConverter(DefaultScopeConverters.authorizationRequest())
                        .authorizationRequestConverter(new ConsentScopeConverter(permissionAccess))
                        .consentPage(CONSENT_PATH)
                        .authorizationResponseHandler(responses::authorizationSuccess)
                        .errorResponseHandler(responses::authorizationFailure)
                        .authenticationProviders(providers -> providers.stream()
                                .filter(OAuth2AuthorizationConsentAuthenticationProvider.class::isInstance)
                                .map(OAuth2AuthorizationConsentAuthenticationProvider.class::cast)
                                .forEach(SecurityConfig::treatEmptyConsentAsDenial)))
                .tokenEndpoint(endpoint -> endpoint
                        .accessTokenRequestConverter(DefaultScopeConverters.clientCredentialsRequest())
                        .accessTokenResponseHandler(responses::accessToken))
                .tokenRevocationEndpoint(endpoint -> endpoint
                        .revocationResponseHandler(responses::revocationSuccess)
                        .errorResponseHandler(responses::revocationFailure))
                .clientAuthentication(authentication -> authentication
                        .authenticationProviders(providers -> providers.stream()
                                .filter(ClientSecretAuthenticationProvider.class::isInstance)
                                .map(ClientSecretAuthenticationProvider.class::cast)
                                .forEach(provider -> provider.setPasswordEncoder(ClientSecretEncoder.INSTANCE)))
                        .errorResponseHandler(responses::clientAuthenticationFailure))
                .authorizationServerMetadataEndpoint(endpoint -> endpoint.authorizationServerMetadataCustomizer(
                        metadata -> metadata
                                .claims(claims -> UNSUPPORTED_METADATA.forEach(claims::remove))
                                .claim("grant_types_supported", List.of(
                                        AuthorizationGrantType.AUTHORIZATION_CODE.getValue(),
                                        AuthorizationGrantType.CLIENT_CREDENTIALS.getValue()))
                                .claim("token_endpoint_auth_methods_supported", clientAuthenticationMethods())
                                .claim("revocation_endpoint_auth_methods_supported", clientAuthenticationMethods())
                                .claim("response_modes_supported", List.of("query"))
                                .claim("scopes_supported", List.copyOf(OAuthScopes.supported()))
                                .claim("app_registration_endpoint",
                                        instance.resolve(APP_REGISTRATION_PATH).toString())));
    }

    /**
     * Makes the Deny button work for a user who approved this client before. Spring only treats a consent as denied if
     * it ends up with no scopes, but it merges in the previously approved ones first, so without this it would issue a
     * code. This also removes the earlier approval, so the client has to ask again next time.
     */
    private static void treatEmptyConsentAsDenial(OAuth2AuthorizationConsentAuthenticationProvider provider) {
        provider.setAuthorizationConsentCustomizer(context -> {
            OAuth2AuthorizationConsentAuthenticationToken consent = context.getAuthentication();
            if (consent.getScopes().isEmpty()) {
                context.getAuthorizationConsent().authorities(Set::clear);
            }
        });
    }

    private static List<String> clientAuthenticationMethods() {
        return List.of(
                ClientAuthenticationMethod.CLIENT_SECRET_BASIC.getValue(),
                ClientAuthenticationMethod.CLIENT_SECRET_POST.getValue());
    }

    /**
     * Keeps CSRF tokens in a cookie rather than the session, so that showing the login or sign-up form doesn't store a session.
     * Scripts can't read it, since pages get the token in the form itself.
     */
    private static CsrfTokenRepository csrfTokens(InstanceProperties instance) {
        var cookies = new BrowserCookies(instance);
        var tokens = new CookieCsrfTokenRepository();
        tokens.setCookieName(cookies.name("XSRF-TOKEN"));
        tokens.setCookieCustomizer(cookies::customize);
        return tokens;
    }

    /**
     * Preflight requests are included for the endpoints browser-based clients call, because the endpoints themselves
     * only match POST or GET.
     */
    private static RequestMatcher authorizationServerRequests() {
        return new OrRequestMatcher(
                pathPattern(HttpMethod.GET, AUTHORIZE_PATH),
                pathPattern(HttpMethod.POST, AUTHORIZE_PATH),
                pathPattern(HttpMethod.POST, TOKEN_PATH),
                pathPattern(HttpMethod.OPTIONS, TOKEN_PATH),
                pathPattern(HttpMethod.POST, REVOKE_PATH),
                pathPattern(HttpMethod.OPTIONS, REVOKE_PATH),
                pathPattern(HttpMethod.GET, METADATA_PATH),
                pathPattern(HttpMethod.OPTIONS, METADATA_PATH));
    }

    /**
     * Pages that a person opens, rather than the files they load and the API calls they make. The {@code Accept} header
     * tells these apart because a browser asks for HTML when opening a page, and not otherwise.
     */
    private static RequestMatcher adminPageRequests() {
        // The API and the files that pages load aren't pages to send someone back to.
        var notPages = new OrRequestMatcher(
                pathPattern(JOB_API_PATHS),
                pathPattern("/admin/db-scheduler/assets/**"),
                pathPattern("/admin/db-scheduler/js/**"));
        var admin = pathPattern(HttpMethod.GET, ADMIN_PATHS);
        return request -> {
            var accept = request.getHeader(HttpHeaders.ACCEPT);
            return admin.matches(request)
                    && !notPages.matches(request)
                    && accept != null
                    && accept.contains(MediaType.TEXT_HTML_VALUE);
        };
    }

    /**
     * Requests from the job UI, which can't send a CSRF token, since it's a prebuilt page that doesn't know about them.
     * Browsers always add {@code Origin} to these POST requests, and pages can't change it, so a page on another site can't
     * pass this. A request without the header isn't let through, and still needs a token. This uses the configured URL
     * and not the request's own, because a proxy or a client can change what the request says.
     */
    private static RequestMatcher sameOriginJobApiRequests(InstanceProperties instance) {
        var api = pathPattern(HttpMethod.POST, JOB_API_PATHS);
        return request -> api.matches(request) && instance.origin().equals(request.getHeader(HttpHeaders.ORIGIN));
    }

    /**
     * Allows browser-based clients to call the API from any origin, as Mastodon does. They authenticate with tokens
     * rather than cookies, so this doesn't expose logged-in sessions. The authorization endpoint isn't included.
     *
     * <p>This must not be a bean: Spring Security would then use a bean named {@code corsConfigurationSource} for every
     * chain, in place of Spring MVC's CORS settings: {@code @CrossOrigin} on the discovery controller, and the mapping
     * for actor and status URLs in the {@code federation} module.
     */
    private static CorsConfigurationSource clientCors() {
        var configuration = new CorsConfiguration();
        configuration.addAllowedOrigin(CorsConfiguration.ALL);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
        configuration.setExposedHeaders(List.of("Link", "Mastodon-Async-Refresh"));

        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        source.registerCorsConfiguration(TOKEN_PATH, configuration);
        source.registerCorsConfiguration(REVOKE_PATH, configuration);
        source.registerCorsConfiguration(METADATA_PATH, configuration);
        return source;
    }
}
