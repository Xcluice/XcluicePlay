// Reads the built-in ("real") Xcluice apps from the app's own source so agents see current defaults,
// and merges the play_overrides table on top (the same merge the Android app does).
import * as S from "./supabase.js";

export type RealApp = {
  id: string; name: string; tab: string; category: string; summary: string; tags: string[];
  featured: boolean; featured_badge: string; featured_headline: string; featured_colors: string[];
};

const SRC = process.env.APP_SOURCE_URL ||
  "https://raw.githubusercontent.com/Xcluice/XcluicePlay/main/app/src/main/java/com/xcluice/play/StoreCatalog.kt";

const str = (block: string, key: string) => {
  const m = new RegExp(`\\b${key}\\s*=\\s*"((?:[^"\\\\]|\\\\.)*)"`).exec(block);
  return m ? m[1].replace(/\\"/g, '"').replace(/\\n/g, "\n") : "";
};

export function parseBuiltins(src: string): RealApp[] {
  const start = src.indexOf("val APPS");
  const end = src.indexOf("val communityApps");
  if (start < 0 || end < 0) throw new Error("Could not find the built-in app list in StoreCatalog.kt");
  const body = src.slice(start, end);
  const blocks = body.split(/\bStoreApp\(/).slice(1);
  return blocks.map((b) => {
    const tagsM = /\btags\s*=\s*listOf\(([^)]*)\)/.exec(b);
    const colorsM = /featuredColors\s*=\s*intArrayOf\(([^\n]*)/.exec(b);
    return {
      id: str(b, "id"), name: str(b, "name"), tab: str(b, "tab") || "apps", category: str(b, "category"), summary: str(b, "summary"),
      tags: tagsM ? [...tagsM[1].matchAll(/"((?:[^"\\]|\\.)*)"/g)].map((x) => x[1]) : [],
      featured: /\bfeatured\s*=\s*true/.test(b),
      featured_badge: str(b, "featuredBadge"), featured_headline: str(b, "featuredHeadline"),
      featured_colors: colorsM ? [...colorsM[1].matchAll(/0x[Ff]{2}([0-9A-Fa-f]{6})/g)].map((x) => "#" + x[1].toUpperCase()) : [],
    };
  }).filter((a) => a.id);
}

let cache: { at: number; apps: RealApp[] } | null = null;
export async function builtins(): Promise<RealApp[]> {
  if (cache && Date.now() - cache.at < 5 * 60_000) return cache.apps;
  const res = await fetch(SRC, { headers: { "User-Agent": "xcluiceplay-mcp" } });
  if (!res.ok) throw new Error(`Could not read app source (${res.status})`);
  const apps = parseBuiltins(await res.text());
  if (!apps.length) throw new Error("No built-in apps parsed");
  cache = { at: Date.now(), apps };
  return apps;
}

export const HEX = /^#?[0-9a-fA-F]{6}$/;
export const normHex = (c: string) => "#" + c.replace("#", "").toUpperCase();

export async function getOverrides(): Promise<any[]> {
  return (await S.rest("GET", "play_overrides?select=*&order=app_id.asc")) ?? [];
}

export function effective(base: any, o?: any) {
  const feat = o?.featured ?? base.featured ?? false;
  return {
    id: base.id,
    name: o?.name ?? base.name,
    tab: o?.tab ?? base.tab,
    category: o?.category ?? base.category,
    summary: o?.summary ?? base.summary,
    tags: o?.tags ?? base.tags,
    hidden: !!o?.hidden,
    sort_order: o?.sort_order ?? null,
    featured: feat,
    featured_badge: o?.featured_badge ?? base.featured_badge ?? "",
    featured_headline: o?.featured_headline ?? base.featured_headline ?? "",
    featured_colors: o?.featured_colors ?? base.featured_colors ?? [],
    featured_order: o?.featured_order ?? null,
    overridden_fields: o ? Object.keys(o).filter((k) => !["app_id", "updated_at", "hidden"].includes(k) && o[k] !== null).concat(o.hidden ? ["hidden"] : []) : [],
  };
}
