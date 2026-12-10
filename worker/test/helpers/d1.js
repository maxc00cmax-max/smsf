"use strict";

// A D1 binding for tests, backed by SQLite in memory.
//
// The store in src/db.js talks to a real D1 binding in production and to this in tests, so the
// SQL it runs - the JSON paths, the conditional insert, the conditional bind - is the same SQL
// that runs on Cloudflare. That is the point: a fake that reimplements the store would prove
// nothing about the store.

const { DatabaseSync } = require("node:sqlite");
const { readFileSync } = require("node:fs");
const { join } = require("node:path");

const SCHEMA = readFileSync(join(__dirname, "..", "..", "schema.sql"), "utf8");

function makeD1() {
  const db = new DatabaseSync(":memory:");
  db.exec(SCHEMA);
  const wrap = (sql, args) => ({
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    first: async () => {
      const row = db.prepare(sql).get(...args);
      return row === undefined ? null : row;
    },
    run: async () => {
      const out = db.prepare(sql).run(...args);
      return { meta: { changes: Number(out.changes || 0) } };
    }
  });
  return {
    raw: db,
    prepare(sql) {
      return {
        bind: (...args) => wrap(sql, args),
        ...wrap(sql, [])
      };
    }
  };
}

module.exports = { makeD1 };
