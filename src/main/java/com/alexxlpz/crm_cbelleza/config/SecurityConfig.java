package com.alexxlpz.crm_cbelleza.config;

import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.security.AppUserDetailsService;
import com.alexxlpz.crm_cbelleza.security.GoogleAuthorizationRequestResolver;
import com.alexxlpz.crm_cbelleza.security.GoogleLoginFailureHandler;
import com.alexxlpz.crm_cbelleza.security.GoogleOidcUserService;
import com.alexxlpz.crm_cbelleza.security.JdbcRememberMeTokenRepository;
import com.alexxlpz.crm_cbelleza.adminportal.AdminPortalSettings;
import com.alexxlpz.crm_cbelleza.security.LoginAttemptService;
import com.alexxlpz.crm_cbelleza.security.LoginFailureHandler;
import com.alexxlpz.crm_cbelleza.security.LoginThrottleFilter;
import com.alexxlpz.crm_cbelleza.security.PublicApiLimitFilter;
import com.alexxlpz.crm_cbelleza.security.PublicApiLimiter;
import com.alexxlpz.crm_cbelleza.security.RememberMe;
import com.alexxlpz.crm_cbelleza.security.RoleAwareAccessDeniedHandler;
import com.alexxlpz.crm_cbelleza.security.RoleBasedAuthenticationSuccessHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.RequestPath;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.rememberme.PersistentTokenBasedRememberMeServices;
import org.springframework.security.web.authentication.rememberme.PersistentTokenRepository;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ServletRequestPathUtils;

import javax.sql.DataSource;
import java.util.UUID;

/**
 * Seguridad de la aplicación:
 * <ul>
 *     <li>Formulario de login propio en /login (correo o usuario + contraseña), con freno a los intentos fallidos
 *     ({@link LoginAttemptService}).</li>
 *     <li>Acceso con Google (OpenID Connect) si están configurados GOOGLE_CLIENT_ID y GOOGLE_CLIENT_SECRET.</li>
 *     <li>/client/** solo para clientes y /worker/** solo para trabajadores con centro asignado.</li>
 *     <li>Protección CSRF activa en todos los formularios y peticiones fetch, salvo «Confirmo» y «No puedo ir» del
 *     recordatorio ({@code /cita/{token}/…}): su enlace secreto ya hace ese papel.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    private static final String[] PUBLIC_PAGES = {
            "/", "/home", "/features", "/funcionalidades", "/centers",
            "/register-center", "/alta-centro", "/contact", "/contacto",
            "/terms", "/terminos", "/cookies", "/politica-cookies", "/privacy", "/privacidad", "/encargo",
            "/login", "/register", "/error",
            // Enlaces de invitación de los correos del alta: el secreto va en la propia ruta. Publicar o rechazar un
            // centro se hace en el portal del creador (abajo), no con un enlace del correo
            "/invitation/*", "/invitation/*/renew", "/invitation/*/join",
            // «¿Olvidaste tu contraseña?» (PasswordResetController)
            "/forgot-password", "/reset-password/*",
            // Enlace de «Confirma tu correo» del registro (EmailConfirmationController): el secreto va en la ruta
            "/confirmar-correo/*",
            // «Confirmo» y «No puedo ir» del recordatorio de cita (AttendanceController): el secreto va en la ruta
            "/cita/*", "/cita/*/confirmar", "/cita/*/anular",
            // Fotos de presentación de los centros (las de un centro sin publicar solo las sirve a su equipo)
            "/centers/*/photo", "/team/*/photo",
            // Ficha pública de cada centro y sus opiniones, el enlace para Instagram y Google Maps (CenterLinkController)
            "/c/*", "/c/*/opiniones",
            // Solo existen con el perfil "dev" (DevLoginController); en producción devuelven 404.
            "/login-selector", "/select-session",
            // app.js alarga la sesión mientras se usa la página; sin sesión contesta {authenticated:false} (SessionKeepAliveController)
            "/session/keep-alive"
    };

    private static final String[] STATIC_RESOURCES = {
            "/css/**", "/js/**", "/images/**", "/icons/**", "/fonts/**", "/vendor/**", "/favicon.ico", "/robots.txt", "/sitemap.xml"
    };

    /** Firma los datos de «Recordar mi sesión»; sin REMEMBER_ME_KEY es aleatoria y los dispositivos recordados caducan al reiniciar. */
    private final String rememberMeKey;

    public SecurityConfig(@Value("${crm.security.remember-me-key:}") String rememberMeKey) {
        this.rememberMeKey = rememberMeKey.isBlank() ? UUID.randomUUID().toString() : rememberMeKey;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /** Dispositivos recordados (tabla persistent_logins, migración Vx). */
    @Bean
    public PersistentTokenRepository rememberMeTokens(DataSource dataSource) {
        return new JdbcRememberMeTokenRepository(new JdbcTemplate(dataSource));
    }

    /**
     * «Recordar mi sesión» 14 días con tokens guardados en la base de datos: no dependen de la contraseña
     * (sirven para cuentas solo de Google), se renuevan en cada uso y se borran al cerrar sesión.
     */
    @Bean
    public PersistentTokenBasedRememberMeServices rememberMeServices(AppUserDetailsService userDetailsService,
                                                                     PersistentTokenRepository rememberMeTokens) {
        var services = new PersistentTokenBasedRememberMeServices(rememberMeKey, userDetailsService, rememberMeTokens);
        services.setParameter(RememberMe.PARAMETER);
        services.setTokenValiditySeconds(RememberMe.VALIDITY_SECONDS);
        return services;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   RoleBasedAuthenticationSuccessHandler successHandler,
                                                   LoginFailureHandler failureHandler,
                                                   LoginAttemptService loginAttempts,
                                                   RoleAwareAccessDeniedHandler accessDeniedHandler,
                                                   GoogleLoginSettings google,
                                                   GoogleOidcUserService googleUserService,
                                                   GoogleLoginFailureHandler googleFailureHandler,
                                                   PersistentTokenBasedRememberMeServices rememberMeServices,
                                                   AdminPortalSettings adminPortal,
                                                   PublicApiLimiter apiLimiter,
                                                   @Value("${spring.h2.console.enabled:false}") boolean h2ConsoleEnabled,
                                                   ApplicationContext context)
            throws Exception {

        // muestra a que paginas tiene permitido el usuario entrar en base a si las url son publicas o del directorio estatico
        //o si necesitan un rol para entrar, este bloque se encarga de controlarlo
        http.authorizeHttpRequests(auth -> {
            auth.requestMatchers(STATIC_RESOURCES).permitAll();
            auth.requestMatchers(PUBLIC_PAGES).permitAll();
            auth.requestMatchers("/api/centers/**").permitAll();
            // Portal del creador: tiene su propio acceso (contraseña del .env + código al correo, AdminPortalAuth)
            if (adminPortal.enabled()) {
                auth.requestMatchers(adminPortal.path(), adminPortal.path() + "/**").permitAll();
            }
            if (h2ConsoleEnabled) {
                auth.requestMatchers("/h2-console/**").permitAll();
            }
            auth.requestMatchers("/client/**").hasRole("CLIENT");
            auth.requestMatchers("/worker/**").access(workerWithCenter());
            // Una dirección que no existe responde con la página 404 también sin sesión, en vez de mandar al login
            auth.requestMatchers(unmappedRoute(context)).permitAll();
            auth.anyRequest().authenticated();
        });

        // comprueba el post a login y comprueba los campos identifier y password para evitar que un atacante los modifique
        http.formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("identifier")
                .passwordParameter("password")
                .successHandler(successHandler)
                .failureHandler(failureHandler)
                .permitAll());
        // El freno reconoce el login igual que formLogin (mismo constructor de comparadores): así /%6Cogin, que Spring
        // Security también procesa como el login, pasa por él (las rutas con «;», «//» o «/./» las rechaza el cortafuegos)
        var loginRequest = http.getSharedObject(PathPatternRequestMatcher.Builder.class).matcher(HttpMethod.POST, "/login");
        http.addFilterBefore(new LoginThrottleFilter(loginAttempts, loginRequest), UsernamePasswordAuthenticationFilter.class);
        // Freno por IP a la API pública del buscador y del selector de hora (PublicApiLimiter): 429 en JSON
        var matchers = http.getSharedObject(PathPatternRequestMatcher.Builder.class);
        http.addFilterBefore(new PublicApiLimitFilter(apiLimiter, matchers.matcher("/api/centers/*/availability"),
                matchers.matcher("/api/centers/**")), UsernamePasswordAuthenticationFilter.class);

        // Sin credenciales de Google no se registra nada: /oauth2/** y /login/oauth2/** responden 404
        if (google.isEnabled()) {
            var registrations = new InMemoryClientRegistrationRepository(google.registration());
            http.oauth2Login(oauth -> oauth
                    .loginPage("/login")
                    .clientRegistrationRepository(registrations)
                    .authorizationEndpoint(authorization -> authorization
                            .authorizationRequestResolver(new GoogleAuthorizationRequestResolver(registrations)))
                    // Los tokens de Google no se usan después: se guardan en la sesión y desaparecen con ella
                    .authorizedClientRepository(new HttpSessionOAuth2AuthorizedClientRepository())
                    .userInfoEndpoint(userInfo -> userInfo.oidcUserService(googleUserService))
                    .successHandler(successHandler)
                    .failureHandler(googleFailureHandler));
        }

        // usa el bean que hemos configurado antes en seguridad para guardar aqui el token y guardar que se nos recordará la sesión
        http.rememberMe(remember -> remember
                .rememberMeServices(rememberMeServices)
                .key(rememberMeKey));

        // cierra la sesion y borra las cookies indicadas
        http.logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .deleteCookies("JSESSIONID", "remember-me")
                .permitAll());

        // para que si entras donde no te corresponde te avise con un mensaje y te envie a tu pagina
        http.exceptionHandling(ex -> ex.accessDeniedHandler(accessDeniedHandler));

        // «Confirmo» y «No puedo ir» del recordatorio: otra web no puede enviarlos por la clienta porque no conoce el
        // enlace secreto, que es lo que protege la clave CSRF. Sin ella, la página abierta más de una hora (la sesión
        // anónima dura 60 min) no responde «Tu sesión había caducado» a quien nunca ha iniciado sesión.
        http.csrf(csrf -> csrf.ignoringRequestMatchers("/cita/*/confirmar", "/cita/*/anular"));

        // Tras iniciar sesión se vuelve a la página protegida que se pidió (p. ej. el centro elegido),
        // sin añadir el parámetro "?continue" a la URL.
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setMatchingRequestParameterName(null);
        http.requestCache(cache -> cache.requestCache(requestCache));

        // Cabeceras de seguridad. Spring ya pone nosniff, X-Frame-Options y, cuando la petición llega por HTTPS, HSTS,
        // los permisos que le demos al navegador tyambien se guardan aqui
        http.headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(contentSecurityPolicy(h2ConsoleEnabled)))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY)));
        // quita el csrf y deja los macros para h2-console
        if (h2ConsoleEnabled) {
            http.csrf(csrf -> csrf.ignoringRequestMatchers("/h2-console/**"));
            http.headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin));
        }
        // reconstruye http para que se tenga en cuenta este flujo en cada peticion
        return http.build();
    }

    /**
     * El buscador usa la ubicación para ordenar por distancia y el inventario la cámara para escanear el código de
     * barras de un producto (solo esta web, nunca un marco de otra); micrófono y pagos no se usan nunca.
     */
    static final String PERMISSIONS_POLICY = "geolocation=(self), camera=(self), microphone=(), payment=(), usb=()";

    /**
     * Qué puede cargar una página: todo desde la propia web salvo las teselas y la búsqueda de direcciones de
     * OpenStreetMap. Los scripts, solo los .js de la propia web: las plantillas no llevan {@code <script>} en línea ni
     * atributos {@code on...=} (los datos que necesita una página van en un bloque JSON, que no se ejecuta, o en
     * atributos {@code data-}), así que un HTML inyectado no puede ejecutar nada. Lo comprueba InlineScriptsTests.
     * Un script de otro dominio, un {@code <object>}, un {@code <base>} o enmarcar la web en otra también quedan
     * bloqueados.
     * Los estilos, solo de los .css: las plantillas no llevan {@code style=""} ni {@code <style>} (lo que depende de
     * los datos va con clases como pct-N), así que un HTML inyectado no puede cambiar el aspecto de la página.
     * Lo que el JS pone con {@code element.style} (agenda, hojas, Leaflet) no lo frena la CSP.
     * {@code form-action} admite Google porque «Conectar Google Calendar» es un formulario que redirige allí.
     */
    static String contentSecurityPolicy(boolean h2ConsoleEnabled) {
        return String.join("; ",
                "default-src 'self'",
                // La consola H2 (solo con el perfil dev) sí usa scripts en línea
                "script-src 'self'" + (h2ConsoleEnabled ? " 'unsafe-inline'" : ""),
                // La consola H2 (solo con el perfil dev) sí usa estilos en línea
                "style-src 'self'" + (h2ConsoleEnabled ? " 'unsafe-inline'" : ""),
                "img-src 'self' data: blob: https://tile.openstreetmap.org",
                "font-src 'self'",
                "connect-src 'self' https://nominatim.openstreetmap.org",
                "object-src 'none'",
                "base-uri 'self'",
                "form-action 'self' https://accounts.google.com",
                // La consola H2 (solo con el perfil dev) se pinta en marcos de la propia web
                "frame-ancestors " + (h2ConsoleEnabled ? "'self'" : "'none'"));
    }

    /**
     * Peticiones que no atiende ningún controlador (p. ej. una URL mal escrita o un enlace antiguo).
     * Se dejan pasar para que respondan 404 con la página propia; las rutas que sí existen siguen
     * exigiendo sesión, así que un controlador nuevo nunca queda público por error.
     */
    private static RequestMatcher unmappedRoute(ApplicationContext context) {
        return request -> {
            HandlerMapping controllers = context.getBean("requestMappingHandlerMapping", HandlerMapping.class);
            // El DispatcherServlet aún no ha analizado la ruta (estamos en el filtro de seguridad)
            RequestPath previous = ServletRequestPathUtils.hasParsedRequestPath(request)
                    ? ServletRequestPathUtils.getParsedRequestPath(request) : null;
            ServletRequestPathUtils.parseAndCache(request);
            try {
                return controllers.getHandler(request) == null;
            } catch (Exception e) {
                // La ruta existe con otro método o formato: decide la regla general (iniciar sesión)
                return false;
            } finally {
                ServletRequestPathUtils.setParsedRequestPath(previous, request);
            }
        };
    }

    /** Un trabajador solo puede usar el panel si tiene un centro asignado. */
    private static AuthorizationManager<RequestAuthorizationContext> workerWithCenter() {
        return (authentication, context) -> {
            var auth = authentication.get();
            boolean granted = auth != null
                    && auth.isAuthenticated()
                    && auth.getPrincipal() instanceof AppUserDetails user
                    && user.isWorker()
                    && user.getCenterId() != null;
            return new AuthorizationDecision(granted);
        };
    }
}
