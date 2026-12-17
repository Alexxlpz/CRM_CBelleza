package com.alexxlpz.crm_cbelleza.adminportal;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** El controlador del portal solo existe si el {@code .env} lo configura entero (ver {@link AdminPortalSettings}). */
public class AdminPortalEnabled implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return AdminPortalSettings.from(context.getEnvironment()).enabled();
    }
}
