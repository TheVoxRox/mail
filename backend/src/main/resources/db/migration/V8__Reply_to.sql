-- =====================================================================
-- V8 — Where a message asks its replies to go.
--
-- The addresses of the Reply-To header, when they are not simply the
-- sender's: a web form sends in its own name and names the customer
-- there, a mailing list names the list. The sync reads them with the
-- rest of the header (MessageFetcher) and a reply is addressed to them
-- instead of the sender (MailDraftService; docs/DECISIONS.md, "A reply
-- goes to the message's Reply-To").
--
-- addresses holds bare addresses joined with ", ", without the names: a
-- reply uses nothing else.
--
-- A table of its own rather than a column on messages, as
-- message_protection is (V4): ALTER TABLE ADD COLUMN appends, behind the
-- cached body (MessagesColumnOrderTest), and only the reply reads it. A
-- row exists only for a message that has such a Reply-To, and goes with
-- its message (ON DELETE CASCADE).
--
-- Messages stored before this migration have no row, and a reply to one
-- goes to its sender, as it did: the sync never reads the header of a
-- stored message again.
-- =====================================================================
CREATE TABLE message_reply_to (
    message_id INTEGER PRIMARY KEY,
    addresses  TEXT    NOT NULL,
    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
);
