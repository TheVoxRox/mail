-- =====================================================================
-- V3 — Flag changes the server has not stored yet (#1063).
--
-- A flag the user changes is written to its message row first and to the
-- server after it. A row here says that the second half has not happened
-- for one or more of that message's flags: written together with the value
-- the user chose, cleared once the server has stored that value or refused
-- it. The folder's next sync writes every flag still marked here before it
-- reads the server's flags, and its reconciliation leaves a marked flag
-- alone, so a write that failed is retried instead of being undone by the
-- server's older value or left behind for good.
--
-- A table of its own rather than three columns on messages: ALTER TABLE
-- ADD COLUMN appends, behind the cached body, and every read of a column
-- there walks the body's overflow pages (MessagesColumnOrderTest). The
-- table holds a row only while a write waits, so it is empty nearly always.
--
-- No new data: each column qualifies the flag of the same name on the
-- message. The row goes with its message (ON DELETE CASCADE).
-- =====================================================================
CREATE TABLE pending_flag_writes (
    message_id       INTEGER PRIMARY KEY,
    seen_pending     BOOLEAN NOT NULL DEFAULT 0,
    flagged_pending  BOOLEAN NOT NULL DEFAULT 0,
    answered_pending BOOLEAN NOT NULL DEFAULT 0,
    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
);
