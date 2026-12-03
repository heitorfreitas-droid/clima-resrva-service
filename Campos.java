package br.edu.ucsal.clima.reservas;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Leitura tolerante dos campos recebidos do serviço de Solicitações.
 * O pedido chega como um Map serializado a partir de uma linha JDBC, então datas podem vir
 * como "2026-12-10", como milissegundos (java.sql.Date) ou como array [2026,12,10].
 */
final class Campos {
    private Campos() {
    }

    static Object primeiro(Map<String, ?> mapa, String... chaves) {
        for (String chave : chaves) {
            Object valor = mapa.get(chave);
            if (valor != null && !String.valueOf(valor).isBlank()) return valor;
        }
        return null;
    }

    static String texto(Object valor) {
        if (valor == null) return null;
        String s = valor.toString().trim();
        return s.isEmpty() ? null : s;
    }

    static UUID uuid(Object valor, String campo) {
        try {
            return UUID.fromString(String.valueOf(valor).trim());
        } catch (RuntimeException e) {
            throw invalido(campo);
        }
    }

    static LocalDate data(Object valor, String campo) {
        if (valor == null) throw invalido(campo);
        try {
            if (valor instanceof LocalDate d) return d;
            if (valor instanceof Number n) return Instant.ofEpochMilli(n.longValue()).atZone(ZoneId.systemDefault()).toLocalDate();
            if (valor instanceof List<?> l && l.size() >= 3) {
                return LocalDate.of(inteiro(l.get(0)), inteiro(l.get(1)), inteiro(l.get(2)));
            }
            String s = valor.toString().trim();
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (RuntimeException e) {
            throw invalido(campo);
        }
    }

    static LocalTime hora(Object valor, String campo) {
        if (valor == null) throw invalido(campo);
        try {
            if (valor instanceof LocalTime t) return t;
            if (valor instanceof List<?> l && l.size() >= 2) {
                return LocalTime.of(inteiro(l.get(0)), inteiro(l.get(1)), l.size() > 2 ? inteiro(l.get(2)) : 0);
            }
            return LocalTime.parse(valor.toString().trim());
        } catch (RuntimeException e) {
            throw invalido(campo);
        }
    }

    private static int inteiro(Object o) {
        return o instanceof Number n ? n.intValue() : Integer.parseInt(o.toString());
    }

    private static ResponseStatusException invalido(String campo) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Campo ausente ou inválido: " + campo);
    }
}
