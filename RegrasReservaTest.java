package br.edu.ucsal.clima.reservas;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Regra de conflito de horários: a reserva existente é sempre 08:00-10:00. */
class RegrasReservaTest {

    private static final LocalTime OITO = LocalTime.of(8, 0);
    private static final LocalTime DEZ = LocalTime.of(10, 0);

    private static boolean conflitaCom0810(String inicio, String fim) {
        return RegrasReserva.sobrepoe(LocalTime.parse(inicio), LocalTime.parse(fim), OITO, DEZ);
    }

    @Test
    void sobreposicaoTotalComHorarioIdentico() {
        assertTrue(conflitaCom0810("08:00", "10:00"));
    }

    @Test
    void sobreposicaoTotalQuandoNovaReservaEstaDentroDaExistente() {
        assertTrue(conflitaCom0810("08:30", "09:30"));
    }

    @Test
    void sobreposicaoTotalQuandoNovaReservaEnvolveAExistente() {
        assertTrue(conflitaCom0810("07:00", "11:00"));
    }

    @Test
    void sobreposicaoParcialNoInicio() {
        assertTrue(conflitaCom0810("07:00", "08:01"));
    }

    @Test
    void sobreposicaoParcialNoFim() {
        assertTrue(conflitaCom0810("09:59", "12:00"));
    }

    @Test
    void horariosEncostadosNaoConflitam() {
        assertFalse(conflitaCom0810("06:00", "08:00"));
        assertFalse(conflitaCom0810("10:00", "12:00"));
    }

    @Test
    void horariosSeparadosNaoConflitam() {
        assertFalse(conflitaCom0810("13:00", "14:00"));
    }

    @Test
    void reservasFinalizadasOuCanceladasNaoOcupamAgenda() {
        List<Map<String, Object>> agenda = List.of(
            reserva("08:00", "10:00", "CANCELADA"),
            reserva("08:00", "10:00", "FINALIZADA"),
            reserva("09:00", "11:00", "EM_USO"),
            reserva("14:00", "15:00", "ATIVA"));

        var conflitos = RegrasReserva.conflitos(agenda, OITO, DEZ);

        assertEquals(1, conflitos.size());
        assertEquals("EM_USO", conflitos.get(0).get("status"));
    }

    @Test
    void horaFinalDeveSerPosteriorAInicial() {
        LocalDate hoje = LocalDate.of(2026, 12, 2);
        var igual = assertThrows(ResponseStatusException.class, () -> RegrasReserva.validarIntervalo(hoje, DEZ, DEZ, hoje));
        var invertida = assertThrows(ResponseStatusException.class, () -> RegrasReserva.validarIntervalo(hoje, DEZ, OITO, hoje));
        assertEquals(HttpStatus.BAD_REQUEST, igual.getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, invertida.getStatusCode());
    }

    @Test
    void naoPermiteReservarDataPassadaMasPermiteHoje() {
        LocalDate hoje = LocalDate.of(2026, 12, 2);
        var e = assertThrows(ResponseStatusException.class,
            () -> RegrasReserva.validarIntervalo(hoje.minusDays(1), OITO, DEZ, hoje));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        assertDoesNotThrow(() -> RegrasReserva.validarIntervalo(hoje, OITO, DEZ, hoje));
    }

    static Map<String, Object> reserva(String inicio, String fim, String status) {
        return Map.of("hora_inicial", LocalTime.parse(inicio), "hora_final", LocalTime.parse(fim), "status", status);
    }
}
