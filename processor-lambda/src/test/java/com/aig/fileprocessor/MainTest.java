package com.aig.fileprocessor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class MainTest {

    @Test
    void mainCanBeInvokedWithoutLaunchingExternalInfrastructure() {
        assertDoesNotThrow(() -> Main.main(new String[0]));
    }
}
