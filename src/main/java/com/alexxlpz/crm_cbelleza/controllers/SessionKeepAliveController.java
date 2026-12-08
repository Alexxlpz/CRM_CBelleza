package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.exceptions.ApiEndpoint;
import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Lo llama app.js mientras alguien usa la página (escribe, pulsa, vuelve a la pestaña): cada llamada alarga la sesión y
 * devuelve la clave CSRF vigente. Así una ficha o un resumen largos no se pierden porque la sesión caduque, y si entró
 * de nuevo («Recordar mi sesión» u otra pestaña) la página abierta se pone al día sin recargar.
 */
@RestController
@ApiEndpoint
public class SessionKeepAliveController {

    @GetMapping("/session/keep-alive")
    public ResponseEntity<Map<String, Object>> keepAlive(@AuthenticationPrincipal AppUserDetails user, CsrfToken csrf) {
        // Sin sesión no se crea una nueva solo para contestar: basta con decir que ya no hay
        Map<String, Object> body = user == null
                ? Map.of("authenticated", false)
                : Map.of("authenticated", true, "csrf", csrf.getToken());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
