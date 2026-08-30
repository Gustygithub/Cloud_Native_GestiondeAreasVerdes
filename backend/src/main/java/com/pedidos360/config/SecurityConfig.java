package com.pedidos360.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Spring Security como OAuth2 Resource Server: cada request a /api/** debe traer
 * un Bearer JWT emitido por Azure AD. NimbusJwtDecoder valida automáticamente:
 *   - Firma (JWK Set público del tenant, vía issuer-uri)
 *   - Expiración (exp)
 * Y aquí se agregan explícitamente:
 *   - Issuer (JwtIssuerValidator, ya incluido por issuer-uri, se refuerza igual)
 *   - Audience (AudienceValidator, custom)
 * La autorización por rol/scope se aplica método a método con @PreAuthorize en los controllers.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Value("${security.jwt.azure-tenant-id}")
    private String azureTenantId;

    @Value("${security.jwt.audience}")
    private String audienciaEsperada;

    private final AzureAdJwtAuthenticationConverter jwtAuthenticationConverter;
    private final RestAuthEntryPoint restAuthEntryPoint;
    private final RestAccessDeniedHandler restAccessDeniedHandler;

    public SecurityConfig(AzureAdJwtAuthenticationConverter jwtAuthenticationConverter,
                           RestAuthEntryPoint restAuthEntryPoint,
                           RestAccessDeniedHandler restAccessDeniedHandler) {
        this.jwtAuthenticationConverter = jwtAuthenticationConverter;
        this.restAuthEntryPoint = restAuthEntryPoint;
        this.restAccessDeniedHandler = restAccessDeniedHandler;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/health").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoder())
                                .jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(restAuthEntryPoint)
                        .accessDeniedHandler(restAccessDeniedHandler))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(restAuthEntryPoint)
                        .accessDeniedHandler(restAccessDeniedHandler));

        return http.build();
    }

    /**
     * NimbusJwtDecoder construido a partir del issuer-uri de Azure AD:
     * descarga el JWK Set público (/.well-known/openid-configuration -> jwks_uri)
     * y valida firma + expiración automáticamente. Se le agregan issuer y audiencia.
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        if (azureTenantId == null || azureTenantId.isBlank()) {
            throw new IllegalStateException(
                    "Falta la variable de entorno AZURE_TENANT_ID (tenant de Azure AD). "
                            + "Sin un tenant real no se puede validar el issuer del JWT. Ver README.");
        }
        String issuerUri = "https://login.microsoftonline.com/" + azureTenantId + "/v2.0";
        NimbusJwtDecoder decoder = JwtDecoders.fromIssuerLocation(issuerUri);

        OAuth2TokenValidator<Jwt> issuerValidator = JwtValidators.createDefaultWithIssuer(issuerUri);
        OAuth2TokenValidator<Jwt> audienceValidator = new AudienceValidator(audienciaEsperada);
        OAuth2TokenValidator<Jwt> validadorCombinado = new DelegatingOAuth2TokenValidator<>(issuerValidator, audienceValidator);

        decoder.setJwtValidator(validadorCombinado);
        return decoder;
    }
}
