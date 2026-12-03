package br.edu.ucsal.clima.reservas;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Integração por API com o serviço de Estações (clima-estacoes-service).
 * O status da estação nunca é lido ou gravado direto no banco: tudo passa por
 * GET /api/v1/estacoes/{id} e PATCH /api/v1/estacoes/{id}/status, repassando o JWT do usuário.
 * Se o serviço estiver fora do ar, a operação é recusada (falha fechada).
 */
@Component
public class EstacoesClient {

    private final RestClient client;

    public EstacoesClient(RestClient.Builder builder, @Value("${app.estacoes.base-url}") String baseUrl) {
        JdkClientHttpRequestFactory fabrica = new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        fabrica.setReadTimeout(Duration.ofSeconds(10));
        this.client = builder.clone().baseUrl(baseUrl).requestFactory(fabrica).build();
    }

    /** Status operacional atual: DISPONIVEL, INDISPONIVEL, MANUTENCAO ou INATIVA. */
    public String status(UUID estacaoId, String token) {
        try {
            Map<?, ?> estacao = client.get().uri("/api/v1/estacoes/{id}", estacaoId)
                .header(HttpHeaders.AUTHORIZATION, token)
                .retrieve().body(Map.class);
            Object status = estacao == null ? null : estacao.get("status");
            if (status == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "O serviço de Estações respondeu sem o status da estação");
            }
            return status.toString();
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Estação não encontrada no serviço de Estações");
        } catch (HttpStatusCodeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "O serviço de Estações recusou a consulta (HTTP " + e.getStatusCode().value() + ")");
        } catch (RestClientException e) {
            throw indisponivel();
        }
    }

    public void alterarStatus(UUID estacaoId, String novoStatus, String token) {
        try {
            client.patch().uri("/api/v1/estacoes/{id}/status", estacaoId)
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", novoStatus))
                .retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Estação não encontrada no serviço de Estações");
        } catch (HttpStatusCodeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "O serviço de Estações recusou a alteração de status (HTTP " + e.getStatusCode().value() + ")");
        } catch (RestClientException e) {
            throw indisponivel();
        }
    }

    private static ResponseStatusException indisponivel() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
            "Serviço de Estações indisponível; a operação não foi realizada. Tente novamente.");
    }
}
