package com.alexxlpz.crm_cbelleza;

import com.alexxlpz.crm_cbelleza.config.DatabaseSeeder;
import com.alexxlpz.crm_cbelleza.repositories.UserRepository;
import com.alexxlpz.crm_cbelleza.security.RoleAwareAccessDeniedHandler;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Autenticación, roles, CSRF y ausencia del selector de depuración fuera del perfil "dev". */
@SpringBootTest
@AutoConfigureMockMvc
class SecurityIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @ParameterizedTest
    @ValueSource(strings = {"/home", "/centers", "/contact", "/register-center", "/login", "/register", "/api/centers"})
    void publicPagesAreAccessibleWithoutLogin(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/features", "/funcionalidades"})
    void oldFeaturesPageRedirectsToHome(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/home#funcionalidades"));
    }

    @Test
    void robotsTxtIsPublic() throws Exception {
        mvc.perform(get("/robots.txt")).andExpect(status().isOk());
    }

    /** Una dirección inexistente da 404 (página propia) sin mandar al login; las que existen siguen protegidas. */
    @ParameterizedTest
    @ValueSource(strings = {"/pagina-que-no-existe", "/blog/articulo", "/images/no-existe.png"})
    void unknownUrlsReturnNotFoundWithoutLogin(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }

    /** /profile existe fuera de /client y /worker: que exista una 404 pública no la deja abierta. */
    @ParameterizedTest
    @ValueSource(strings = {"/worker/no-existe", "/client/no-existe", "/profile"})
    void privateOrExistingUrlsStillRequireLogin(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void wrongMethodOnExistingRouteStillRequiresLogin() throws Exception {
        mvc.perform(post("/profile").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/worker/dashboard", "/client/appointments", "/client/profile"})
    void protectedPagesRedirectAnonymousUsersToLogin(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void clientCannotOpenWorkerArea() throws Exception {
        mvc.perform(get("/worker/dashboard").with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(redirectedUrl("/centers"));
    }

    @Test
    void workerCannotOpenClientArea() throws Exception {
        mvc.perform(get("/client/appointments").with(TestUsers.as(users, TestUsers.WORKER_CENTER_1)))
                .andExpect(redirectedUrl("/worker/dashboard"));
    }

    @Test
    void devProfileSelectorDoesNotExistInDefaultProfile() throws Exception {
        mvc.perform(get("/login-selector")).andExpect(status().isNotFound());
        Long anyUserId = users.findByEmailIgnoreCase(TestUsers.WORKER_CENTER_1).orElseThrow().getId();
        mvc.perform(post("/select-session").param("userId", anyUserId.toString()).with(csrf()))
                .andExpect(status().isNotFound());
    }

    /** Sin GOOGLE_CLIENT_ID ni GOOGLE_CLIENT_SECRET no hay acceso con Google ni botón (ver GoogleLoginTests). */
    @Test
    void googleLoginIsDisabledWithoutCredentials() throws Exception {
        mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isNotFound());
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Continuar con Google"))));
    }

    @Test
    void postWithoutCsrfTokenIsRejected() throws Exception {
        // Sin clave CSRF (o con la de una sesión ya caducada) no se hace nada: vuelve a la página con el aviso
        var session = (org.springframework.mock.web.MockHttpSession) mvc.perform(post("/contact").param("name", "x")
                        .header("Referer", "http://localhost/contact"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/contact"))
                .andReturn().getRequest().getSession();
        mvc.perform(get("/contact").session(session))
                .andExpect(content().string(containsString(RoleAwareAccessDeniedHandler.SESSION_EXPIRED_MESSAGE)));
        // Desde JavaScript: 403 en JSON
        mvc.perform(post("/contact").param("name", "x").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SESSION_EXPIRED"));
    }

    @Test
    void workerLoginRedirectsToDashboard() throws Exception {
        mvc.perform(post("/login").with(csrf())
                        .param("identifier", TestUsers.WORKER_CENTER_1)
                        .param("password", DatabaseSeeder.DEMO_PASSWORD))
                .andExpect(redirectedUrl("/worker/dashboard"));
    }

    @Test
    void clientCanLogInWithUserName() throws Exception {
        mvc.perform(post("/login").with(csrf())
                        .param("identifier", TestUsers.CLIENT)
                        .param("password", DatabaseSeeder.DEMO_PASSWORD))
                .andExpect(redirectedUrl("/centers"));
    }

    @Test
    void wrongPasswordGoesBackToLoginWithError() throws Exception {
        mvc.perform(post("/login").with(csrf())
                        .param("identifier", TestUsers.WORKER_CENTER_1)
                        .param("password", "incorrecta"))
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void rememberMeCookieLogsBackInAfterSessionEnds() throws Exception {
        var login = mvc.perform(post("/login").with(csrf())
                        .param("identifier", TestUsers.WORKER_CENTER_1)
                        .param("password", DatabaseSeeder.DEMO_PASSWORD)
                        .param("rememberMe", "true"))
                .andExpect(redirectedUrl("/worker/dashboard"))
                .andReturn();
        Cookie rememberMe = login.getResponse().getCookie("remember-me");
        assertNotNull(rememberMe);

        // Sin la sesión (navegador cerrado), solo con la cookie
        mvc.perform(get("/worker/dashboard").cookie(rememberMe)).andExpect(status().isOk());
    }

    @Test
    void logoutRequiresPost() throws Exception {
        mvc.perform(post("/logout").with(csrf()).with(TestUsers.as(users, TestUsers.CLIENT)))
                .andExpect(redirectedUrl("/login?logout"));
    }
}
