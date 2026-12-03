package br.edu.ucsal.clima.reservas;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/reservas")
public class ReservaController {

    private final ReservaService servico;

    public ReservaController(ReservaService servico) {
        this.servico = servico;
    }

    /** Chamado pelo serviço de Solicitações quando uma solicitação de uso é aprovada. */
    @PostMapping("/solicitacoes")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> criarAPartirDeSolicitacao(@RequestBody Map<String, Object> pedido, Authentication a,
                                                        @RequestHeader(HttpHeaders.AUTHORIZATION) String token) {
        return servico.criarAPartirDeSolicitacao(pedido, Usuario.de(a), token);
    }

    @GetMapping
    public List<Map<String, Object>> listar(@RequestParam(required = false) UUID estacaoId,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate data,
                                            @RequestParam(required = false) String status,
                                            Authentication a) {
        return servico.listar(estacaoId, data, status, Usuario.de(a));
    }

    @GetMapping("/disponibilidade")
    public Map<String, Object> disponibilidade(@RequestParam UUID estacaoId,
                                               @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate data,
                                               @RequestParam String horaInicial,
                                               @RequestParam String horaFinal,
                                               @RequestHeader(HttpHeaders.AUTHORIZATION) String token) {
        return servico.disponibilidade(estacaoId, data,
            Campos.hora(horaInicial, "horaInicial"), Campos.hora(horaFinal, "horaFinal"), token);
    }

    @GetMapping("/agenda")
    public List<Map<String, Object>> agenda(@RequestParam UUID estacaoId,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate data) {
        return servico.agenda(estacaoId, data);
    }

    @GetMapping("/{id}")
    public Map<String, Object> obter(@PathVariable UUID id, Authentication a) {
        return servico.obter(id, Usuario.de(a));
    }

    @GetMapping("/{id}/historico")
    public List<Map<String, Object>> historico(@PathVariable UUID id, Authentication a) {
        return servico.historico(id, Usuario.de(a));
    }

    @PatchMapping("/{id}/iniciar")
    public Map<String, Object> iniciar(@PathVariable UUID id, Authentication a,
                                       @RequestHeader(HttpHeaders.AUTHORIZATION) String token) {
        return servico.iniciar(id, Usuario.de(a), token);
    }

    /** Chamado pelo serviço de Solicitações ao liberar um uso aprovado. */
    @PatchMapping("/{id}/liberar")
    public Map<String, Object> liberar(@PathVariable UUID id, Authentication a,
                                       @RequestHeader(HttpHeaders.AUTHORIZATION) String token) {
        return servico.liberar(id, Usuario.de(a), token);
    }

    @PatchMapping("/{id}/cancelar")
    public Map<String, Object> cancelar(@PathVariable UUID id, @RequestBody Map<String, Object> corpo, Authentication a,
                                        @RequestHeader(HttpHeaders.AUTHORIZATION) String token) {
        return servico.cancelar(id, Campos.texto(corpo.get("motivo")), Usuario.de(a), token);
    }
}
