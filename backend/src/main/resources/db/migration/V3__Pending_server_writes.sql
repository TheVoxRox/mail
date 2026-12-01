-- =====================================================================
-- V3 — What the user did that the server has not taken yet (#1063).
--
-- The user's change is written here first and to the server after it, so
-- an outage meets only the server half. A row in either table says that
-- the second half has not happened. The folder's next sync carries out
-- every row still here before it reads the folder, so a write that failed
-- is retried instead of being undone by the server's state or left
-- behind for good.
--
-- No new data: every column names, or qualifies, what messages holds for
-- the message concerned. Both tables hold a row only while a write waits,
-- so they are empty nearly always.
-- =====================================================================

-- ---------------------------------------------------------------------
-- pending_flag_writes — flag changes the server has not stored yet.
--
-- A row says the server has not stored one or more of the message's
-- flags: written together with the value the user chose, cleared once the
-- server has stored that value or refused it. The reconciliation leaves a
-- marked flag alone.
--
-- A table of its own rather than three columns on messages: ALTER TABLE
-- ADD COLUMN appends, behind the cached body, and every read of a column
-- there walks the body's overflow pages (MessagesColumnOrderTest).
--
-- Each column qualifies the flag of the same name on the message. The row
-- goes with its message (ON DELETE CASCADE).
-- ---------------------------------------------------------------------
CREATE TABLE pending_flag_writes (
    message_id       INTEGER PRIMARY KEY,
    seen_pending     BOOLEAN NOT NULL DEFAULT 0,
    flagged_pending  BOOLEAN NOT NULL DEFAULT 0,
    answered_pending BOOLEAN NOT NULL DEFAULT 0,
    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------
-- pending_server_moves — moves and deletes the server has not carried
-- out yet.
--
-- A move, a delete (a move to the trash) or a delete inside the trash
-- removes the message's local row first. A row here is written in the
-- transaction that deletes it, and deleted once the server has carried the
-- action out or the message is no longer where it was. No download inserts
-- a message that has one, so the re-download of the message cannot undo
-- the action meanwhile.
--
-- It cannot hang off the message row as pending_flag_writes does: that
-- row is the first thing the user's action deletes. So it names the
-- message the way the server does, by folder, UIDVALIDITY and UID.
--
-- target_folder is NULL for a delete inside the trash, which expunges.
-- refused is set when the server answered no (the target is gone, the
-- folder is read-only, the command was refused): the message stays where
-- it is, and the folder's next sync downloads it back, then deletes the
-- row. copy_uid_validity and copy_uid_next hold the target's UIDVALIDITY
-- and UIDNEXT before the first COPY of a server without MOVE, so a retry
-- after a COPY whose answer was lost can tell whether the copy landed.
--
-- waiting_seen, waiting_flagged and waiting_answered hold the value of a
-- flag the user changed that the server had not stored yet when the user
-- moved the message, NULL where none waited. Its mark in
-- pending_flag_writes goes with the message row, so the move would
-- otherwise carry the message to its target without the change, and an
-- outage that delays the move would lose it. Every attempt at the move
-- stores them first.
--
-- The folder names, the UID and the flag values are what messages holds
-- for the row this replaces. The rows go with their account.
-- ---------------------------------------------------------------------
CREATE TABLE pending_server_moves (
    id                INTEGER       PRIMARY KEY AUTOINCREMENT,
    account_id        INTEGER       NOT NULL,
    folder_name       VARCHAR(255)  NOT NULL,
    uid_validity      INTEGER       NOT NULL,
    uid               INTEGER       NOT NULL,
    target_folder     VARCHAR(255),
    refused           BOOLEAN       NOT NULL DEFAULT 0,
    copy_uid_validity INTEGER,
    copy_uid_next     INTEGER,
    waiting_seen      BOOLEAN,
    waiting_flagged   BOOLEAN,
    waiting_answered  BOOLEAN,
    CONSTRAINT uk_pending_server_moves UNIQUE (account_id, folder_name, uid_validity, uid),
    FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
);
