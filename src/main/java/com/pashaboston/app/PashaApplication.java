package com.pashaboston.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * PASHA Boston Venue Manager.
 * Run with:  mvn spring-boot:run   then open http://localhost:8080
 */
@SpringBootApplication
public class PashaApplication {
    public static void main(String[] args) {
        SpringApplication.run(PashaApplication.class, args);
    }
}
