package br.edu.ucsal.clima.reservas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ReservaServiceTest {

    private static final String TOKEN = "Bearer token";
    private static final LocalDate HOJE = LocalDate.of(2026, 12, 2);
    private static final LocalDate DATA_USO = HOJE.plusDays(3);
    private static final UUID ESTACAO = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final Usuario colaborador = new Usuario("colab@clima.local", Set.of("AUTHENTICATED", "COLABORADOR"));
    private final Usuario titular = new Usuario("ana@clima.local", Set.of("AUTHENTICATED", "USUARIO"));
    private final Usuario outroUsuario = new Usuario("outro@clima.local", Set.of("AUTHENTICATED", "USUARIO"));

    @Mock ReservaRepository repositorio;
    @Mock EstacoesClient estacoes;
    @Mock AuditoriaClient auditoria;
    ReservaService servico;

    @BeforeEach
    void preparar() {
        Clock relogio = Clock.fixed(Instant.parse("2026-12-02T13:00:00Z"), ZoneOffset.UTC);
        servico = new ReservaService(repositorio, estacoes, auditoria, relogio);
    }

    // ---------------------------------------------------------------- criação após aprovação

    @Test
    void criaReservaAtivaParaSolicitacaoAprovadaSemConflito() {
        Map<String, Object> pedido = pedidoAprovado("08:00", "10:00");
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        // Reserva encostada (10:00-12:00) não conflita com 08:00-10:00.
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of(reservaExistente("10:00", "12:00", "ATIVA")));
        when(repositorio.buscar(any())).thenReturn(Optional.empty());

        Map<String, Object> criada = servico.criarAPartirDeSolicitacao(pedido, colaborador, TOKEN);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> gravada = ArgumentCaptor.forClass(Map.class);
        verify(repositorio).inserir(gravada.capture());
        assertEquals("ATIVA", gravada.getValue().get("status"));
        assertEquals(UUID.fromString(pedido.get("id").toString()), gravada.getValue().get("solicitacao_id"));
        assertEquals(DATA_USO, gravada.getValue().get("data_uso"));
        assertEquals(LocalTime.of(8, 0), gravada.getValue().get("hora_inicial"));
        assertEquals("ana@clima.local", gravada.getValue().get("solicitante_email"));
        assertEquals("colab@clima.local", gravada.getValue().get("criado_por"));
        assertEquals("ATIVA", criada.get("status"));
        verify(repositorio).registrarHistorico(any(), eq("CRIACAO"), eq("colab@clima.local"), anyString());
        verify(auditoria).registrar(eq("RESERVA_CRIADA"), any(), anyString(), any(), eq(TOKEN));
    }

    @Test
    void travaAgendaDaEstacaoAntesDeVerificarConflitos() {
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of());
        when(repositorio.buscar(any())).thenReturn(Optional.empty());

        servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN);

        var ordem = inOrder(repositorio);
        ordem.verify(repositorio).bloquearAgendaDaEstacao(ESTACAO);
        ordem.verify(repositorio).vigentesNaData(ESTACAO, DATA_USO);
        ordem.verify(repositorio).inserir(any());
    }

    @Test
    void recusaSobreposicaoParcialComReservaExistente() {
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of(reservaExistente("09:00", "11:00", "ATIVA")));

        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN));

        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        assertTrue(e.getReason().contains("09:00"));
        verify(repositorio, never()).inserir(any());
        verifyNoInteractions(auditoria);
    }

    @Test
    void recusaSobreposicaoTotalComReservaEmUso() {
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of(reservaExistente("07:00", "12:00", "EM_USO")));

        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN));

        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        verify(repositorio, never()).inserir(any());
    }

    @Test
    void naoCriaReservaParaSolicitacaoNaoAprovada() {
        Map<String, Object> pendente = pedidoAprovado("08:00", "10:00");
        pendente.put("status", "PENDENTE");

        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pendente, colaborador, TOKEN));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        verifyNoInteractions(estacoes);
        verify(repositorio, never()).inserir(any());
    }

    @Test
    void naoCriaReservaParaSolicitacaoDeInstalacao() {
        Map<String, Object> instalacao = pedidoAprovado("08:00", "10:00");
        instalacao.put("tipo", "instalacao");

        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(instalacao, colaborador, TOKEN));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
    }

    @Test
    void apenasAdministradorOuColaboradorCriaReserva() {
        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), titular, TOKEN));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
        verifyNoInteractions(repositorio, estacoes);
    }

    @Test
    void recusaEstacaoEmManutencao() {
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("MANUTENCAO");

        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN));

        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        verify(repositorio, never()).inserir(any());
    }

    @Test
    void aceitaReservaFuturaQuandoEstacaoEstaIndisponivelSoPorqueEstaEmUso() {
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("INDISPONIVEL");
        when(repositorio.existeEmUso(ESTACAO, null)).thenReturn(true);
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of());
        when(repositorio.buscar(any())).thenReturn(Optional.empty());

        servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN);

        verify(repositorio).inserir(any());
    }

    @Test
    void repetirCoordenacaoDaMesmaSolicitacaoDevolveReservaExistente() {
        Map<String, Object> existente = reservaExistente("08:00", "10:00", "ATIVA");
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.of(existente));

        Map<String, Object> resposta = servico.criarAPartirDeSolicitacao(pedidoAprovado("08:00", "10:00"), colaborador, TOKEN);

        assertSame(existente, resposta);
        verify(repositorio, never()).inserir(any());
        verifyNoInteractions(estacoes);
    }

    @Test
    void recusaHoraFinalAnteriorAInicial() {
        var e = assertThrows(ResponseStatusException.class,
            () -> servico.criarAPartirDeSolicitacao(pedidoAprovado("10:00", "08:00"), colaborador, TOKEN));

        assertEquals(HttpStatus.BAD_REQUEST, e.getStatusCode());
        verifyNoInteractions(repositorio);
    }

    @Test
    void aceitaDataEnviadaEmMilissegundosPeloServicoDeSolicitacoes() {
        Map<String, Object> pedido = pedidoAprovado("08:00:00", "10:00:00");
        long millis = DATA_USO.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        pedido.put("data_uso", millis);
        when(repositorio.buscarVigentePorSolicitacao(any())).thenReturn(Optional.empty());
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of());
        when(repositorio.buscar(any())).thenReturn(Optional.empty());

        Map<String, Object> criada = servico.criarAPartirDeSolicitacao(pedido, colaborador, TOKEN);

        assertEquals(DATA_USO, criada.get("data_uso"));
    }

    // ---------------------------------------------------------------- disponibilidade da estação

    @Test
    void iniciarUsoMarcaEstacaoComoIndisponivelPeloServicoDeEstacoes() {
        UUID id = UUID.randomUUID();
        Map<String, Object> reserva = reservaExistente(id, HOJE, "08:00", "10:00", "ATIVA");
        when(repositorio.buscar(id)).thenReturn(Optional.of(reserva));
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");

        servico.iniciar(id, colaborador, TOKEN);

        verify(repositorio).atualizarStatus(id, "EM_USO", null);
        verify(estacoes).alterarStatus(ESTACAO, "INDISPONIVEL", TOKEN);
        verify(auditoria).registrar(eq("RESERVA_INICIADA"), eq(id), anyString(), any(), eq(TOKEN));
    }

    @Test
    void naoIniciaUsoForaDaDataReservada() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, DATA_USO, "08:00", "10:00", "ATIVA")));

        var e = assertThrows(ResponseStatusException.class, () -> servico.iniciar(id, colaborador, TOKEN));

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
        verify(estacoes, never()).alterarStatus(any(), anyString(), anyString());
    }

    @Test
    void liberarReservaEmUsoDevolveEstacaoParaDisponivel() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, HOJE, "08:00", "10:00", "EM_USO")));
        when(repositorio.existeEmUso(ESTACAO, id)).thenReturn(false);
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("INDISPONIVEL");

        servico.liberar(id, titular, TOKEN);

        verify(repositorio).atualizarStatus(id, "FINALIZADA", null);
        verify(estacoes).alterarStatus(ESTACAO, "DISPONIVEL", TOKEN);
    }

    @Test
    void liberarNaoTiraEstacaoDeManutencao() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, HOJE, "08:00", "10:00", "EM_USO")));
        when(repositorio.existeEmUso(ESTACAO, id)).thenReturn(false);
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("MANUTENCAO");

        servico.liberar(id, colaborador, TOKEN);

        verify(repositorio).atualizarStatus(id, "FINALIZADA", null);
        verify(estacoes, never()).alterarStatus(any(), anyString(), anyString());
    }

    @Test
    void liberarReservaAindaNaoIniciadaNaoMexeNaEstacao() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, DATA_USO, "08:00", "10:00", "ATIVA")));

        servico.liberar(id, titular, TOKEN);

        verify(repositorio).atualizarStatus(id, "FINALIZADA", null);
        verifyNoInteractions(estacoes);
    }

    @Test
    void outroUsuarioNaoLiberaReservaAlheia() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, HOJE, "08:00", "10:00", "ATIVA")));

        var e = assertThrows(ResponseStatusException.class, () -> servico.liberar(id, outroUsuario, TOKEN));

        assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
        verify(repositorio, never()).atualizarStatus(any(), anyString(), any());
    }

    // ---------------------------------------------------------------- cancelamento e consultas

    @Test
    void cancelamentoExigeMotivoELiberaOHorario() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, DATA_USO, "08:00", "10:00", "ATIVA")));

        var semMotivo = assertThrows(ResponseStatusException.class, () -> servico.cancelar(id, "  ", titular, TOKEN));
        assertEquals(HttpStatus.BAD_REQUEST, semMotivo.getStatusCode());

        servico.cancelar(id, "Mudança de cronograma", titular, TOKEN);
        verify(repositorio).atualizarStatus(id, "CANCELADA", "Mudança de cronograma");
        verify(auditoria).registrar(eq("RESERVA_CANCELADA"), eq(id), anyString(), any(), eq(TOKEN));
    }

    @Test
    void naoCancelaReservaEmUso() {
        UUID id = UUID.randomUUID();
        when(repositorio.buscar(id)).thenReturn(Optional.of(reservaExistente(id, HOJE, "08:00", "10:00", "EM_USO")));

        var e = assertThrows(ResponseStatusException.class, () -> servico.cancelar(id, "Motivo", colaborador, TOKEN));

        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
    }

    @Test
    void disponibilidadeInformaConflitosSemExporDadosDoSolicitante() {
        when(estacoes.status(ESTACAO, TOKEN)).thenReturn("DISPONIVEL");
        when(repositorio.vigentesNaData(ESTACAO, DATA_USO)).thenReturn(List.of(reservaExistente("09:00", "11:00", "ATIVA")));

        Map<String, Object> r = servico.disponibilidade(ESTACAO, DATA_USO, LocalTime.of(8, 0), LocalTime.of(10, 0), TOKEN);

        assertFalse((Boolean) r.get("disponivel"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conflitos = (List<Map<String, Object>>) r.get("conflitos");
        assertEquals(1, conflitos.size());
        assertFalse(conflitos.get(0).containsKey("solicitante_email"));
    }

    @Test
    void usuarioComumListaApenasAsPropriasReservas() {
        servico.listar(null, null, null, titular);
        verify(repositorio).listar(isNull(), isNull(), isNull(), eq("ana@clima.local"));

        servico.listar(null, null, "ativa", colaborador);
        verify(repositorio).listar(isNull(), isNull(), eq("ATIVA"), isNull());
    }

    // ---------------------------------------------------------------- dados de apoio

    private static Map<String, Object> pedidoAprovado(String inicio, String fim) {
        Map<String, Object> pedido = new HashMap<>();
        pedido.put("id", UUID.randomUUID().toString());
        pedido.put("tipo", "uso");
        pedido.put("status", "APROVADA");
        pedido.put("estacao_id", ESTACAO.toString());
        pedido.put("data_uso", DATA_USO.toString());
        pedido.put("hora_inicial", inicio);
        pedido.put("hora_final", fim);
        pedido.put("email", "ana@clima.local");
        pedido.put("nome_usuario", "Ana Silva");
        return pedido;
    }

    private static Map<String, Object> reservaExistente(String inicio, String fim, String status) {
        return reservaExistente(UUID.randomUUID(), DATA_USO, inicio, fim, status);
    }

    private static Map<String, Object> reservaExistente(UUID id, LocalDate data, String inicio, String fim, String status) {
        Map<String, Object> r = new HashMap<>();
        r.put("id", id);
        r.put("estacao_id", ESTACAO);
        r.put("data_uso", data);
        r.put("hora_inicial", LocalTime.parse(inicio));
        r.put("hora_final", LocalTime.parse(fim));
        r.put("status", status);
        r.put("solicitante_email", "ana@clima.local");
        return r;
    }
}
