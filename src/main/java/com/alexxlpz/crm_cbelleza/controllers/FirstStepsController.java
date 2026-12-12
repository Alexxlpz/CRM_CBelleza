package com.alexxlpz.crm_cbelleza.controllers;

import com.alexxlpz.crm_cbelleza.security.AppUserDetails;
import com.alexxlpz.crm_cbelleza.services.FirstStepsService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Lo que apunta la tarjeta «Primeros pasos» del panel y no se deduce de otros datos. Todo es solo del dueño (no está
 * en {@code TeamRoutes}): es quien ve la tarjeta.
 */
@Controller
public class FirstStepsController {

    private final FirstStepsService firstSteps;

    public FirstStepsController(FirstStepsService firstSteps) {
        this.firstSteps = firstSteps;
    }

    /** Lo llama el botón «Copiar» del enlace (panel y «Mi Centro» > Reservas) después de copiarlo. */
    @PostMapping("/worker/center/link/shared")
    @ResponseBody
    public ResponseEntity<Void> linkShared(@AuthenticationPrincipal AppUserDetails worker) {
        firstSteps.markLinkShared(worker.getCenterId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/worker/center/first-steps/alone")
    public String worksAlone(@AuthenticationPrincipal AppUserDetails worker) {
        firstSteps.markWorksAlone(worker.getCenterId());
        // De vuelta a la tarjeta, no arriba del todo
        return "redirect:/worker/dashboard#primeros-pasos";
    }

    @PostMapping("/worker/center/first-steps/hide")
    public String hide(@AuthenticationPrincipal AppUserDetails worker) {
        firstSteps.hide(worker.getCenterId());
        return "redirect:/worker/dashboard";
    }
}
