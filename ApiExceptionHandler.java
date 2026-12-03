package br.edu.ucsal.clima.reservas;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

/** Devolve erros de regra de negócio em JSON com a mensagem, para o cliente saber o motivo da recusa. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, Object>> regra(ResponseStatusException e) {
        return corpo(e.getStatusCode(), e.getReason());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> corpoInvalido(HttpMessageNotReadableException e) {
        return corpo(HttpStatus.BAD_REQUEST, "Corpo da requisição inválido ou ausente");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, Object>> parametroInvalido(MethodArgumentTypeMismatchException e) {
        return corpo(HttpStatus.BAD_REQUEST, "Parâmetro inválido: " + e.getName());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ResponseEntity<Map<String, Object>> parametroAusente(MissingServletRequestParameterException e) {
        return corpo(HttpStatus.BAD_REQUEST, "Parâmetro obrigatório: " + e.getParameterName());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<Map<String, Object>> cabecalhoAusente(MissingRequestHeaderException e) {
        return corpo(HttpStatus.UNAUTHORIZED, "Cabeçalho obrigatório: " + e.getHeaderName());
    }

    static ResponseEntity<Map<String, Object>> corpo(HttpStatusCode status, String mensagem) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        HttpStatus conhecido = HttpStatus.resolve(status.value());
        body.put("erro", conhecido == null ? "" : conhecido.getReasonPhrase());
        body.put("mensagem", mensagem);
        body.put("momento", OffsetDateTime.now().toString());
        return ResponseEntity.status(status).body(body);
    }
}
