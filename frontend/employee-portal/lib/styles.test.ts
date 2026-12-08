import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

// Guards against a stylesheet change silently unstyling a page: removing a rule that another screen still
// uses compiles, lints and builds cleanly, so only a check like this notices.
const root = join(import.meta.dirname, "..");

function sources(directory: string): string[] {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name);
    if (statSync(path).isDirectory()) return sources(path);
    return name.endsWith(".tsx") ? [path] : [];
  });
}

const css = readFileSync(join(root, "app", "styles.css"), "utf8");
const defined = new Set([...css.matchAll(/\.(-?[_a-zA-Z][_a-zA-Z0-9-]*)/g)].map((match) => match[1]));

/** Class names used as fixed text; names assembled at run time (`badge-${tone}`) are not checked. */
function usedClasses(): Map<string, string[]> {
  const used = new Map<string, string[]>();
  for (const file of [...sources(join(root, "app")), ...sources(join(root, "components"))]) {
    for (const match of readFileSync(file, "utf8").matchAll(/className="([^"]+)"/g)) {
      for (const name of match[1].split(/\s+/).filter(Boolean)) {
        used.set(name, [...(used.get(name) ?? []), file.slice(root.length + 1)]);
      }
    }
  }
  return used;
}

describe("stylesheet", () => {
  it("defines every fixed class name the pages and components use", () => {
    const missing = [...usedClasses()]
      .filter(([name]) => !defined.has(name))
      .map(([name, files]) => `${name} (${[...new Set(files)].join(", ")})`);
    expect(missing).toEqual([]);
  });
});
