package cl.pedidos360.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Prueba los validadores que se aplican a cada JWT de Microsoft Entra ID,
 * además de la firma (JWKS), el emisor (iss) y la expiración.
 */
class JwtValidatorsTest {
    private static final String API_CLIENT_ID = "d0b2e05c-58b9-4d02-aade-281d22bb3074";

    private static Jwt token(List<String> audience, String scopes) {
        Jwt.Builder builder = Jwt.withTokenValue("token-de-prueba")
                .header("alg", "RS256")
                .subject("usuario-1")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .audience(audience);
        if (scopes != null) builder.claim("scp", scopes);
        return builder.build();
    }

    @Test
    void aceptaTokenEmitidoParaLaApi() {
        var result = ApiSecurityConfiguration.audienceValidator(API_CLIENT_ID)
                .validate(token(List.of(API_CLIENT_ID), "access_as_user"));
        assertThat(result.hasErrors()).isFalse();
    }

    @Test
    void rechazaTokenDeOtraAplicacion() {
        var result = ApiSecurityConfiguration.audienceValidator(API_CLIENT_ID)
                .validate(token(List.of("otra-aplicacion"), "access_as_user"));
        assertThat(result.hasErrors()).isTrue();
    }

    @Test
    void aceptaScopeAccessAsUserEntreVarios() {
        var result = ApiSecurityConfiguration.scopeValidator()
                .validate(token(List.of(API_CLIENT_ID), "User.Read access_as_user"));
        assertThat(result.hasErrors()).isFalse();
    }

    @Test
    void rechazaTokenSinScope() {
        var result = ApiSecurityConfiguration.scopeValidator()
                .validate(token(List.of(API_CLIENT_ID), null));
        assertThat(result.hasErrors()).isTrue();
    }

    @Test
    void rechazaTokenConOtroScope() {
        var result = ApiSecurityConfiguration.scopeValidator()
                .validate(token(List.of(API_CLIENT_ID), "User.Read"));
        assertThat(result.hasErrors()).isTrue();
    }
}
