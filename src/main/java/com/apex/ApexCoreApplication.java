package com.apex;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * ApexCore Platform Entry Point.
 *
 * Bootstraps the In-Memory Trading Engine, ACID Ledger,
 * and NLP Forecast Bridge on Java 21 Virtual Threads.
 */
@SpringBootApplication
public class ApexCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApexCoreApplication.class, args);
    }
}
