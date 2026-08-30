package com.pedidos360.config;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Azure AD expone los "app roles" asignados al usuario/aplicación en el claim "roles"
 * (array de strings), y los scopes delegados en "scp" (string separado por espacios).
 * Este converter mapea:
 *   - roles -> ROLE_<rol>            (para hasRole/hasAuthority en @PreAuthorize)
 *   - scp   -> SCOPE_<scope>         (comportamiento default de Spring, se mantiene)
 */
@Component
public class AzureAdJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final JwtGrantedAuthoritiesConverter scopeConverter = new JwtGrantedAuthoritiesConverter();

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        List<GrantedAuthority> authorities = Stream.concat(
                extraerRoles(jwt).stream(),
                scopeConverter.convert(jwt).stream()
        ).filter(Objects::nonNull).collect(Collectors.toList());

        return new JwtAuthenticationToken(jwt, authorities, extraerPrincipalName(jwt));
    }

    private List<GrantedAuthority> extraerRoles(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        if (roles == null) {
            return List.of();
        }
        return roles.stream()
                .map(rol -> new SimpleGrantedAuthority("ROLE_" + rol))
                .collect(Collectors.toList());
    }

    private String extraerPrincipalName(Jwt jwt) {
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        return preferredUsername != null ? preferredUsername : jwt.getSubject();
    }
}
