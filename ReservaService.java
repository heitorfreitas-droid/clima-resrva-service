package br.edu.ucsal.clima.reservas;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Regras do Microsserviço 6 - Reservas.
 *
 * Ciclo de vida: ATIVA -> EM_USO -> FINALIZADA, ou ATIVA -> CANCELADA.
 * Disponibilidade da estação: ao iniciar o uso, a estação passa a INDISPONIVEL no serviço de Estações;
 * ao liberar, volta a DISPONIVEL. A troca é sempre feita pela API do serviço de Estações.
 */
@Service
public class ReservaService {

    private static final Set<String> STATUS = Set.of("ATIVA", "EM_USO", "FINALIZADA", "CANCELADA");

    private final ReservaRepository repositorio;
    private final EstacoesClient estacoes;
    private final AuditoriaClient auditoria;
    private final Clock relogio;

    public ReservaService(ReservaRepository repositorio, EstacoesClient estacoes, AuditoriaClient auditoria, Clock relogio) {
        this.repositorio = repositorio;
        this.estacoes = estacoes;
        this.auditoria = auditoria;
        this.relogio = relogio;
    }

    /**
     * Cria a reserva de uma solicitação de uso já APROVADA. Contrato chamado pelo clima-solicitacoes-service
     * (ReservaClient.solicitar), que envia o próprio pedido. Repetir a chamada para a mesma solicitação
     * devolve a reserva já existente (usado pelo endpoint coordenar-reserva das Solicitações).
     */
    @Transactional
    public Map<String, Object> criarAPartirDeSolicitacao(Map<String, Object> pedido, Usuario usuario, String token) {
        exigirDecisor(usuario, "Apenas ADMINISTRADOR ou COLABORADOR pode criar reservas");
        if (pedido == null || pedido.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe os dados da solicitação aprovada");
        }
        UUID solicitacaoId = Campos.uuid(Campos.primeiro(pedido, "solicitacao_id", "solicitacaoId", "id"), "id da solicitação");
        String tipo = Campos.texto(pedido.get("tipo"));
        if (tipo != null && !"uso".equalsIgnoreCase(tipo)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Somente solicitações de uso geram reserva");
        }
        if (!"APROVADA".equalsIgnoreCase(Campos.texto(pedido.get("status")))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "A reserva só pode ser criada para uma solicitação com status APROVADA");
        }
        UUID estacaoId = Campos.uuid(Campos.primeiro(pedido, "estacao_id", "estacaoId"), "estacao_id");
        LocalDate data = Campos.data(Campos.primeiro(pedido, "data_uso", "dataUso"), "data_uso");
        LocalTime inicio = Campos.hora(Campos.primeiro(pedido, "hora_inicial", "horaInicial"), "hora_inicial");
        LocalTime fim = Campos.hora(Campos.primeiro(pedido, "hora_final", "horaFinal"), "hora_final");
        RegrasReserva.validarIntervalo(data, inicio, fim, LocalDate.now(relogio));

        // A partir daqui a agenda da estação fica travada até o fim da transação.
        repositorio.bloquearAgendaDaEstacao(estacaoId);

        var existente = repositorio.buscarVigentePorSolicitacao(solicitacaoId);
        if (existente.isPresent()) return existente.get();

        exigirEstacaoReservavel(estacaoId, token);
        List<Map<String, Object>> conflitos = RegrasReserva.conflitos(repositorio.vigentesNaData(estacaoId, data), inicio, fim);
        if (!conflitos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, mensagemConflito(data, conflitos));
        }

        UUID id = UUID.randomUUID();
        Map<String, Object> reserva = new LinkedHashMap<>();
        reserva.put("id", id);
        reserva.put("solicitacao_id", solicitacaoId);
        reserva.put("estacao_id", estacaoId);
        reserva.put("data_uso", data);
        reserva.put("hora_inicial", inicio);
        reserva.put("hora_final", fim);
        reserva.put("solicitante_email", Campos.texto(Campos.primeiro(pedido, "solicitante_email", "email")));
        reserva.put("solicitante_nome", Campos.texto(Campos.primeiro(pedido, "solicitante_nome", "nome_usuario", "nome")));
        reserva.put("status", "ATIVA");
        reserva.put("criado_por", usuario.email());
        repositorio.inserir(reserva);
        repositorio.registrarHistorico(id, "CRIACAO", usuario.email(), "Reserva criada a partir da solicitação " + solicitacaoId);
        auditoria.registrar("RESERVA_CRIADA", id, "Reserva criada após aprovação da solicitação " + solicitacaoId,
            detalhes(reserva), token);
        return repositorio.buscar(id).orElse(reserva);
    }

    /** Check-in: o uso começa e a estação fica INDISPONIVEL no serviço de Estações. */
    @Transactional
    public Map<String, Object> iniciar(UUID id, Usuario usuario, String token) {
        exigirDecisor(usuario, "Apenas ADMINISTRADOR ou COLABORADOR pode iniciar o uso da estação");
        Map<String, Object> reserva = obterExistente(id);
        if (!"ATIVA".equals(reserva.get("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Somente reservas ATIVAS podem ser iniciadas");
        }
        if (!LocalDate.now(relogio).equals(reserva.get("data_uso"))) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "O uso só pode ser iniciado na data reservada");
        }
        UUID estacaoId = (UUID) reserva.get("estacao_id");
        String statusEstacao = estacoes.status(estacaoId, token);
        boolean indisponivelPorOutroUso = "INDISPONIVEL".equals(statusEstacao) && repositorio.existeEmUso(estacaoId, id);
        if (!"DISPONIVEL".equals(statusEstacao) && !indisponivelPorOutroUso) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "A estação está " + statusEstacao + " e não pode ser utilizada agora");
        }
        repositorio.atualizarStatus(id, "EM_USO", null);
        repositorio.registrarHistorico(id, "INICIO_USO", usuario.email(), "Uso da estação iniciado");
        // Se o serviço de Estações falhar aqui, a exceção desfaz a transação: a reserva continua ATIVA.
        if ("DISPONIVEL".equals(statusEstacao)) estacoes.alterarStatus(estacaoId, "INDISPONIVEL", token);
        auditoria.registrar("RESERVA_INICIADA", id, "Uso iniciado; estação marcada como INDISPONIVEL", detalhes(reserva), token);
        return obterExistente(id);
    }

    /**
     * Encerra a reserva e devolve a estação para DISPONIVEL. Contrato chamado pelo clima-solicitacoes-service
     * (ReservaClient.liberar). Chamar de novo para uma reserva já FINALIZADA não muda nada.
     */
    @Transactional
    public Map<String, Object> liberar(UUID id, Usuario usuario, String token) {
        Map<String, Object> reserva = obterExistente(id);
        exigirDecisorOuTitular(usuario, reserva);
        String status = String.valueOf(reserva.get("status"));
        if ("FINALIZADA".equals(status)) return reserva;
        if (!RegrasReserva.VIGENTES.contains(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reserva " + status + " não pode ser liberada");
        }
        repositorio.atualizarStatus(id, "FINALIZADA", null);
        repositorio.registrarHistorico(id, "LIBERACAO", usuario.email(), "Reserva encerrada e horário liberado");
        UUID estacaoId = (UUID) reserva.get("estacao_id");
        if ("EM_USO".equals(status) && !repositorio.existeEmUso(estacaoId, id)) {
            // Só devolve para DISPONIVEL se a indisponibilidade foi causada pelo uso; MANUTENCAO e INATIVA são preservadas.
            if ("INDISPONIVEL".equals(estacoes.status(estacaoId, token))) {
                estacoes.alterarStatus(estacaoId, "DISPONIVEL", token);
            }
        }
        auditoria.registrar("RESERVA_LIBERADA", id, "Reserva finalizada; estação liberada", detalhes(reserva), token);
        return obterExistente(id);
    }

    @Transactional
    public Map<String, Object> cancelar(UUID id, String motivo, Usuario usuario, String token) {
        Map<String, Object> reserva = obterExistente(id);
        exigirDecisorOuTitular(usuario, reserva);
        String justificativa = Campos.texto(motivo);
        if (justificativa == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe o motivo do cancelamento");
        }
        if (!"ATIVA".equals(reserva.get("status"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Somente reservas ATIVAS podem ser canceladas; reservas em uso devem ser liberadas");
        }
        repositorio.atualizarStatus(id, "CANCELADA", justificativa);
        repositorio.registrarHistorico(id, "CANCELAMENTO", usuario.email(), justificativa);
        Map<String, Object> det = detalhes(reserva);
        det.put("motivo", justificativa);
        auditoria.registrar("RESERVA_CANCELADA", id, "Reserva cancelada: " + justificativa, det, token);
        return obterExistente(id);
    }

    /** Consulta se um horário pode ser reservado, sem criar nada. */
    @Transactional(readOnly = true)
    public Map<String, Object> disponibilidade(UUID estacaoId, LocalDate data, LocalTime inicio, LocalTime fim, String token) {
        if (!fim.isAfter(inicio)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A hora final deve ser posterior à hora inicial");
        }
        String statusEstacao = estacoes.status(estacaoId, token);
        boolean estacaoReservavel = "DISPONIVEL".equals(statusEstacao)
            || ("INDISPONIVEL".equals(statusEstacao) && repositorio.existeEmUso(estacaoId, null));
        List<Map<String, Object>> conflitos = RegrasReserva.conflitos(repositorio.vigentesNaData(estacaoId, data), inicio, fim);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("estacao_id", estacaoId);
        r.put("data_uso", data);
        r.put("hora_inicial", inicio);
        r.put("hora_final", fim);
        r.put("status_estacao", statusEstacao);
        r.put("data_passada", data.isBefore(LocalDate.now(relogio)));
        r.put("disponivel", estacaoReservavel && conflitos.isEmpty() && !data.isBefore(LocalDate.now(relogio)));
        r.put("conflitos", conflitos.stream().map(ReservaService::horario).toList());
        return r;
    }

    /** Horários já ocupados da estação na data (sem dados pessoais dos solicitantes). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> agenda(UUID estacaoId, LocalDate data) {
        return repositorio.vigentesNaData(estacaoId, data).stream().map(ReservaService::horario).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listar(UUID estacaoId, LocalDate data, String status, Usuario usuario) {
        String filtroStatus = Campos.texto(status);
        if (filtroStatus != null) {
            filtroStatus = filtroStatus.toUpperCase();
            if (!STATUS.contains(filtroStatus)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Status inválido");
        }
        // USUARIO comum só enxerga as próprias reservas.
        return repositorio.listar(estacaoId, data, filtroStatus, usuario.decisor() ? null : usuario.email());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> obter(UUID id, Usuario usuario) {
        Map<String, Object> reserva = obterExistente(id);
        exigirDecisorOuTitular(usuario, reserva);
        return reserva;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> historico(UUID id, Usuario usuario) {
        exigirDecisorOuTitular(usuario, obterExistente(id));
        return repositorio.historico(id);
    }

    // ---------------------------------------------------------------------------------------------

    private void exigirEstacaoReservavel(UUID estacaoId, String token) {
        String status = estacoes.status(estacaoId, token);
        if ("DISPONIVEL".equals(status)) return;
        // INDISPONIVEL só porque há uma reserva em uso agora: horários futuros continuam reserváveis.
        if ("INDISPONIVEL".equals(status) && repositorio.existeEmUso(estacaoId, null)) return;
        throw new ResponseStatusException(HttpStatus.CONFLICT, "A estação está " + status + " e não pode receber reservas");
    }

    private Map<String, Object> obterExistente(UUID id) {
        return repositorio.buscar(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reserva não encontrada"));
    }

    private static void exigirDecisor(Usuario usuario, String mensagem) {
        if (!usuario.decisor()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, mensagem);
    }

    private static void exigirDecisorOuTitular(Usuario usuario, Map<String, Object> reserva) {
        Object titular = reserva.get("solicitante_email");
        boolean ehTitular = titular != null && titular.toString().equalsIgnoreCase(usuario.email());
        if (!usuario.decisor() && !ehTitular) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Reserva pertence a outro usuário");
        }
    }

    private static String mensagemConflito(LocalDate data, List<Map<String, Object>> conflitos) {
        String horarios = conflitos.stream()
            .map(c -> c.get("hora_inicial") + " às " + c.get("hora_final"))
            .collect(Collectors.joining(", "));
        return "Conflito de horário: a estação já está reservada em " + data + " das " + horarios;
    }

    private static Map<String, Object> horario(Map<String, Object> r) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("reserva_id", r.get("id"));
        h.put("hora_inicial", r.get("hora_inicial"));
        h.put("hora_final", r.get("hora_final"));
        h.put("status", r.get("status"));
        return h;
    }

    /** Detalhes enviados à auditoria, já como texto para não depender da serialização de datas. */
    private static Map<String, Object> detalhes(Map<String, Object> reserva) {
        Map<String, Object> d = new LinkedHashMap<>();
        for (String chave : List.of("solicitacao_id", "estacao_id", "data_uso", "hora_inicial", "hora_final", "status", "solicitante_email")) {
            Object valor = reserva.get(chave);
            d.put(chave, valor == null ? null : valor.toString());
        }
        return d;
    }
}
