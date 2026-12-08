-- =====================================================================
-- V4 — How a message is signed or encrypted.
--
-- The sync reads it from the message's MIME structure
-- (MimePartExtractor.protectionOf), and the reading pane says it: a
-- signed message is labelled signed, and an encrypted one shows a
-- sentence where the body it cannot show would be. The app verifies no
-- signature and decrypts nothing (docs/DECISIONS.md, "Signed mail is
-- labelled, not verified").
--
-- A table of its own rather than a column on messages: ALTER TABLE ADD
-- COLUMN appends, behind the cached body (MessagesColumnOrderTest), and
-- few messages are signed or encrypted, so a row exists only for those.
-- kind is the name of a MessageProtection constant other than NONE. The
-- row goes with its message (ON DELETE CASCADE).
-- =====================================================================
CREATE TABLE message_protection (
    message_id INTEGER     PRIMARY KEY,
    kind       VARCHAR(32) NOT NULL,
    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------
-- Signed messages stored before this migration.
--
-- Until now the signature of a signed message was stored as one of its
-- attachments, and the message carried the paperclip. The sync never
-- reads a stored message's structure again, so those messages are told
-- here by the row their signature left: at part path 2, of a signature
-- type, with every other attachment of the message under part 1. That is
-- the shape a top-level multipart/signed leaves, its content being part 1
-- and its signature part 2 and nothing else. The one other shape that
-- matches is a body with a lone signature file attached beside it, and
-- that is labelled signed too. A signature sent without a file name left
-- no row, and its message stays unlabelled.
--
-- Encrypted messages are not told apart here: a stored row does not say
-- whether an S/MIME part is encrypted. Opening one shows the sentence all
-- the same, read from the structure on the server
-- (MailContentService).
-- ---------------------------------------------------------------------
INSERT OR IGNORE INTO message_protection (message_id, kind)
SELECT a.message_id,
       CASE WHEN lower(a.content_type) = 'application/pgp-signature'
            THEN 'OPENPGP_SIGNED'
            ELSE 'SMIME_SIGNED' END
  FROM attachments a
 WHERE a.part_path = '2'
   AND lower(a.content_type) IN ('application/pkcs7-signature',
                                 'application/x-pkcs7-signature',
                                 'application/pgp-signature')
   AND NOT EXISTS (SELECT 1
                     FROM attachments o
                    WHERE o.message_id = a.message_id
                      AND o.id <> a.id
                      AND o.part_path NOT LIKE '1.%');

-- The signature is no longer an attachment of these messages: the sync
-- leaves it out of a newly stored one the same way.
DELETE FROM attachments
 WHERE part_path = '2'
   AND lower(content_type) IN ('application/pkcs7-signature',
                               'application/x-pkcs7-signature',
                               'application/pgp-signature')
   AND message_id IN (SELECT message_id FROM message_protection);

-- And the paperclip goes with it where the signature was all there was.
UPDATE messages
   SET has_attachments = 0
 WHERE id IN (SELECT message_id FROM message_protection)
   AND NOT EXISTS (SELECT 1 FROM attachments a WHERE a.message_id = messages.id);
