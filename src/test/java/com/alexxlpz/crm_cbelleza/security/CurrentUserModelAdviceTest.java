package com.alexxlpz.crm_cbelleza.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentUserModelAdviceTest {

    @Test
    void mapsCurrentPathToAccountSection() {
        assertThat(CurrentUserModelAdvice.accountSection("/worker/dashboard")).isEqualTo("panel");
        assertThat(CurrentUserModelAdvice.accountSection("/worker/calendar")).isEqualTo("panel");
        assertThat(CurrentUserModelAdvice.accountSection("/worker/clients/3")).isEqualTo("panel");
        assertThat(CurrentUserModelAdvice.accountSection("/worker/center")).isEqualTo("center");
        assertThat(CurrentUserModelAdvice.accountSection("/client/appointments")).isEqualTo("appointments");
        assertThat(CurrentUserModelAdvice.accountSection("/client/profile")).isEqualTo("profile");
        assertThat(CurrentUserModelAdvice.accountSection("/centers")).isNull();
        assertThat(CurrentUserModelAdvice.accountSection(null)).isNull();
    }

    /** La campana y el menú solo se calculan al pintar una página (auditoría R1): ni redirecciones ni respuestas propias. */
    @Test
    void onlyPagesThatAreRenderedGetTheBell() {
        assertThat(CurrentUserModelAdvice.rendersPage(new ModelAndView("worker/dashboard"))).isTrue();
        assertThat(CurrentUserModelAdvice.rendersPage(new ModelAndView("redirect:/worker/clients"))).isFalse();
        assertThat(CurrentUserModelAdvice.rendersPage(new ModelAndView("forward:/error"))).isFalse();
        assertThat(CurrentUserModelAdvice.rendersPage(new ModelAndView(new RedirectView("/login")))).isFalse();
        assertThat(CurrentUserModelAdvice.rendersPage(new ModelAndView())).isFalse();
    }
}
