package br.edu.ucsal.clima.reservas;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

/** Usuário autenticado na requisição: e-mail (subject do JWT) e perfis sem o prefixo ROLE_. */
public record Usuario(String email, Set<String> perfis) {

    public static Usuario de(Authentication autenticacao) {
        if (autenticacao == null || !autenticacao.isAuthenticated() || autenticacao.getName() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Autenticação obrigatória");
        }
        Set<String> perfis = autenticacao.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .map(r -> r.startsWith("ROLE_") ? r.substring(5) : r)
            .collect(Collectors.toUnmodifiableSet());
        return new Usuario(autenticacao.getName(), perfis);
    }

    public boolean administrador() {
        return perfis.contains("ADMINISTRADOR");
    }

    /** Perfis que podem decidir solicitações e operar reservas. */
    public boolean decisor() {
        return administrador() || perfis.contains("COLABORADOR");
    }
}
