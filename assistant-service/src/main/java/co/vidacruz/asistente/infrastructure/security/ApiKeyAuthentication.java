package co.vidacruz.asistente.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authentication.ServerAuthenticationConverter;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Autenticacion por API key (X-API-Key). Comparacion en tiempo constante. Ver ADR-008. */
public final class ApiKeyAuthentication {

    public static final String HEADER = "X-API-Key";

    private ApiKeyAuthentication() {
    }

    static final class ApiKeyToken extends AbstractAuthenticationToken {
        private final String key;

        ApiKeyToken(String key, boolean authenticated) {
            super(authenticated ? AuthorityUtils.createAuthorityList("ROLE_CLIENTE") : AuthorityUtils.NO_AUTHORITIES);
            this.key = key;
            setAuthenticated(authenticated);
        }

        @Override
        public Object getCredentials() {
            return key;
        }

        @Override
        public Object getPrincipal() {
            return authenticated() ? "cliente-api" : "anonimo";
        }

        private boolean authenticated() {
            return isAuthenticated();
        }
    }

    public static ServerAuthenticationConverter converter() {
        return (ServerWebExchange ex) -> {
            String k = ex.getRequest().getHeaders().getFirst(HEADER);
            return k == null || k.isBlank() ? Mono.empty() : Mono.just(new ApiKeyToken(k, false));
        };
    }

    public static ReactiveAuthenticationManager manager(List<String> clavesValidas) {
        List<byte[]> hashes = clavesValidas.stream().filter(s -> !s.isBlank()).map(s -> sha256(s.trim())).toList();
        return (Authentication auth) -> {
            byte[] presentado = sha256(String.valueOf(auth.getCredentials()));
            boolean ok = false;
            for (byte[] h : hashes) {
                ok |= MessageDigest.isEqual(h, presentado); // sin cortocircuito
            }
            return ok ? Mono.just(new ApiKeyToken(String.valueOf(auth.getCredentials()), true))
                    : Mono.error(new BadCredentialsException("API key invalida"));
        };
    }

    public static ServerAuthenticationEntryPoint entryPoint() {
        return (exchange, ex) -> {
            var resp = exchange.getResponse();
            resp.setStatusCode(HttpStatus.UNAUTHORIZED);
            resp.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
            resp.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "ApiKey");
            byte[] body = ("{\"type\":\"urn:vidacruz:error:no-autenticado\",\"title\":\"No autenticado\","
                    + "\"status\":401,\"detail\":\"Falta o es invalida la cabecera X-API-Key\"}")
                    .getBytes(StandardCharsets.UTF_8);
            return resp.writeWith(Mono.just(resp.bufferFactory().wrap(body)));
        };
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
