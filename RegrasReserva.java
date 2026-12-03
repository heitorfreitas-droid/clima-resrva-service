package br.edu.ucsal.clima.reservas;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Regras puras de reserva, sem banco nem HTTP, para serem testadas isoladamente. */
public final class RegrasReserva {

    /** Reservas que ocupam a agenda da estação. FINALIZADA e CANCELADA liberam o horário. */
    public static final Set<String> VIGENTES = Set.of("ATIVA", "EM_USO");

    private RegrasReserva() {
    }

    /**
     * Dois intervalos [inicioA, fimA) e [inicioB, fimB) se sobrepõem, total ou parcialmente,
     * quando um começa antes do outro terminar. Intervalos encostados (fim de um = início do outro)
     * não conflitam: 08:00-10:00 e 10:00-12:00 podem coexistir.
     */
    public static boolean sobrepoe(LocalTime inicioA, LocalTime fimA, LocalTime inicioB, LocalTime fimB) {
        return inicioA.isBefore(fimB) && inicioB.isBefore(fimA);
    }

    public static void validarIntervalo(LocalDate data, LocalTime inicio, LocalTime fim, LocalDate hoje) {
        if (!fim.isAfter(inicio)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A hora final deve ser posterior à hora inicial");
        }
        if (data.isBefore(hoje)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Não é possível reservar uma data passada");
        }
    }

    /** Filtra, entre as reservas vigentes da estação na data, as que se sobrepõem ao intervalo pedido. */
    public static List<Map<String, Object>> conflitos(List<Map<String, Object>> vigentesNaData, LocalTime inicio, LocalTime fim) {
        return vigentesNaData.stream()
            .filter(r -> VIGENTES.contains(String.valueOf(r.get("status"))))
            .filter(r -> sobrepoe(inicio, fim, (LocalTime) r.get("hora_inicial"), (LocalTime) r.get("hora_final")))
            .toList();
    }
}
