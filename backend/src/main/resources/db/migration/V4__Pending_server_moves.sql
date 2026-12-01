-- =====================================================================
-- V4 — Moves and deletes the server has not carried out yet (#1063).
--
-- A move, a delete (a move to the trash) or a delete inside the trash
-- removes the message's local row first and asks the server after it. A
-- row here says that the second half has not happened: written in the
-- transaction that deletes the message row, deleted once the server has
-- carried it out or the message is no longer where it was. The folder's
-- next sync carries out every row still here before it reads the folder,
-- and no download inserts a message that has one, so a write that failed
-- is retried instead of being undone by the re-download of the message or
-- left behind with the message gone here and still on the server.
--
-- It cannot hang off the message row as pending_flag_writes does (V3):
-- that row is the first thing the user's action deletes. So it names the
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
-- No new data: the folder names, the UID and the flag values are what
-- messages holds for the row this replaces. The rows go with their
-- account.
-- =====================================================================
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
