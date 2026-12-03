CREATE SCHEMA IF NOT EXISTS reservas;

-- Reserva de uso de uma estação, criada somente após a aprovação de uma solicitação de uso.
-- estacao_id e solicitacao_id são identificadores de outros serviços: não há FK entre schemas.
CREATE TABLE reservas.reserva (
    id                  UUID PRIMARY KEY,
    solicitacao_id      UUID NOT NULL,
    estacao_id          UUID NOT NULL,
    data_uso            DATE NOT NULL,
    hora_inicial        TIME NOT NULL,
    hora_final          TIME NOT NULL,
    solicitante_email   VARCHAR(254),
    solicitante_nome    VARCHAR(180),
    status              VARCHAR(20) NOT NULL DEFAULT 'ATIVA'
        CHECK (status IN ('ATIVA', 'EM_USO', 'FINALIZADA', 'CANCELADA')),
    motivo_cancelamento TEXT,
    criado_por          VARCHAR(254) NOT NULL,
    criado_em           TIMESTAMPTZ NOT NULL DEFAULT now(),
    atualizado_em       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_reserva_horario CHECK (hora_final > hora_inicial)
);

-- Uma solicitação aprovada gera no máximo uma reserva vigente (torna a coordenação idempotente).
CREATE UNIQUE INDEX uq_reserva_solicitacao_vigente
    ON reservas.reserva (solicitacao_id) WHERE status IN ('ATIVA', 'EM_USO');

-- Busca de conflitos: reservas vigentes da estação em uma data.
CREATE INDEX idx_reserva_agenda
    ON reservas.reserva (estacao_id, data_uso, hora_inicial) WHERE status IN ('ATIVA', 'EM_USO');

CREATE INDEX idx_reserva_solicitante ON reservas.reserva (lower(solicitante_email));

CREATE TABLE reservas.historico_reserva (
    id          UUID PRIMARY KEY,
    reserva_id  UUID NOT NULL REFERENCES reservas.reserva (id),
    evento      VARCHAR(30) NOT NULL,
    responsavel VARCHAR(254) NOT NULL,
    descricao   TEXT,
    ocorrido_em TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_historico_reserva ON reservas.historico_reserva (reserva_id, ocorrido_em);
