package com.smartintrusion.config;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Converts the URI format Render provides (postgresql://user:pass@host:port/db)
 * into a JDBC URL plus credentials.
 */
public final class PostgresUrlParser {

    public record Credentials(String jdbcUrl, String username, String password) {}

    private PostgresUrlParser() {
    }

    public static Credentials parse(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }

        String url = rawUrl.trim();
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("postgres://") && !lower.startsWith("postgresql://")) {
            return null;
        }

        String remainder = url.substring(url.indexOf("://") + 3);

        int at = remainder.lastIndexOf('@');
        if (at <= 0) {
            throw new IllegalArgumentException("DATABASE_URL must include credentials (user:password@host)");
        }

        String userInfo = remainder.substring(0, at);
        String hostAndDatabase = remainder.substring(at + 1);

        int colon = userInfo.indexOf(':');
        String username = percentDecode(colon >= 0 ? userInfo.substring(0, colon) : userInfo);
        String password = colon >= 0 ? percentDecode(userInfo.substring(colon + 1)) : "";

        int slash = hostAndDatabase.indexOf('/');
        String hostAndPort = slash >= 0 ? hostAndDatabase.substring(0, slash) : hostAndDatabase;
        String database = slash >= 0 ? hostAndDatabase.substring(slash + 1) : "";

        int query = database.indexOf('?');
        if (query >= 0) {
            database = database.substring(0, query);
        }

        int hostColon = hostAndPort.lastIndexOf(':');
        String host = hostColon >= 0 ? hostAndPort.substring(0, hostColon) : hostAndPort;
        String port = hostColon >= 0 ? hostAndPort.substring(hostColon + 1) : "5432";

        if (host.isBlank() || database.isBlank()) {
            throw new IllegalArgumentException("DATABASE_URL must include a host and database name");
        }

        String jdbcUrl = "jdbc:postgresql://" + host + ":" + port + "/" + database;
        return new Credentials(jdbcUrl, username, password);
    }

    private static String percentDecode(String value) {
        try {
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return value;
        }
    }
}
