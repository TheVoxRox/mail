-- =====================================================================
-- V9 — A stored body that is not the whole message.
--
-- A text of a message that is too large or cannot be decoded is left out,
-- or its plain form stands in for it, and the rest is shown and stored
-- (MimePartExtractor). A row here says that the body stored for the message
-- is such a one: the reader is told, and a draft is not opened for editing,
-- since saving it would write over text the app never read
-- (docs/DECISIONS.md, "A draft whose text the app cannot show is not opened
-- for editing").
--
-- A table of its own rather than a column on messages, as
-- message_protection is (V4): ALTER TABLE ADD COLUMN appends, behind the
-- cached body (MessagesColumnOrderTest). A row exists only for a message
-- with such a body, and goes with it (ON DELETE CASCADE).
--
-- A body stored before this migration has no row, and nothing says of it
-- whether it is whole: a stored body is never read from the server again.
-- =====================================================================
CREATE TABLE message_incomplete_body (
    message_id INTEGER PRIMARY KEY,
    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
);
