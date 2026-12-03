package br.edu.ucsal.clima.reservas;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Acesso ao schema "reservas". Somente este serviço lê e grava essas tabelas. */
@Repository
public class ReservaRepository {

    private static final RowMapper<Map<String, Object>> RESERVA = (rs, n) -> {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", rs.getObject("id", UUID.class));
        r.put("solicitacao_id", rs.getObject("solicitacao_id", UUID.class));
        r.put("estacao_id", rs.getObject("estacao_id", UUID.class));
        r.put("data_uso", rs.getObject("data_uso", LocalDate.class));
        r.put("hora_inicial", rs.getObject("hora_inicial", LocalTime.class));
        r.put("hora_final", rs.getObject("hora_final", LocalTime.class));
        r.put("solicitante_email", rs.getString("solicitante_email"));
        r.put("solicitante_nome", rs.getString("solicitante_nome"));
        r.put("status", rs.getString("status"));
        r.put("motivo_cancelamento", rs.getString("motivo_cancelamento"));
        r.put("criado_por", rs.getString("criado_por"));
        r.put("criado_em", rs.getObject("criado_em", OffsetDateTime.class));
        r.put("atualizado_em", rs.getObject("atualizado_em", OffsetDateTime.class));
        return r;
    };

    private static final RowMapper<Map<String, Object>> HISTORICO = (rs, n) -> {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("id", rs.getObject("id", UUID.class));
        h.put("reserva_id", rs.getObject("reserva_id", UUID.class));
        h.put("evento", rs.getString("evento"));
        h.put("responsavel", rs.getString("responsavel"));
        h.put("descricao", rs.getString("descricao"));
        h.put("ocorrido_em", rs.getObject("ocorrido_em", OffsetDateTime.class));
        return h;
    };

    private final NamedParameterJdbcTemplate db;

    public ReservaRepository(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    public Optional<Map<String, Object>> buscar(UUID id) {
        return db.query("SELECT * FROM reservas.reserva WHERE id = :id", Map.of("id", id), RESERVA)
            .stream().findFirst();
    }

    public Optional<Map<String, Object>> buscarVigentePorSolicitacao(UUID solicitacaoId) {
        return db.query("SELECT * FROM reservas.reserva WHERE solicitacao_id = :s AND status IN ('ATIVA','EM_USO')",
            Map.of("s", solicitacaoId), RESERVA).stream().findFirst();
    }

    /**
     * Trava transacional por estação (advisory lock do PostgreSQL). Duas aprovações simultâneas
     * para a mesma estação são serializadas: a segunda só verifica conflitos depois que a primeira
     * fizer commit, então não há como gravar duas reservas sobrepostas. A trava é liberada no fim da transação.
     */
    public void bloquearAgendaDaEstacao(UUID estacaoId) {
        db.query("SELECT pg_advisory_xact_lock(hashtext(:chave))",
            Map.of("chave", "reservas.estacao:" + estacaoId), (RowCallbackHandler) rs -> { });
    }

    public List<Map<String, Object>> vigentesNaData(UUID estacaoId, LocalDate data) {
        return db.query("""
            SELECT * FROM reservas.reserva
             WHERE estacao_id = :estacao AND data_uso = :data AND status IN ('ATIVA','EM_USO')
             ORDER BY hora_inicial""", Map.of("estacao", estacaoId, "data", data), RESERVA);
    }

    /** Indica se há outra reserva em uso na estação (ignorando a reserva informada). */
    public boolean existeEmUso(UUID estacaoId, UUID exceto) {
        Map<String, Object> p = new HashMap<>();
        p.put("estacao", estacaoId);
        p.put("exceto", exceto == null ? new UUID(0, 0) : exceto);
        Integer n = db.queryForObject(
            "SELECT count(*) FROM reservas.reserva WHERE estacao_id = :estacao AND status = 'EM_USO' AND id <> :exceto",
            p, Integer.class);
        return n != null && n > 0;
    }

    public void inserir(Map<String, Object> r) {
        db.update("""
            INSERT INTO reservas.reserva
                (id, solicitacao_id, estacao_id, data_uso, hora_inicial, hora_final,
                 solicitante_email, solicitante_nome, status, criado_por)
            VALUES (:id, :solicitacao_id, :estacao_id, :data_uso, :hora_inicial, :hora_final,
                 :solicitante_email, :solicitante_nome, :status, :criado_por)""", r);
    }

    public void atualizarStatus(UUID id, String status, String motivoCancelamento) {
        Map<String, Object> p = new HashMap<>();
        p.put("id", id);
        p.put("status", status);
        p.put("motivo", motivoCancelamento);
        db.update("""
            UPDATE reservas.reserva
               SET status = :status,
                   motivo_cancelamento = COALESCE(:motivo, motivo_cancelamento),
                   atualizado_em = now()
             WHERE id = :id""", p);
    }

    public List<Map<String, Object>> listar(UUID estacaoId, LocalDate data, String status, String solicitanteEmail) {
        StringBuilder sql = new StringBuilder("SELECT * FROM reservas.reserva WHERE 1=1");
        Map<String, Object> p = new HashMap<>();
        if (estacaoId != null) { sql.append(" AND estacao_id = :estacao"); p.put("estacao", estacaoId); }
        if (data != null) { sql.append(" AND data_uso = :data"); p.put("data", data); }
        if (status != null) { sql.append(" AND status = :status"); p.put("status", status); }
        if (solicitanteEmail != null) { sql.append(" AND lower(solicitante_email) = lower(:email)"); p.put("email", solicitanteEmail); }
        sql.append(" ORDER BY data_uso DESC, hora_inicial DESC LIMIT 1000");
        return db.query(sql.toString(), p, RESERVA);
    }

    public void registrarHistorico(UUID reservaId, String evento, String responsavel, String descricao) {
        Map<String, Object> p = new HashMap<>();
        p.put("id", UUID.randomUUID());
        p.put("reserva", reservaId);
        p.put("evento", evento);
        p.put("responsavel", responsavel);
        p.put("descricao", descricao);
        db.update("""
            INSERT INTO reservas.historico_reserva (id, reserva_id, evento, responsavel, descricao)
            VALUES (:id, :reserva, :evento, :responsavel, :descricao)""", p);
    }

    public List<Map<String, Object>> historico(UUID reservaId) {
        return db.query("SELECT * FROM reservas.historico_reserva WHERE reserva_id = :id ORDER BY ocorrido_em, id",
            Map.of("id", reservaId), HISTORICO);
    }
}
