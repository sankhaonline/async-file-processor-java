package com.aig.fileprocessor;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

import static org.mockito.Mockito.mockStatic;

class ApiApplicationTest {

    @Test
    void mainDelegatesToSpringApplication() {
        String[] args = {"--spring.profiles.active=test"};

        try (var springApplication = mockStatic(SpringApplication.class)) {
            ApiApplication.main(args);

            springApplication.verify(
                    () -> SpringApplication.run(ApiApplication.class, args));
        }
    }
}
