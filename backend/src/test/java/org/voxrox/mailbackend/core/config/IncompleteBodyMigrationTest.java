package org.voxrox.mailbackend.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code V9__Incomplete_body} over a V8 database that already holds a stored
 * body. Plain Flyway over the shipped location, as
 * {@link MessageProtectionMigrationTest} runs V4.
 */
class IncompleteBodyMigrationTest {

    @Test
    @DisplayName("V9 marks no body already stored, and a mark goes with its message")
    void marksNothingAndGoesWithItsMessage(@TempDir Path tempDir) throws SQLException {
        String url = "jdbc:sqlite:" + tempDir.resolve("v8.db");
        flyway(url).target("8").load().migrate();
        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO accounts (id, email, imap_host, imap_port, smtp_host, smtp_port) "
                    + "VALUES (1, 'me@example.com', 'imap.example.com', 993, 'smtp.example.com', 465)");
            statement.execute("INSERT INTO messages (id, stable_id, account_id, folder_name, uid, uid_validity, "
                    + "received_at, content) VALUES (1, 's1', 1, 'INBOX', 1, 1, '2026-12-01 10:00:00', 'one'), "
                    + "(2, 's2', 1, 'INBOX', 2, 1, '2026-12-01 10:00:00', 'two')");
        }

        flyway(url).target("9").load().migrate();

        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            assertThat(rows(connection, "SELECT message_id FROM message_incomplete_body")).isEmpty();
            assertThat(rows(connection, "SELECT id, content FROM messages ORDER BY id"))
                    .containsExactly(List.of("1", "one"), List.of("2", "two"));

            statement.execute("INSERT INTO message_incomplete_body (message_id) VALUES (1), (2)");
            statement.execute("DELETE FROM messages WHERE id = 1");
            assertThat(rows(connection, "SELECT message_id FROM message_incomplete_body"))
                    .containsExactly(List.of("2"));

            statement.execute("DELETE FROM accounts WHERE id = 1");
            assertThat(rows(connection, "SELECT message_id FROM message_incomplete_body")).isEmpty();
        }
    }

    private static FluentConfiguration flyway(String url) {
        return Flyway.configure().dataSource(url, null, null).locations("classpath:db/migration");
    }

    private static List<List<String>> rows(Connection connection, String sql) throws SQLException {
        List<List<String>> out = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    row.add(rs.getString(i));
                }
                out.add(row);
            }
        }
        return out;
    }
}
