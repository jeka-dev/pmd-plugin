package org.example.greeting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GreetingTest {

    @Test
    void of_blankName_greetsTheWorld() {
        assertEquals("Hello world!", Greeting.of(" "));
    }

    @Test
    void of_name_greetsTheName() {
        assertEquals("Hello JeKa!", Greeting.of(" JeKa "));
    }

}
