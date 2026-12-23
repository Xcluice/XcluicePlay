import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import * as S from "./supabase.js";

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
  [r.apk_download_url, r.icon_url, ...(r.screenshot_urls || [])].map(S.pathFromUrl).filter((p): p is string => !!p);

async function uploadShots(shots: z.infer<typeof fileArg>[] | undefined) {
  const urls: string[] = [];
  for (const [i, f] of (shots ?? []).slice(0, 6).entries()) urls.push((await S.uploadFor("shot", f, String(i))).url);
  return urls;
}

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
    inputSchema: { kind: z.enum(["apk", "icon", "shot"]).optional().describe("Default apk"), filename_hint: z.string().optional() },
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
      const icon = a.icon ? await S.uploadFor("icon", a.icon) : null;
      if (icon) uploaded.push(icon.url);
      const shots = await uploadShots(a.screenshots);
      uploaded.push(...shots);
      const now = new Date().toISOString();
      const patch: Record<string, unknown> = {
        version_tag: a.version, apk_download_url: apk.url, apk_size_bytes: apk.size, release_page_url: apk.url,
        published_at: now, updated_at: now,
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
      return { created: !existing, app: slim(row) };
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
    },
  }, (a) => run(async () => {
    const sess = await S.getSession();
    const cur = await myApp(a.app_id);
    const apk = a.apk ? await S.uploadFor("apk", a.apk, a.version ?? cur.version_tag) : null;
    const icon = a.icon ? await S.uploadFor("icon", a.icon) : null;
    let shots: string[] | null = null;
    const made = [apk?.url, icon?.url].filter(Boolean) as string[];
    try {
      if (a.screenshots) { shots = await uploadShots(a.screenshots); made.push(...shots); }
      const patch: Record<string, unknown> = { updated_at: new Date().toISOString() };
      if (a.version !== undefined) patch.version_tag = a.version;
      if (a.whats_new !== undefined) patch.whats_new = a.whats_new;
      if (a.append_whats_new) patch.whats_new = `${a.whats_new ?? cur.whats_new ?? ""}\n${a.append_whats_new}`.trim();
      for (const k of ["name", "summary", "tab", "category", "tags"] as const) if (a[k] !== undefined) patch[k] = a[k];
      if (apk) Object.assign(patch, { apk_download_url: apk.url, apk_size_bytes: apk.size, release_page_url: apk.url, published_at: patch.updated_at });
      if (icon) patch.icon_url = icon.url;
      if (shots) patch.screenshot_urls = shots;
      const row = (await S.rest("PATCH", `play_apps?id=eq.${encodeURIComponent(cur.id)}&owner_id=eq.${sess.userId}`, patch))[0];
      const stale = [
        ...(apk ? [S.pathFromUrl(cur.apk_download_url)] : []),
        ...(icon ? [S.pathFromUrl(cur.icon_url)] : []),
        ...(shots ? (cur.screenshot_urls || []).map(S.pathFromUrl) : []),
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

  return s;
}
