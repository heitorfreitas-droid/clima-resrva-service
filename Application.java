package br.edu.ucsal.clima.reservas;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@EnableDiscoveryClient
public class Application {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    /** Relógio injetável: permite testar as regras de data sem depender do dia em que o teste roda. */
    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }
}
