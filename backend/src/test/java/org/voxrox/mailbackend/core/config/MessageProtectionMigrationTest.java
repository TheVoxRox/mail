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
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code V4__Message_protection} over a V3 database that already holds
 * messages: the signed ones the sync stored before V4, with their signature
 * among the attachments, are labelled and lose that row and the paperclip, and
 * nothing else is touched. Plain Flyway over the shipped location, as
 * {@link FoldKeysAndStripTextMigrationTest} runs V2.
 */
class MessageProtectionMigrationTest {

    @Test
    @DisplayName("V4 labels the signed messages already stored and takes their signature out of the attachments")
    void labelsTheSignedMessagesAlreadyThere(@TempDir Path tempDir) throws SQLException {
        String url = "jdbc:sqlite:" + tempDir.resolve("v3.db");
        flyway(url).target("3").load().migrate();

        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO accounts (id, email, imap_host, imap_port, smtp_host, smtp_port) "
                    + "VALUES (1, 'me@example.com', 'imap.example.com', 993, 'smtp.example.com', 465)");
            statement.execute("INSERT INTO messages (id, stable_id, account_id, folder_name, uid, uid_validity, "
                    + "received_at, has_attachments) VALUES "
                    + "(1, 's1', 1, 'INBOX', 1, 1, '2026-12-01 10:00:00', 1), "
                    + "(2, 's2', 1, 'INBOX', 2, 1, '2026-12-01 10:00:00', 1), "
                    + "(3, 's3', 1, 'INBOX', 3, 1, '2026-12-01 10:00:00', 1), "
                    + "(4, 's4', 1, 'INBOX', 4, 1, '2026-12-01 10:00:00', 1), "
                    + "(5, 's5', 1, 'INBOX', 5, 1, '2026-12-01 10:00:00', 1), "
                    + "(6, 's6', 1, 'INBOX', 6, 1, '2026-12-01 10:00:00', 1)");
            statement.execute("INSERT INTO attachments (message_id, part_path, file_name, content_type, size) VALUES "
                    // 1: Outlook's clear-signed S/MIME with nothing else attached.
                    + "(1, '2', 'smime.p7s', 'application/x-pkcs7-signature', 5000), "
                    // 2: signed with a PDF inside the signed content.
                    + "(2, '1.2', 'smlouva.pdf', 'application/pdf', 90000), "
                    + "(2, '2', 'smime.p7s', 'application/pkcs7-signature', 5000), "
                    // 3: PGP/MIME signature.
                    + "(3, '2', 'OpenPGP_signature.asc', 'application/pgp-signature', 600), "
                    // 4: a detached signature beside a document at the top level: not the shape
                    // of a signed message, left alone.
                    + "(4, '2', 'smlouva.pdf', 'application/pdf', 90000), "
                    + "(4, '3', 'smlouva.pdf.p7s', 'application/pkcs7-signature', 5000), "
                    // 5: a signature file at part 2 beside another top-level attachment.
                    + "(5, '2', 'smime.p7s', 'application/pkcs7-signature', 5000), "
                    + "(5, '3', 'notes.txt', 'text/plain', 100), "
                    // 6: an ordinary attachment.
                    + "(6, '2', 'photo.jpg', 'image/jpeg', 40000)");
        }

        MigrateResult result = flyway(url).target("4").load().migrate();
        assertThat(result.migrationsExecuted).isEqualTo(1);

        try (Connection connection = DriverManager.getConnection(url)) {
            assertThat(rows(connection, "SELECT message_id, kind FROM message_protection ORDER BY message_id"))
                    .containsExactly(List.of("1", "SMIME_SIGNED"), List.of("2", "SMIME_SIGNED"),
                            List.of("3", "OPENPGP_SIGNED"));
            assertThat(rows(connection, "SELECT message_id, file_name FROM attachments ORDER BY message_id, part_path"))
                    .containsExactly(List.of("2", "smlouva.pdf"), List.of("4", "smlouva.pdf"),
                            List.of("4", "smlouva.pdf.p7s"), List.of("5", "smime.p7s"), List.of("5", "notes.txt"),
                            List.of("6", "photo.jpg"));
            assertThat(rows(connection, "SELECT id, has_attachments FROM messages ORDER BY id")).containsExactly(
                    List.of("1", "0"), List.of("2", "1"), List.of("3", "0"), List.of("4", "1"), List.of("5", "1"),
                    List.of("6", "1"));
        }
    }

    @Test
    @DisplayName("A message's protection goes with the message")
    void protectionGoesWithItsMessage(@TempDir Path tempDir) throws SQLException {
        String url = "jdbc:sqlite:" + tempDir.resolve("v4.db");
        flyway(url).target("4").load().migrate();

        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("INSERT INTO accounts (id, email, imap_host, imap_port, smtp_host, smtp_port) "
                    + "VALUES (1, 'me@example.com', 'imap.example.com', 993, 'smtp.example.com', 465)");
            statement.execute("INSERT INTO messages (id, stable_id, account_id, folder_name, uid, uid_validity, "
                    + "received_at) VALUES (1, 's1', 1, 'INBOX', 1, 1, '2026-12-01 10:00:00')");
            statement.execute("INSERT INTO message_protection (message_id, kind) VALUES (1, 'SMIME_ENCRYPTED')");
            statement.execute("DELETE FROM messages WHERE id = 1");

            assertThat(rows(connection, "SELECT message_id FROM message_protection")).isEmpty();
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
