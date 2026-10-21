package com.areasverdes.rabbitadmin.controller;

import org.springframework.security.oauth2.jwt.Jwt;

/** Quién pidió la acción, para el log de auditoría (preferred_username del JWT de Azure AD). */
final class UsuarioActual {

    private UsuarioActual() {
    }

    static String de(Jwt jwt) {
        if (jwt == null) {
            return "desconocido";
        }
        String preferred = jwt.getClaimAsString("preferred_username");
        return preferred != null ? preferred : jwt.getSubject();
    }
}
