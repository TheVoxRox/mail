-- =====================================================================
-- V7 — Mail the user moved is not announced as new mail.
--
-- A message moved into the Inbox gets a new UID there, so the next sync
-- downloads it like any mail that has just come, and the app announced it
-- to the user who had moved it a moment before.
--
-- A row here says that the user moved a message into a folder whose new
-- mail is announced (FolderRole.deliversNewMail), and that the folder's
-- sync has not met it yet. It is written in the transaction that records
-- the move in pending_server_moves and deletes the message row, and it goes
-- when a sync of the folder has downloaded the message, or has run after
-- the move ended without meeting it. So the table is empty nearly always.
--
-- The message is told by its Message-ID: the UID it will have is the
-- server's to give, and no answer that names it is sure to come. move_id is
-- the id of the row in pending_server_moves. It is no foreign key, because
-- that row goes as soon as the server has carried the move out, which is
-- before the sync that needs this one.
--
-- No new data: the folder's name and the Message-ID are what messages held
-- for the row the move deleted. The rows go with their account.
-- =====================================================================
CREATE TABLE expected_arrivals (
    move_id     INTEGER      PRIMARY KEY,
    account_id  INTEGER      NOT NULL,
    folder_name VARCHAR(255) NOT NULL,
    message_id  VARCHAR(255) NOT NULL,
    FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
);

CREATE INDEX idx_expected_arrivals_folder ON expected_arrivals (account_id, folder_name);
