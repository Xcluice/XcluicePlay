import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import * as S from "./supabase.js";
import * as R from "./real.js";

const fileArg = z.object({
  url: z.string().optional().describe("The public_url returned by get_upload_url (after PUTting the file), or any https URL the server can download"),
  base64: z.string().optional().describe("File content as base64 (tiny files only, under about 3 MB)"),
  content_type: z.string().optional(),
});
const idArg = z.string().min(1).describe("App id from list_apps");

const ok = (data: unknown) => ({ content: [{ type: "text" as const, text: JSON.stringify(data, null, 2) }] });
const fail = (e: unknown) => ({ isError: true, content: [{ type: "text" as const, text: e instanceof Error ? e.message : String(e) }] });
const run = async (fn: () => Promise<unknown>) => { try { return ok(await fn()); } catch (e) { return fail(e); } };

const slim = (r: any) => ({
  id: r.id, name: r.name, package_name: r.package_name, version: r.version_tag, tab: r.tab, category: r.category,
  summary: r.summary, whats_new: r.whats_new, tags: r.tags, icon_url: r.icon_url, screenshots: r.screenshot_urls,
  apk_url: r.apk_download_url, apk_size_bytes: r.apk_size_bytes, developer: r.developer,
  published_at: r.published_at, updated_at: r.updated_at,
  smart_update: !!r.delta_manifest_url, delta_manifest_url: r.delta_manifest_url || "",
});

const slug = (s: string) => s.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "").slice(0, 40) || "app";

async function myApp(id: string) {
  const s = await S.getSession();
  const rows = await S.rest("GET", `play_apps?id=eq.${encodeURIComponent(id)}&owner_id=eq.${s.userId}&select=*`);
  if (!rows?.length) throw new Error(`No app "${id}" on your developer account`);
  return rows[0];
}

/** Files of an app that live in our bucket (APK, icon, screenshots). */
const ownedFiles = (r: any) =>
  [r.apk_download_url, r.icon_url, r.delta_manifest_url, r.delta_patch_url, ...(r.screenshot_urls || [])].map(S.pathFromUrl).filter((p): p is string => !!p);

async function uploadShots(shots: z.infer<typeof fileArg>[] | undefined) {
  const urls: string[] = [];
  for (const [i, f] of (shots ?? []).slice(0, 6).entries()) urls.push((await S.uploadFor("shot", f, String(i))).url);
  return urls;
}


const deltaArg = z.object({
  manifest: z.union([z.string(), z.record(z.string(), z.any())]).describe("Contents of delta-manifest.json (JSON object or string) from scripts/generate_delta_patch.py"),
  patch: fileArg.describe("The .xpatch file (url from get_upload_url with kind=patch, or an https url)"),
}).describe(
  "Smart-update patch so installed users download only the difference. Generate with: python3 scripts/generate_delta_patch.py --old <previous.apk> --old-tag <vOld> --new <new.apk> --new-tag <vNew> --patch-out app.xpatch --manifest-out delta-manifest.json (script is in the XcluicePlay repo)",
);

/** Validate + store a delta (manifest + patch) so Xcluice Play can smart-update. Returns column values and files created. */
async function storeDelta(delta: z.infer<typeof deltaArg>, apkSha256?: string) {
  let m: any;
  try { m = typeof delta.manifest === "string" ? JSON.parse(delta.manifest) : structuredClone(delta.manifest); } catch { throw new Error("delta.manifest is not valid JSON"); }
  if (m.format !== "XPATCH01") throw new Error('delta manifest format must be "XPATCH01"');
  if (!/^[0-9a-f]{64}$/i.test(m.toSha256 || "") || !(m.fullSize > 0)) throw new Error("delta manifest needs toSha256 (64 hex) and fullSize");
  if (!Array.isArray(m.patches) || m.patches.length !== 1) throw new Error("delta manifest must contain exactly one patch entry (one .xpatch file)");
  const e = m.patches[0];
  if (!/^[0-9a-f]{64}$/i.test(e.fromSha256 || "") || !(e.patchSize > 0)) throw new Error("patch entry needs fromSha256 and patchSize");
  const patch = await S.uploadFor("patch", delta.patch);
  const created = [patch.url];
  try {
    if (patch.size !== e.patchSize) throw new Error(`patch file is ${patch.size} bytes but the manifest says patchSize ${e.patchSize}`);
    const patchHash = patch.sha256 ?? (e.patchSha256 ? await S.sha256OfUrl(patch.url) : undefined);
    if (patchHash && e.patchSha256 && patchHash !== String(e.patchSha256).toLowerCase()) throw new Error("patch file does not match patchSha256 in the manifest");
    if (apkSha256 && apkSha256 !== String(m.toSha256).toLowerCase()) throw new Error("manifest toSha256 does not match the APK being published (patch was built for a different APK)");
    // The app resolves the patch next to the manifest, so point the manifest at the stored file name.
    e.patchFile = decodeURIComponent(patch.url.split("/").pop()!);
    const man = await S.putJson("manifest", m);
    created.push(man.url);
    return { delta_manifest_url: man.url, delta_patch_url: patch.url, created, checked_apk_hash: !!apkSha256 };
  } catch (err) {
    await S.storageDelete(created.map(S.pathFromUrl).filter((p): p is string => !!p)).catch(() => {});
    throw err;
  }
}
const deltaPaths = (r: any) => [S.pathFromUrl(r.delta_manifest_url), S.pathFromUrl(r.delta_patch_url)].filter((p): p is string => !!p);

export function buildServer() {
  const s = new McpServer({ name: "xcluice-play-developer", version: "2.0.0" });

  s.registerTool("whoami", {
    title: "Developer account",
    description: "Show which Xcluice Play developer account this server publishes as.",
    inputSchema: {}, annotations: { readOnlyHint: true },
  }, () => run(async () => {
    const sess = await S.getSession();
    const d = await S.rest("GET", `play_developers?id=eq.${sess.userId}&select=id,username,company_name,logo_url`);
    return d?.[0] ?? { id: sess.userId };
  }));

  s.registerTool("list_apps", {
    title: "List apps",
    description: "List apps in the store. By default only this developer's apps; set all=true for the whole store.",
    inputSchema: { all: z.boolean().optional(), limit: z.number().int().min(1).max(200).optional() },
    annotations: { readOnlyHint: true },
  }, ({ all, limit }) => run(async () => {
    const sess = await S.getSession();
    const filter = all ? "" : `&owner_id=eq.${sess.userId}`;
    return (await S.rest("GET", `play_apps?select=*&order=updated_at.desc&limit=${limit ?? 50}${filter}`)).map(slim);
  }));

  s.registerTool("get_app", {
    title: "Get an app", description: "Full details of one app (current release, notes, files).",
    inputSchema: { app_id: idArg }, annotations: { readOnlyHint: true },
  }, ({ app_id }) => run(async () => {
    const rows = await S.rest("GET", `play_apps?id=eq.${encodeURIComponent(app_id)}&select=*`);
    if (!rows?.length) throw new Error(`No app "${app_id}"`);
    return slim(rows[0]);
  }));

  s.registerTool("get_upload_url", {
    title: "Get a direct upload link",
    description:
      "Use this to upload an APK (or icon/screenshot) file you have locally. Returns a one-time upload_url. " +
      "PUT the raw file bytes to it, e.g. curl -X PUT -H \"apikey: <apikey>\" -H \"Content-Type: <content_type>\" --data-binary @app.apk \"<upload_url>\". " +
      "Then call upload_release (or update_release) with apk: { url: <public_url> }. Max 50 MB. Needs a client that can make HTTP requests from where the file is.",
    inputSchema: { kind: z.enum(["apk", "icon", "shot", "patch"]).optional().describe("Default apk. Use patch for a smart-update .xpatch file"), filename_hint: z.string().optional() },
  }, ({ kind, filename_hint }) => run(async () => {
    const u = await S.createSignedUpload(kind ?? "apk", undefined, filename_hint);
    return { ...u, method: "PUT", apikey: S.publicApiKey, max_bytes: S.MAX_FILE_BYTES, expires: "about 2 hours" };
  }));

  s.registerTool("upload_release", {
    title: "Upload a release",
    description:
      "Publish an APK. Without app_id it creates a new app (name and package_name required; give an icon). " +
      "With app_id it ships a new version of that app: the app's current release is replaced, its old APK is deleted " +
      "(unless keep_old_apk) and Xcluice Play shows the new version and notes. APK limit is 50 MB. " +
      "Give the APK as apk.url (a link, or the public_url from get_upload_url for a local file).",
    inputSchema: {
      app_id: idArg.optional(),
      version: z.string().min(1).describe("Version tag shown in the store, e.g. v1.4.0"),
      apk: fileArg,
      whats_new: z.string().optional().describe("Release notes shown as What's new."),
      name: z.string().optional(), package_name: z.string().optional(),
      summary: z.string().optional(), tab: z.enum(["apps", "games"]).optional(), category: z.string().optional(),
      tags: z.array(z.string()).max(8).optional(),
      icon: fileArg.optional(), screenshots: z.array(fileArg).max(6).optional(),
      keep_old_apk: z.boolean().optional(),
      delta: deltaArg.optional(),
    },
  }, (a) => run(async () => {
    const sess = await S.getSession();
    const existing = a.app_id ? await myApp(a.app_id) : null;
    if (!existing) {
      if (!a.name || !a.package_name) throw new Error("Creating a new app needs name and package_name (or pass app_id to release a new version).");
      const dup = await S.rest("GET", `play_apps?package_name=eq.${encodeURIComponent(a.package_name)}&owner_id=eq.${sess.userId}&select=id`);
      if (dup?.length) throw new Error(`App ${a.package_name} already exists as "${dup[0].id}". Pass app_id to release a new version.`);
    }
    const apk = await S.uploadFor("apk", a.apk, a.version);
    const uploaded = [apk.url];
    try {
      const dl = a.delta ? await storeDelta(a.delta, apk.sha256 ?? (await S.sha256OfUrl(apk.url))) : null;
      if (dl) uploaded.push(...dl.created);
      const icon = a.icon ? await S.uploadFor("icon", a.icon) : null;
      if (icon) uploaded.push(icon.url);
      const shots = await uploadShots(a.screenshots);
      uploaded.push(...shots);
      const now = new Date().toISOString();
      const patch: Record<string, unknown> = {
        version_tag: a.version, apk_download_url: apk.url, apk_size_bytes: apk.size, release_page_url: apk.url,
        published_at: now, updated_at: now,
        delta_manifest_url: dl?.delta_manifest_url ?? "", delta_patch_url: dl?.delta_patch_url ?? "",
        ...(a.whats_new !== undefined ? { whats_new: a.whats_new } : {}),
        ...(a.name ? { name: a.name } : {}), ...(a.summary !== undefined ? { summary: a.summary } : {}),
        ...(a.tab ? { tab: a.tab } : {}), ...(a.category ? { category: a.category } : {}), ...(a.tags ? { tags: a.tags } : {}),
        ...(icon ? { icon_url: icon.url } : {}), ...(shots.length ? { screenshot_urls: shots } : {}),
      };
      let row: any;
      if (existing) {
        row = (await S.rest("PATCH", `play_apps?id=eq.${encodeURIComponent(existing.id)}&owner_id=eq.${sess.userId}`, patch))[0];
        const stale = [
          S.pathFromUrl(existing.apk_download_url),
          ...(icon ? [S.pathFromUrl(existing.icon_url)] : []),
          ...(shots.length ? (existing.screenshot_urls || []).map(S.pathFromUrl) : []),
          ...deltaPaths(existing),
        ].filter((p): p is string => !!p);
        await S.storageDelete(a.keep_old_apk ? stale.filter((p) => p !== S.pathFromUrl(existing.apk_download_url)) : stale).catch(() => {});
      } else {
        const dev = (await S.rest("GET", `play_developers?id=eq.${sess.userId}&select=company_name,username,logo_url`))?.[0] ?? {};
        let id = slug(a.package_name!);
        if ((await S.rest("GET", `play_apps?id=eq.${id}&select=id`))?.length) id += "-" + Math.random().toString(36).slice(2, 6);
        row = (await S.rest("POST", "play_apps", {
          id, owner_id: sess.userId, name: a.name, package_name: a.package_name,
          developer: dev.company_name || dev.username || "", developer_logo_url: dev.logo_url || "",
          tab: a.tab ?? "apps", category: a.category ?? "Tools", summary: a.summary ?? "", whats_new: a.whats_new ?? "",
          tags: a.tags ?? [], icon_url: icon?.url ?? "", screenshot_urls: shots, ...patch,
        }))[0];
      }
      return { created: !existing, smart_update: !!dl, delta_checked_against_apk: dl?.checked_apk_hash ?? null, app: slim(row) };
    } catch (e) {
      await S.storageDelete(uploaded.map(S.pathFromUrl).filter((p): p is string => !!p)).catch(() => {});
      throw new Error(`Upload failed, nothing was changed. ${(e as Error).message}`);
    }
  }));

  s.registerTool("update_release", {
    title: "Update a release / app listing",
    description:
      "Edit an app's listing without a new APK: version, notes, name, summary, tab, category, tags, icon, screenshots. " +
      "Pass apk to swap the APK file in place. Only fields you pass change.",
    inputSchema: {
      app_id: idArg, version: z.string().optional(), whats_new: z.string().optional(),
      append_whats_new: z.string().optional(),
      name: z.string().optional(), summary: z.string().optional(),
      tab: z.enum(["apps", "games"]).optional(), category: z.string().optional(), tags: z.array(z.string()).max(8).optional(),
      apk: fileArg.optional(), icon: fileArg.optional(),
      screenshots: z.array(fileArg).max(6).optional().describe("Replaces all screenshots."),
      delta: deltaArg.optional().describe("Attach/replace the smart-update patch. Replacing the APK without a delta removes the old patch (it would no longer match)."),
    },
  }, (a) => run(async () => {
    const sess = await S.getSession();
    const cur = await myApp(a.app_id);
    const apk = a.apk ? await S.uploadFor("apk", a.apk, a.version ?? cur.version_tag) : null;
    const icon = a.icon ? await S.uploadFor("icon", a.icon) : null;
    let shots: string[] | null = null;
    const made = [apk?.url, icon?.url].filter(Boolean) as string[];
    try {
      const dl = a.delta ? await storeDelta(a.delta, apk ? (apk.sha256 ?? (await S.sha256OfUrl(apk.url))) : undefined) : null;
      if (dl) made.push(...dl.created);
      if (a.screenshots) { shots = await uploadShots(a.screenshots); made.push(...shots); }
      const patch: Record<string, unknown> = { updated_at: new Date().toISOString() };
      if (a.version !== undefined) patch.version_tag = a.version;
      if (a.whats_new !== undefined) patch.whats_new = a.whats_new;
      if (a.append_whats_new) patch.whats_new = `${a.whats_new ?? cur.whats_new ?? ""}\n${a.append_whats_new}`.trim();
      for (const k of ["name", "summary", "tab", "category", "tags"] as const) if (a[k] !== undefined) patch[k] = a[k];
      if (apk) Object.assign(patch, { apk_download_url: apk.url, apk_size_bytes: apk.size, release_page_url: apk.url, published_at: patch.updated_at });
      if (icon) patch.icon_url = icon.url;
      if (shots) patch.screenshot_urls = shots;
      if (dl) Object.assign(patch, { delta_manifest_url: dl.delta_manifest_url, delta_patch_url: dl.delta_patch_url });
      else if (apk) Object.assign(patch, { delta_manifest_url: "", delta_patch_url: "" });
      const row = (await S.rest("PATCH", `play_apps?id=eq.${encodeURIComponent(cur.id)}&owner_id=eq.${sess.userId}`, patch))[0];
      const stale = [
        ...(apk ? [S.pathFromUrl(cur.apk_download_url)] : []),
        ...(icon ? [S.pathFromUrl(cur.icon_url)] : []),
        ...(shots ? (cur.screenshot_urls || []).map(S.pathFromUrl) : []),
        ...(dl || apk ? deltaPaths(cur) : []),
      ].filter((p): p is string => !!p);
      await S.storageDelete(stale).catch(() => {});
      return { changed: Object.keys(patch).filter((k) => k !== "updated_at"), app: slim(row) };
    } catch (e) {
      await S.storageDelete(made.map(S.pathFromUrl).filter((p): p is string => !!p)).catch(() => {});
      throw e;
    }
  }));

  s.registerTool("delete_release", {
    title: "Delete an app and its release",
    description:
      "Permanently remove an app from Xcluice Play: its listing and its APK, icon and screenshots. " +
      "Each app has one current release, so this is how a release is taken down. Pass confirm equal to app_id. Cannot be undone.",
    inputSchema: { app_id: idArg, confirm: z.string().describe("Must exactly equal app_id.") },
    annotations: { destructiveHint: true },
  }, ({ app_id, confirm }) => run(async () => {
    if (confirm !== app_id) throw new Error(`Not deleted: confirm must equal the app id "${app_id}".`);
    const sess = await S.getSession();
    const cur = await myApp(app_id);
    await S.rest("DELETE", `play_apps?id=eq.${encodeURIComponent(cur.id)}&owner_id=eq.${sess.userId}`);
    const files = ownedFiles(cur);
    await S.storageDelete(files).catch(() => {});
    return { deleted: cur.id, name: cur.name, files_removed: files.length };
  }));

  s.registerTool("list_files", {
    title: "List uploaded files", description: "Files this developer account has in storage (APKs, icons, screenshots).",
    inputSchema: {}, annotations: { readOnlyHint: true },
  }, () => run(async () => {
    const sess = await S.getSession();
    return (await S.storageList(`uploads/${sess.userId}`)).filter((f) => f.id).map((f) => ({
      name: f.name, size: f.metadata?.size, created_at: f.created_at, url: `${S.publicBase}/uploads/${sess.userId}/${f.name}`,
    }));
  }));

  s.registerTool("delete_file", {
    title: "Delete an uploaded file", description: "Delete one stray file from storage by its name from list_files. Refuses files that an app still uses.",
    inputSchema: { name: z.string() }, annotations: { destructiveHint: true },
  }, ({ name }) => run(async () => {
    if (name.includes("/") || name.includes("..")) throw new Error("Pass just the file name");
    const sess = await S.getSession();
    const path = `uploads/${sess.userId}/${name}`;
    const used = (await S.rest("GET", `play_apps?owner_id=eq.${sess.userId}&select=id,apk_download_url,icon_url,screenshot_urls`))
      .find((r: any) => ownedFiles(r).includes(path));
    if (used) throw new Error(`Still used by app "${used.id}". Update or delete the app first.`);
    await S.storageDelete([path]);
    return { deleted: name };
  }));

  // ---------- Store curation: tags, descriptions, spotlight/featured cards, order, visibility ----------
  const hexArg = z.string().describe("Colour as #RRGGBB");
  const fieldNames = ["name", "summary", "category", "tab", "tags", "screenshot_urls", "icon_url", "sort_order", "featured", "featured_badge", "featured_headline", "featured_colors", "featured_order"] as const;

  async function knownApp(id: string) {
    if ((await R.builtins()).some((a) => a.id === id)) return true;
    return !!(await S.rest("GET", `play_apps?id=eq.${encodeURIComponent(id)}&select=id`))?.length;
  }
  async function saveOverride(id: string, patch: Record<string, unknown>, clear: string[] = []) {
    const cur = (await S.rest("GET", `play_overrides?app_id=eq.${encodeURIComponent(id)}&select=*`))?.[0] ?? { app_id: id };
    const row: Record<string, unknown> = { ...cur, ...patch, app_id: id, updated_at: new Date().toISOString() };
    for (const f of clear) { if (f === "hidden") row.hidden = false; else row[f] = null; }
    return (await S.rest("POST", "play_overrides?on_conflict=app_id", row, "resolution=merge-duplicates,return=representation"))[0];
  }
  const colorsOk = (c?: string[]) => { if (c && (c.length < 2 || c.length > 3 || !c.every((x) => R.HEX.test(x)))) throw new Error("featured_colors needs 2 or 3 colours like #16222A"); return c?.map(R.normHex); };

  s.registerTool("list_real_apps", {
    title: "List store apps as users see them",
    description:
      "Every app in Xcluice Play with its effective tags, description, category, tab, and spotlight/featured card settings. " +
      "Built-in (real) apps come from the app's source; your overrides are merged on top. Community apps are included with include_community.",
    inputSchema: { include_community: z.boolean().optional(), only_featured: z.boolean().optional() },
    annotations: { readOnlyHint: true },
  }, ({ include_community, only_featured }) => run(async () => {
    const [base, ov] = await Promise.all([R.builtins(), R.getOverrides()]);
    const byId = new Map(ov.map((o) => [o.app_id, o]));
    let list: any[] = base.map((b) => ({ source: "built-in", ...R.effective(b, byId.get(b.id)) }));
    if (include_community) {
      const rows = await S.rest("GET", "play_apps?select=id,name,tab,category,summary,tags&order=updated_at.desc");
      list.push(...rows.map((r: any) => ({ source: "community", ...R.effective({ id: r.id, name: r.name, tab: r.tab, category: r.category, summary: r.summary, tags: r.tags ?? [], featured: false }, byId.get(r.id)) })));
    }
    if (only_featured) list = list.filter((a) => a.featured && !a.hidden).sort((x, y) => (x.featured_order ?? 999) - (y.featured_order ?? 999));
    return list;
  }));

  s.registerTool("update_real_app", {
    title: "Edit an app's store listing",
    description:
      "Change how an app appears in Xcluice Play without releasing a new APK: tags, description (summary), name, category, tab, screenshots, icon, " +
      "sort position, hide/show, and its spotlight/featured card (badge text, headline, gradient colours, order). Works for built-in and community apps. " +
      "Only fields you pass change; use clear_fields to go back to the app's default for a field. The app picks changes up on its next refresh.",
    inputSchema: {
      app_id: idArg,
      name: z.string().max(60).optional(), summary: z.string().max(400).optional(),
      category: z.string().max(40).optional(), tab: z.enum(["apps", "games"]).optional(),
      tags: z.array(z.string().max(30)).max(8).optional(),
      screenshot_urls: z.array(z.string().url()).max(8).optional(), icon_url: z.string().url().optional(),
      hidden: z.boolean().optional().describe("Hide the app from the store."),
      sort_order: z.number().int().min(0).max(999).optional().describe("Lower comes first in lists. Default position is 1000."),
      featured: z.boolean().optional().describe("Show in Spotlight Releases (apps) / Featured Xcluice Games (games)."),
      featured_badge: z.string().max(40).optional().describe("Small caps label on the card, e.g. MAJOR UPDATE"),
      featured_headline: z.string().max(80).optional().describe("Headline on the card"),
      featured_colors: z.array(hexArg).min(2).max(3).optional().describe("Card gradient, 2 or 3 colours"),
      featured_order: z.number().int().min(0).max(99).optional().describe("Position among featured cards, lowest first."),
      clear_fields: z.array(z.enum([...fieldNames, "hidden"])).optional(),
    },
  }, ({ app_id, clear_fields, ...f }) => run(async () => {
    if (!(await knownApp(app_id))) throw new Error(`Unknown app "${app_id}". Use list_real_apps to see ids.`);
    const patch: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(f)) if (v !== undefined) patch[k] = k === "featured_colors" ? colorsOk(v as string[]) : v;
    if (!Object.keys(patch).length && !clear_fields?.length) throw new Error("Nothing to change.");
    const row = await saveOverride(app_id, patch, clear_fields ?? []);
    const base = (await R.builtins()).find((b) => b.id === app_id);
    return { saved: Object.keys(patch).concat((clear_fields ?? []).map((c) => `cleared ${c}`)), now: base ? R.effective(base, row) : row };
  }));

  s.registerTool("set_spotlight", {
    title: "Set the spotlight / featured cards",
    description:
      "Replace the featured cards for one tab in one go. Items are shown in the order given; every other app on that tab stops being featured. " +
      "apps tab = Spotlight Releases, games tab = Featured Xcluice Games. Each item may set its badge, headline and 2-3 gradient colours.",
    inputSchema: {
      tab: z.enum(["apps", "games"]),
      items: z.array(z.object({
        app_id: idArg, badge: z.string().max(40).optional(), headline: z.string().max(80).optional(), colors: z.array(hexArg).min(2).max(3).optional(),
      })).max(10),
    },
  }, ({ tab, items }) => run(async () => {
    const [base, ov] = await Promise.all([R.builtins(), R.getOverrides()]);
    const byId = new Map(ov.map((o) => [o.app_id, o]));
    for (const it of items) { if (!(await knownApp(it.app_id))) throw new Error(`Unknown app "${it.app_id}"`); colorsOk(it.colors); }
    const keep = new Set(items.map((i) => i.app_id));
    const unfeatured: string[] = [];
    for (const b of base) {
      const e = R.effective(b, byId.get(b.id));
      if (e.tab === tab && e.featured && !keep.has(b.id)) { await saveOverride(b.id, { featured: false }); unfeatured.push(b.id); }
    }
    for (const [i, it] of items.entries()) {
      await saveOverride(it.app_id, {
        featured: true, featured_order: i,
        ...(it.badge !== undefined ? { featured_badge: it.badge } : {}), ...(it.headline !== undefined ? { featured_headline: it.headline } : {}),
        ...(it.colors ? { featured_colors: colorsOk(it.colors) } : {}),
      });
    }
    return { tab, featured: items.map((i) => i.app_id), unfeatured };
  }));

  s.registerTool("reset_real_app", {
    title: "Undo all edits for an app", description: "Delete every store-listing override for an app so it goes back to its defaults.",
    inputSchema: { app_id: idArg }, annotations: { destructiveHint: true },
  }, ({ app_id }) => run(async () => {
    const rows = await S.rest("DELETE", `play_overrides?app_id=eq.${encodeURIComponent(app_id)}`);
    return { reset: app_id, had_overrides: !!rows?.length };
  }));

  s.registerTool("list_overrides", {
    title: "List store-listing edits", description: "Raw list of every override currently applied on top of the app defaults.",
    inputSchema: {}, annotations: { readOnlyHint: true },
  }, () => run(async () => R.getOverrides()));

  return s;
}
