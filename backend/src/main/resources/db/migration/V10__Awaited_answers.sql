-- =====================================================================
-- V10 — A message answered while it was on its way between folders.
--
-- A reply marks the message it answers. A message the user moved or deleted
-- before the reply went out has no row at that moment: the move deletes it,
-- and the message comes back with the next sync of its new folder, as any
-- message downloaded there does. Nothing marked it then, here or on the
-- server.
--
-- A row here says that a reply to the message has gone out and that no
-- folder held the message at the time. The sync that downloads the message
-- marks it and deletes the row. One for a message that never comes, because
-- it was deleted for good, goes with a later answer once it is old enough
-- (AwaitedAnswers).
--
-- No new data: the Message-ID is what messages held for the row the move
-- deleted. The rows go with the account the reply was sent from.
-- =====================================================================
CREATE TABLE awaited_answers (
    message_id  VARCHAR(255) PRIMARY KEY,
    account_id  INTEGER      NOT NULL,
    answered_at INTEGER      NOT NULL,
    FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
);

CREATE INDEX idx_awaited_answers_account ON awaited_answers (account_id);
