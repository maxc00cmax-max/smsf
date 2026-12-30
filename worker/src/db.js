"use strict";

// A document store over D1 that answers the same calls the handlers were written against.
//
// The licence API was written against Firestore and its handlers are the product: every route,
// every error string and every ordering rule lives in them, and they are covered by tests. D1 is
// SQL and the shape is documents, so this module keeps the document shape and stores each
// document as JSON in one table, rather than rewriting eleven hundred lines of handlers into SQL
// and hoping nothing changed on the way. The queries the handlers actually make are three:
// fetch a document by id, list the newest documents of a collection, and find a document by one
// field. All three are here.
//
// What is deliberately NOT here: an interactive transaction. Firestore gave the licence issue
// path a read-decide-write that no concurrent caller could interleave with, and D1 has no
// equivalent. The two places that relied on it now use single conditional statements instead -
// insertIfAbsent for the idempotency marker and bindDeviceIfUnbound for activation - which give
// the same guarantee in one round trip and cannot interleave at all.

const TABLE = "docs";

function encode(value) {
  // JSON.stringify already turns Date into an ISO string, which is what the TTL fields want.
  return JSON.stringify(value === undefined ? {} : value);
}

function decode(row) {
  if (!row) return null;
  try {
    return JSON.parse(row.body);
  } catch {
    return null;
  }
}

function changesOf(result) {
  if (!result) return 0;
  if (result.meta && typeof result.meta.changes === "number") return result.meta.changes;
  if (typeof result.changes === "number") return result.changes;
  return 0;
}

const FORBIDDEN_KEYS = new Set(["__proto__", "constructor", "prototype"]);

function clonePlain(value) {
  if (Array.isArray(value)) return value.map(clonePlain);
  if (value && typeof value === "object" && !(value instanceof Date)) {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      if (FORBIDDEN_KEYS.has(k)) continue;
      out[k] = clonePlain(v);
    }
    return out;
  }
  return value;
}

function applyDottedPatch(current, patch) {
  const out = clonePlain(current || {});
  if (!patch || typeof patch !== "object") return out;
  for (const [rawKey, value] of Object.entries(patch)) {
    if (!rawKey.includes(".")) {
      if (FORBIDDEN_KEYS.has(rawKey)) continue;
      out[rawKey] = clonePlain(value);
      continue;
    }
    const parts = rawKey.split(".");
    if (parts.some((p) => !p || FORBIDDEN_KEYS.has(p))) continue;
    let cursor = out;
    for (let i = 0; i < parts.length - 1; i++) {
      const seg = parts[i];
      if (!cursor[seg] || typeof cursor[seg] !== "object" || Array.isArray(cursor[seg])) {
        cursor[seg] = {};
      }
      cursor = cursor[seg];
    }
    cursor[parts[parts.length - 1]] = clonePlain(value);
  }
  return out;
}

function snapshot(data, id) {
  return {
    id,
    exists: data !== null,
    empty: data === null,
    data: () => data
  };
}

class DocRef {
  constructor(store, collection, id) {
    this.store = store;
    this.collection = collection;
    this.id = id;
  }

  async get() {
    const row = await this.store.d1
      .prepare(`SELECT body FROM ${TABLE} WHERE collection = ? AND doc_id = ?`)
      .bind(this.collection, this.id)
      .first();
    return snapshot(decode(row), this.id);
  }

  async set(data, options) {
    const merge = Boolean(options && options.merge);
    let body = data || {};
    if (merge) {
      const current = (await this.get()).data();
      body = { ...(current || {}), ...body };
    }
    await this.store.d1
      .prepare(
        `INSERT INTO ${TABLE} (collection, doc_id, body, updated_at_ms) VALUES (?, ?, ?, ?)
         ON CONFLICT(collection, doc_id) DO UPDATE SET body = excluded.body, updated_at_ms = excluded.updated_at_ms`
      )
      .bind(this.collection, this.id, encode(body), Date.now())
      .run();
  }

  async update(patch) {
    const current = (await this.get()).data();
    if (!current) throw new Error("no_document");
    await this.set(applyDottedPatch(current, patch || {}));
  }

  async delete() {
    await this.store.d1
      .prepare(`DELETE FROM ${TABLE} WHERE collection = ? AND doc_id = ?`)
      .bind(this.collection, this.id)
      .run();
  }
}

class Query {
  constructor(store, collection, options = {}) {
    this.store = store;
    this.collectionName = collection;
    this.options = options;
  }

  where(field, op, value) {
    if (op !== "==") throw new Error("only == is supported");
    return new Query(this.store, this.collectionName, { ...this.options, where: { field, value } });
  }

  orderBy(field, direction) {
    return new Query(this.store, this.collectionName, {
      ...this.options,
      order: { field, direction: direction === "desc" ? "DESC" : "ASC" }
    });
  }

  limit(count) {
    return new Query(this.store, this.collectionName, { ...this.options, limit: count });
  }

  offset(count) {
    return new Query(this.store, this.collectionName, { ...this.options, offset: count });
  }

  async get() {
    const params = [this.collectionName];
    let sql = `SELECT doc_id, body FROM ${TABLE} WHERE collection = ?`;
    if (this.options.where) {
      sql += " AND json_extract(body, ?) = ?";
      params.push(`$.${this.options.where.field}`, this.options.where.value);
    }
    if (this.options.order) {
      sql += ` ORDER BY json_extract(body, ?) ${this.options.order.direction}`;
      params.push(`$.${this.options.order.field}`);
    }
    if (this.options.limit || this.options.offset) {
      // SQLite only accepts OFFSET after a LIMIT; -1 means "no limit".
      sql += " LIMIT ?";
      params.push(this.options.limit || -1);
    }
    if (this.options.offset) {
      sql += " OFFSET ?";
      params.push(this.options.offset);
    }
    const out = await this.store.d1.prepare(sql).bind(...params).all();
    const rows = (out && out.results) || [];
    const docs = rows.map((row) => ({
      id: row.doc_id,
      exists: true,
      data: () => decode(row) || {}
    }));
    return { empty: docs.length === 0, size: docs.length, docs };
  }
}

class Store {
  constructor(d1) {
    this.d1 = d1;
  }

  collection(name) {
    const store = this;
    return {
      doc: (id) => new DocRef(store, name, id),
      where: (field, op, value) => new Query(store, name).where(field, op, value),
      orderBy: (field, direction) => new Query(store, name).orderBy(field, direction),
      limit: (count) => new Query(store, name).limit(count),
      offset: (count) => new Query(store, name).offset(count)
    };
  }

  // The idempotency guard for licence issuance: exactly one caller can create a marker id.
  async insertIfAbsent(collection, id, data) {
    const result = await this.d1
      .prepare(
        `INSERT INTO ${TABLE} (collection, doc_id, body, updated_at_ms) VALUES (?, ?, ?, ?)
         ON CONFLICT(collection, doc_id) DO NOTHING`
      )
      .bind(collection, id, encode(data || {}), Date.now())
      .run();
    return changesOf(result) > 0;
  }

  // Activation: bind the licence to a device only while it is still unbound, in one statement,
  // so two phones activating at the same instant cannot both win.
  /**
   * Consume a licence token for its one login, and hold the session it opens.
   *
   * The guard is `firstUsedAtMs IS NULL`, so two phones activating at the same instant cannot both
   * win: the loser's update changes nothing and the handler refuses it. A token that has been used
   * once stays used for good, which is what "valid for one login" means; the way back is a new token
   * issued from the panel, not the same token twice.
   */
  async consumeLicenseTokenIfUnused(collection, id, deviceId, sessionId, nowMs) {
    const result = await this.d1
      .prepare(
        `UPDATE ${TABLE}
            SET body = json_set(body,
                  '$.firstUsedAtMs', ?,
                  '$.boundDeviceId', ?,
                  '$.sessionId', ?,
                  '$.sessionStartedAtMs', ?,
                  '$.updatedAtMs', ?),
                updated_at_ms = ?
          WHERE collection = ? AND doc_id = ?
            AND json_extract(body, '$.firstUsedAtMs') IS NULL`
      )
      .bind(
        Number(nowMs),
        String(deviceId),
        String(sessionId),
        Number(nowMs),
        Number(nowMs),
        Number(nowMs),
        collection,
        id
      )
      .run();
    return changesOf(result) > 0;
  }

  /**
   * End the live session a token opened. The token stays spent; this only takes the session away,
   * so a second login with the same token is refused and the panel has to issue a new one.
   */
  async endLicenseSession(collection, id, sessionId, nowMs) {
    const result = await this.d1
      .prepare(
        `UPDATE ${TABLE}
            SET body = json_set(body,
                  '$.sessionId', NULL,
                  '$.loggedOutAtMs', ?,
                  '$.updatedAtMs', ?),
                updated_at_ms = ?
          WHERE collection = ? AND doc_id = ?
            AND json_extract(body, '$.sessionId') = ?`
      )
      .bind(Number(nowMs), Number(nowMs), Number(nowMs), collection, id, String(sessionId))
      .run();
    return changesOf(result) > 0;
  }

  async bindDeviceIfUnbound(collection, id, deviceId, nowMs) {
    const result = await this.d1
      .prepare(
        `UPDATE ${TABLE}
            SET body = json_set(body, '$.boundDeviceId', ?, '$.updatedAtMs', ?), updated_at_ms = ?
          WHERE collection = ? AND doc_id = ?
            AND (json_extract(body, '$.boundDeviceId') IS NULL OR json_extract(body, '$.boundDeviceId') = '')`
      )
      .bind(String(deviceId), Number(nowMs), Number(nowMs), collection, id)
      .run();
    return changesOf(result) > 0;
  }

  async incrementThrottleFailure(collection, id, nowMs, windowMs) {
    const now = Number(nowMs);
    const windowCutoff = now - Number(windowMs);
    const expireIso = new Date(now + 2 * Number(windowMs)).toISOString();
    const initialBody = encode({ windowStartMs: now, failures: 1, expireAt: expireIso });
    const row = await this.d1
      .prepare(
        `INSERT INTO ${TABLE} (collection, doc_id, body, updated_at_ms) VALUES (?, ?, ?, ?)
         ON CONFLICT(collection, doc_id) DO UPDATE SET
           body = CASE
             WHEN CAST(COALESCE(json_extract(body, '$.windowStartMs'), 0) AS INTEGER) < ?
               THEN json_object('windowStartMs', ?, 'failures', 1, 'expireAt', ?)
             ELSE json_set(
               body,
               '$.failures', CAST(COALESCE(json_extract(body, '$.failures'), 0) AS INTEGER) + 1,
               '$.expireAt', ?
             )
           END,
           updated_at_ms = excluded.updated_at_ms
         RETURNING body`
      )
      .bind(collection, id, initialBody, now, windowCutoff, now, expireIso, expireIso)
      .first();
    const data = decode(row);
    return Number((data && data.failures) || 1);
  }

  // Firestore deleted expired documents through a TTL policy. D1 has none, so the Worker's
  // daily cron does it. expireAt is written as an ISO string, which sorts chronologically.
  async pruneExpired(nowMs = Date.now()) {
    const cutoff = new Date(nowMs).toISOString();
    const result = await this.d1
      .prepare(
        `DELETE FROM ${TABLE}
          WHERE json_extract(body, '$.expireAt') IS NOT NULL
            AND json_extract(body, '$.expireAt') < ?`
      )
      .bind(cutoff)
      .run();
    return changesOf(result);
  }
}

function createStore(d1) {
  if (!d1) throw new Error("missing_d1_binding");
  return new Store(d1);
}

module.exports = { TABLE, createStore, Store };
