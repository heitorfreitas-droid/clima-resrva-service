package br.edu.ucsal.clima.reservas;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Envia eventos ao serviço de Relatórios e Auditoria (POST /api/v1/auditoria/eventos).
 * O envio é "melhor esforço": se a auditoria central estiver fora do ar, a operação de reserva
 * continua, o histórico local (reservas.historico_reserva) continua sendo gravado e a falha vai para o log.
 */
@Component
public class AuditoriaClient {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaClient.class);
    private final RestClient client;

    public AuditoriaClient(RestClient.Builder builder, @Value("${app.auditoria.base-url:}") String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            this.client = null;
        } else {
            JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
            fabrica.setReadTimeout(Duration.ofSeconds(3));
            this.client = builder.clone().baseUrl(baseUrl).requestFactory(fabrica).build();
        }
    }

    public void registrar(String acao, UUID reservaId, String descricao, Map<String, Object> detalhes, String token) {
        if (client == null) return;
        Map<String, Object> evento = new LinkedHashMap<>();
        evento.put("servico", "clima-reservas-service");
        evento.put("acao", acao);
        evento.put("entidade", "reserva");
        evento.put("entidade_id", reservaId.toString());
        evento.put("descricao", descricao);
        evento.put("detalhes", detalhes);
        try {
            client.post().uri("/api/v1/auditoria/eventos")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(evento)
                .retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            log.warn("Evento de auditoria {} da reserva {} não foi enviado: {}", acao, reservaId, e.getMessage());
        }
    }
}
