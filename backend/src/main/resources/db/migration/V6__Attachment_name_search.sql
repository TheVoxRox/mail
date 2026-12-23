-- =====================================================================
-- V6 — Search finds a message by the name of its attachment (#1129).
--
-- An index of its own, beside message_search, rather than a column on
-- messages: ALTER TABLE ADD COLUMN appends, behind the cached body
-- (MessagesColumnOrderTest), and the names already have a table. The rowid
-- is attachments.id; the search joins it to message_id
-- (MessageRepository.fullTextSearchIds).
--
-- attachment_names says which names are searched: all but those a mail
-- program made up for a picture inside the text, such as a logo in a
-- signature. Outlook writes image001.png, Outlook on the web
-- Outlook-x1y2z3w4.png. Nobody knows such a name to search for it, and they
-- would answer a search for "image" with half the mailbox. Whether the part
-- was sent as inline does not decide: Apple Mail sends an attached photo
-- that way too, under the name the user gave it.
--
-- After "outlook-" the name has to look made up: exactly eight letters and
-- digits, both among them, and then the extension. outlook-chyba.png,
-- outlook-2026.png and outlook-verze2.png are names a person gives. A made-up
-- name that happens to hold no digit is found, which is the smaller fault.
--
-- The view is the index's content table, so the rule stands in one place and
-- an FTS5 'rebuild' or 'integrity-check' follows it.
-- =====================================================================
CREATE VIEW attachment_names AS
SELECT id, file_name
  FROM attachments
 WHERE NOT (coalesce(content_type, '') LIKE 'image/%'
            AND (lower(file_name) GLOB 'image[0-9][0-9][0-9].*'
                 OR (lower(file_name) GLOB 'outlook-[a-z0-9][a-z0-9][a-z0-9][a-z0-9][a-z0-9][a-z0-9][a-z0-9][a-z0-9].*'
                     AND lower(file_name) GLOB 'outlook-*[a-z]*.*'
                     AND lower(file_name) GLOB 'outlook-*[0-9]*.*'
                     AND lower(file_name) NOT GLOB 'outlook-*.*.*')));

CREATE VIRTUAL TABLE attachment_search USING fts5(
    file_name,
    content='attachment_names',
    content_rowid='id'
);

CREATE TRIGGER attachments_ai AFTER INSERT ON attachments BEGIN
    INSERT INTO attachment_search(rowid, file_name)
    SELECT id, file_name FROM attachment_names WHERE id = new.id;
END;

-- BEFORE, not AFTER: the entry is removed with the values it was made from
-- (FTS5 contract), and those are read through the view while the row is still
-- there. A row that goes with its message (ON DELETE CASCADE) fires it too.
CREATE TRIGGER attachments_bd BEFORE DELETE ON attachments BEGIN
    INSERT INTO attachment_search(attachment_search, rowid, file_name)
    SELECT 'delete', id, file_name FROM attachment_names WHERE id = old.id;
END;

-- The application never changes a stored attachment; these keep the index
-- right if something does.
CREATE TRIGGER attachments_bu BEFORE UPDATE ON attachments BEGIN
    INSERT INTO attachment_search(attachment_search, rowid, file_name)
    SELECT 'delete', id, file_name FROM attachment_names WHERE id = old.id;
END;

CREATE TRIGGER attachments_au AFTER UPDATE ON attachments BEGIN
    INSERT INTO attachment_search(rowid, file_name)
    SELECT id, file_name FROM attachment_names WHERE id = new.id;
END;

-- The attachments of the messages already stored.
INSERT INTO attachment_search(attachment_search) VALUES ('rebuild');
