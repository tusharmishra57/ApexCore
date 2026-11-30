package com.apex;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("dev")
class ApexCoreApplicationTests {

    @Test
    void contextLoads() {
        // This test simply verifies that the Spring context can start up successfully.
        // It will fail if the Neon PostgreSQL database connection is invalid 
        // or if schema.sql contains syntax errors.
    }

}
