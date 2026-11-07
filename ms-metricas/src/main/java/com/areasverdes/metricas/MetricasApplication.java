package com.areasverdes.metricas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MetricasApplication {

    public static void main(String[] args) {
        SpringApplication.run(MetricasApplication.class, args);
    }
}
