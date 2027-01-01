/** D1-compatible facade over node:sqlite, loaded with the real schema and migrations. */
import { DatabaseSync } from "node:sqlite";
import { readFileSync, readdirSync } from "node:fs";

const root = new URL("../../", import.meta.url);

export function createDatabase() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec(readFileSync(new URL("schema.sql", root), "utf8"));
  // Same set as multitenant_smoke.py: 0001/0002 are already part of schema.sql.
  const migrations = readdirSync(new URL("migrations/", root))
    .filter((name) => name.endsWith(".sql") && name >= "0003")
    .sort();
  for (const name of migrations) sqlite.exec(readFileSync(new URL(`migrations/${name}`, root), "utf8"));

  const statement = (sql, args = []) => {
    const execute = (method) => {
      // node:sqlite has no "?1" reuse for positional arrays, so bind by number.
      const named = Object.fromEntries(args.map((value, index) => [`?${index + 1}`, value]));
      const prepared = sqlite.prepare(sql);
      return args.length ? prepared[method](named) : prepared[method]();
    };
    return {
      bind: (...values) => statement(sql, values),
      first: async () => execute("get") ?? null,
      all: async () => ({ results: execute("all") }),
      run: async () => ({ meta: { changes: Number(execute("run").changes) } }),
    };
  };

  return {
    sqlite,
    DB: {
      prepare: (sql) => statement(sql),
      async batch(statements) {
        sqlite.exec("BEGIN");
        try {
          const results = [];
          for (const item of statements) results.push(await item.run());
          sqlite.exec("COMMIT");
          return results;
        } catch (error) {
          sqlite.exec("ROLLBACK");
          throw error;
        }
      },
    },
  };
}
