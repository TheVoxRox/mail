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
 * {@code V6__Attachment_name_search} over a V5 database that already holds
 * attachments: their names are in the index at once, without another download,
 * and later writes keep it in step with the table. Plain Flyway over the
 * shipped location, as {@link MessageProtectionMigrationTest} runs V4.
 */
class AttachmentNameSearchMigrationTest {

    @Test
    @DisplayName("V6 indexes the names already stored and follows a rename, a delete and a deleted account")
    void indexesTheAttachmentsAlreadyThere(@TempDir Path tempDir) throws SQLException {
        String url = "jdbc:sqlite:" + tempDir.resolve("v5.db");
        flyway(url).target("5").load().migrate();
        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO accounts (id, email, imap_host, imap_port, smtp_host, smtp_port) "
                    + "VALUES (1, 'me@example.com', 'imap.example.com', 993, 'smtp.example.com', 465)");
            statement.execute("INSERT INTO messages (id, stable_id, account_id, folder_name, uid, uid_validity, "
                    + "received_at) VALUES (1, 's1', 1, 'INBOX', 1, 1, '2026-12-01 10:00:00'), "
                    + "(2, 's2', 1, 'INBOX', 2, 1, '2026-12-01 10:00:00')");
            statement.execute("INSERT INTO attachments (id, message_id, part_path, file_name, content_type) VALUES "
                    + "(1, 1, '2', 'faktura.pdf', 'application/pdf'), (2, 1, '3', 'image001.png', 'image/png'), "
                    + "(3, 2, '2', 'smlouva.pdf', NULL)");
        }

        flyway(url).target("6").load().migrate();

        try (Connection connection = DriverManager.getConnection(url);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            assertThat(matches(connection, "pdf")).containsExactly(1L, 3L);
            assertThat(matches(connection, "png OR image001")).isEmpty();

            // Into the rule and out of it: the index follows what attachment_names says.
            statement.execute("UPDATE attachments SET file_name = 'logo.png' WHERE id = 2");
            assertThat(matches(connection, "logo")).containsExactly(2L);
            statement.execute("UPDATE attachments SET file_name = 'image002.png' WHERE id = 2");
            assertThat(matches(connection, "logo OR image002")).isEmpty();
            checkIntegrity(statement);

            statement.execute("DELETE FROM attachments WHERE id = 1");
            assertThat(matches(connection, "pdf")).containsExactly(3L);
            statement.execute("DELETE FROM accounts WHERE id = 1");
            assertThat(matches(connection, "pdf")).isEmpty();
            checkIntegrity(statement);
        }
    }

    /** Fails when the index and its content view no longer say the same. */
    private static void checkIntegrity(Statement statement) throws SQLException {
        statement.execute("INSERT INTO attachment_search(attachment_search, rank) VALUES('integrity-check', 1)");
    }

    private static List<Long> matches(Connection connection, String query) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet rs = statement
                        .executeQuery("SELECT rowid FROM attachment_search WHERE attachment_search MATCH '" + query
                                + "' ORDER BY rowid")) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    private static FluentConfiguration flyway(String url) {
        return Flyway.configure().dataSource(url, null, null).locations("classpath:db/migration");
    }
}
