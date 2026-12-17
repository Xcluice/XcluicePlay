#!/usr/bin/env python3
"""
Fetches the latest GitHub Releases metadata for all Xcluice Android apps (public + verified private releases)
plus auto-discovers any newly released public Xcluice/* APK repos into `_discovered`,
and bundles app/src/main/assets/catalog_releases.json so Xcluice Play opens instantly — zero token in the app.
"""
import json
import os
import re
import sys
import urllib.request
from pathlib import Path

PUBLIC_APPS = [
    ("dieforwin", "Xcluice", "Dieforwin"),
    ("oreogem", "Xcluice", "OreoGem"),
    ("pexipdf", "Xcluice", "pexipdf"),
    ("minimilitia3d", "Xcluice", "MiniMilitia3D"),
    ("jetstrike", "Xcluice", "Jetstrike"),
    ("xcluice_chat", "Xcluice", "Xcluice"),
    ("digitalwellbeing", "Xcluice", "DigitalWellbeing"),
    ("custosis", "Xcluice", "Custosis"),
    ("sniptext", "Xcluice", "Klyne"),
    ("oppocaller", "Xcluice", "OppoCaller"),
    ("blitz", "Xcluice", "Blitz"),
    ("ytgrab", "Xcluice", "Ytgrab"),
    ("secretspace", "Xcluice", "SecretSpace"),
    ("glyde", "Xcluice", "glyde-keyboard"),
    ("salah", "Xcluice", "Salah"),
    ("manzil", "Xcluice", "Manzil"),
    ("iconstudio", "Xcluice", "Iconstudio"),
    ("jarvis", "Xcluice", "Jarvis"),
    ("syllabustracker", "Xcluice", "SyllabusTracker"),
    ("frostweather", "Xcluice", "FrostWeather"),
    ("geminishell", "Xcluice", "GeminiShell"),
]

PRIVATE_RELEASES = {
    "computewars": {
        "versionTag": "v5.0.0",
        "releaseName": "ComputeWars v5.0.0",
        "whatsNew": "True AI-Founder 3D loop with curated 3D tech models (server racks, crates, counters), walkable golden campus, AGI Monolith progression, and pure native Kotlin + OpenGL ES 2.0 renderer.",
        "apkDownloadUrl": "",
        "apkFileName": "ComputeWars-v5.0.0-release.apk",
        "apkSizeBytes": 0,
        "publishedAt": "2026-11-30",
        "screenshotUrls": [],
        "releasePageUrl": "https://github.com/Xcluice/ComputeWars/releases/latest",
    },
}

IGNORED_DISCOVERY_REPOS = {"xcluiceplay", "xcluicestudiobuilder", "computewars"}
TOKEN = os.environ.get("GITHUB_TOKEN", "").strip()
MD_IMG = re.compile(r"!\[[^\]]*\]\((https?://[^\s)]+)\)")


def fetch_json(url):
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "XcluicePlay-CI/1.8",
    }
    if TOKEN:
        headers["Authorization"] = f"Bearer {TOKEN}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.loads(r.read().decode("utf-8"))


def parse_release(data, owner, repo):
    tag = data.get("tag_name") or "v1.0.0"
    name = data.get("name") or tag
    notes = (data.get("body") or "").strip() or "Signed release build published on GitHub Releases."
    published = (data.get("published_at") or "")[:10]
    apk_url = ""
    apk_name = ""
    apk_size = 0
    delta_manifest_url = ""
    release_assets = {}
    shots = []
    icon_url = ""
    for a in data.get("assets") or []:
        aname = a.get("name") or ""
        dl = a.get("browser_download_url") or ""
        if aname and dl:
            release_assets[aname] = dl
        low = aname.lower()
        if low.endswith(".apk"):
            is_debug = "debug" in low
            prev_is_debug = "debug" in apk_name.lower() if apk_name else False
            if not apk_url or (prev_is_debug and not is_debug):
                apk_url = dl
                apk_name = aname
                apk_size = int(a.get("size") or 0)
        elif low == "delta-manifest.json":
            delta_manifest_url = dl
        elif low.endswith((".png", ".jpg", ".jpeg", ".webp")):
            if "icon" in low and not icon_url:
                icon_url = dl
            else:
                shots.append(dl)
    for m in MD_IMG.findall(notes):
        if m not in shots:
            shots.append(m)
    rel = {
        "versionTag": tag,
        "releaseName": name,
        "whatsNew": notes,
        "apkDownloadUrl": apk_url,
        "apkFileName": apk_name,
        "apkSizeBytes": apk_size,
        "publishedAt": published,
        "screenshotUrls": shots[:6],
        "releasePageUrl": data.get("html_url") or f"https://github.com/{owner}/{repo}/releases/latest",
        "deltaManifestUrl": delta_manifest_url,
        "releaseAssets": release_assets,
    }
    return rel, icon_url


def classify_repo(repo_name, description, topics):
    blob = f"{repo_name} {description} {' '.join(topics)}".lower()
    game_words = (
        "game", "fps", "shooter", "horror", "survival", "arcade", "escape",
        "clash", "3d", "opengl", "strategy", "puzzle", "runner", "racing", "rpg", "ward",
    )
    is_game = any(w in blob for w in game_words)
    tab = "games" if is_game else "apps"
    if is_game:
        category = "Strategy" if any(w in blob for w in ("strategy", "puzzle", "chess")) else "Action"
    elif any(w in blob for w in ("chat", "dialer", "call", "msg")):
        category = "Communication"
    elif any(w in blob for w in ("launcher", "widget", "icon", "theme")):
        category = "Personalization"
    elif any(w in blob for w in ("note", "study", "ai", "pdf", "focus")):
        category = "Productivity"
    else:
        category = "Tools"
    return tab, category, is_game


def main():
    out = dict(PRIVATE_RELEASES)
    known_repos = {repo.lower() for _, _, repo in PUBLIC_APPS} | IGNORED_DISCOVERY_REPOS

    for app_id, owner, repo in PUBLIC_APPS:
        try:
            data = fetch_json(f"https://api.github.com/repos/{owner}/{repo}/releases/latest")
            rel, _ = parse_release(data, owner, repo)
            out[app_id] = rel
            print(f"[OK] {app_id}: {rel['versionTag']} ({round(rel['apkSizeBytes']/1024/1024, 2)} MB)")
        except Exception as e:
            print(f"[WARN] {app_id}: {e}")

    discovered = []
    discovery_ok = False
    try:
        repos = fetch_json("https://api.github.com/users/Xcluice/repos?sort=pushed&direction=desc&per_page=100")
        for r in repos:
            if r.get("private") or r.get("archived") or r.get("fork"):
                continue
            repo_name = (r.get("name") or "").strip()
            if not repo_name or repo_name.lower() in known_repos:
                continue
            try:
                data = fetch_json(f"https://api.github.com/repos/Xcluice/{repo_name}/releases/latest")
                rel, icon_url = parse_release(data, "Xcluice", repo_name)
                if not rel["apkDownloadUrl"]:
                    continue
                desc = (r.get("description") or "").strip()
                topics = r.get("topics") or []
                tab, category, is_game = classify_repo(repo_name, desc, topics)
                slug = re.sub(r"[^a-z0-9]", "", repo_name.lower())
                app_id = "gh_" + re.sub(r"[^a-z0-9]+", "_", repo_name.lower()).strip("_")
                display = " ".join(w[:1].upper() + w[1:] for w in re.split(r"[-_ ]+", repo_name) if w) or repo_name
                tags = [t[:1].upper() + t[1:] for t in topics[:3]] or [category, "GitHub Release"]
                discovered.append({
                    "id": app_id,
                    "name": display,
                    "developer": "Xcluice Games" if is_game else "Xcluice",
                    "repoOwner": "Xcluice",
                    "repoName": repo_name,
                    "candidatePackages": [f"com.xcluice.{slug}"],
                    "tab": tab,
                    "category": category,
                    "summary": desc or "Signed Android release published by Xcluice on GitHub Releases.",
                    "tags": tags,
                    "defaultScreenshots": rel["screenshotUrls"],
                    "remoteIconUrl": icon_url,
                    "release": rel,
                })
                print(f"[DISCOVERED] {repo_name}: {rel['versionTag']} ({tab}/{category})")
            except Exception:
                continue
        discovery_ok = True
    except Exception as e:
        print(f"[WARN] Auto-discovery skipped: {e}")

    # Stable order, so the file only changes when a release really changes.
    discovered.sort(key=lambda d: d["repoName"].lower())
    # If the repo listing failed, leave the key out so phones keep the apps they already know.
    if discovery_ok:
        out["_discovered"] = discovered
    if len(sys.argv) > 1:
        target = Path(sys.argv[1])
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(out, separators=(",", ":"), sort_keys=True), encoding="utf-8")
    else:
        assets_dir = Path("app/src/main/assets")
        assets_dir.mkdir(parents=True, exist_ok=True)
        (assets_dir / "catalog_releases.json").write_text(json.dumps(out, indent=2), encoding="utf-8")
    print(f"Wrote catalog with {len(out) - 1} built-in + {len(discovered)} auto-discovered releases.")


if __name__ == "__main__":
    main()
