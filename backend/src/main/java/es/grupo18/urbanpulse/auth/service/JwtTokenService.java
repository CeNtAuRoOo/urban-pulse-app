package es.grupo18.urbanpulse.auth.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import es.grupo18.urbanpulse.auth.dto.TokenDTO;
import es.grupo18.urbanpulse.identity.model.RoleCode;
import es.grupo18.urbanpulse.identity.model.User;
import es.grupo18.urbanpulse.shared.security.JwtProperties;

/**
 * Servicio encargado de generar y firmar tokens JWT de acceso. Utiliza la configuración de seguridad para establecer su
 * emisor, duración y firma mediante el algoritmo HS256.
 */
@Service
@RequiredArgsConstructor
public class JwtTokenService {

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    /**
     * Genera un JWT firmado con la identidad del usuario, las fechas de emisión y expiración, y la versión del token
     * utilizada para su invalidación.
     *
     * @param user  entidad del usuario autenticado
     * @param roles roles globales comprobados antes de emitir la sesión
     * @return respuesta con el JWT, su duración y los datos del usuario
     */
    public TokenDTO issue(User user, Set<RoleCode> roles) {
        Instant now = clock.instant();

        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(properties.issuer()).subject(user.getId().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(properties.ttlSeconds())).claim("ver", user.getTokenVersion())
                .build();

        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        return new TokenDTO(token, "Bearer", properties.ttlSeconds(),
                new TokenDTO.SessionUser(user.getId(), user.getDisplayName(), user.isEmailVerified(), roles));
    }
}
