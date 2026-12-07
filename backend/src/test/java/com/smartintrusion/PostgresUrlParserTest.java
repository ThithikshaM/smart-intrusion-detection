package com.smartintrusion;

import com.smartintrusion.config.PostgresUrlParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PostgresUrlParserTest {

    @Test
    void convertsRenderUrlToJdbc() {
        PostgresUrlParser.Credentials creds = PostgresUrlParser.parse(
                "postgresql://intrusion_user:secret123@dpg-abc-a:5432/smart_intrusion_db");

        assertNotNull(creds);
        assertEquals("jdbc:postgresql://dpg-abc-a:5432/smart_intrusion_db", creds.jdbcUrl());
        assertEquals("intrusion_user", creds.username());
        assertEquals("secret123", creds.password());
    }

    @Test
    void supportsPostgresSchemeAndDefaultPort() {
        PostgresUrlParser.Credentials creds = PostgresUrlParser.parse(
                "postgres://user:p%40ss@db-host/smart_intrusion_db?sslmode=require");

        assertNotNull(creds);
        assertEquals("jdbc:postgresql://db-host:5432/smart_intrusion_db", creds.jdbcUrl());
        assertEquals("p@ss", creds.password());
    }

    @Test
    void returnsNullForNonPostgresUrls() {
        assertNull(PostgresUrlParser.parse("jdbc:mysql://localhost:3306/db"));
        assertNull(PostgresUrlParser.parse(""));
        assertNull(PostgresUrlParser.parse(null));
    }

    @Test
    void rejectsUrlWithoutCredentials() {
        assertThrows(IllegalArgumentException.class,
                () -> PostgresUrlParser.parse("postgresql://db-host:5432/smart_intrusion_db"));
    }
}
