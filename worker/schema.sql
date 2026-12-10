-- Storage for the licence API on D1.
--
-- One table, because the API is document-shaped: the handlers were written against Firestore
-- documents and they keep that shape (see src/db.js for why). Each document is stored whole as
-- JSON, keyed by collection and id, which is exactly the access pattern every route uses:
-- fetch one licence by its token hash, list the newest licences, find a licence by requestId.
--
-- A relational schema would be tidier to read and would need every handler rewritten to SQL,
-- including the eleven hundred lines of Telegram channel handling that has nothing to do with
-- storage. The contract with the app is what has to survive this port, so the storage keeps the
-- shape the contract already has.

CREATE TABLE IF NOT EXISTS docs (
  collection    TEXT    NOT NULL,
  doc_id        TEXT    NOT NULL,
  body          TEXT    NOT NULL,
  updated_at_ms INTEGER NOT NULL,
  PRIMARY KEY (collection, doc_id)
) WITHOUT ROWID;

-- The licences list is ordered by createdAtMs, which is inside the document, so this index only
-- narrows to the collection. That is enough: a shop network has hundreds of licences, not
-- millions, and D1 scans a few hundred JSON rows in well under a millisecond.
CREATE INDEX IF NOT EXISTS docs_collection ON docs (collection);
