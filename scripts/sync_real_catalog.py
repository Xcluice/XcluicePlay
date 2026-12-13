#!/usr/bin/env python3
"""
Fetches the latest GitHub Releases metadata for all Xcluice Android apps (public + verified private releases)
and bundles app/src/main/assets/catalog_releases.json so Xcluice Play opens instantly
with real versions, sizes, What's New notes, screenshots, and APK URLs — zero token in the app.
"""
import json
import os
import re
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
    "oppocaller": {
        "versionTag": "v1.1.0",
        "releaseName": "OppoCaller v1.1.0",
        "whatsNew": "Polished ColorOS-style dialer UI, refined touch targets, crisp tactile haptics, circular top contact photo header, and fast A-Z contact rail.",
        "apkDownloadUrl": "",
        "apkFileName": "OppoCaller-v1.1.0-release.apk",
        "apkSizeBytes": 0,
        "publishedAt": "2026-12-03",
        "screenshotUrls": [],
        "releasePageUrl": "https://github.com/Xcluice/OppoCaller/releases/latest",
    },
}

TOKEN = os.environ.get("GITHUB_TOKEN", "").strip()

def fetch_json(url):
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "XcluicePlay-CI/1.2",
    }
    if TOKEN:
        headers["Authorization"] = f"Bearer {TOKEN}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.loads(r.read().decode("utf-8"))

def main():
    out = dict(PRIVATE_RELEASES)
    md_img = re.compile(r"!\[[^\]]*\]\((https?://[^\s)]+)\)")
    for app_id, owner, repo in PUBLIC_APPS:
        try:
            data = fetch_json(f"https://api.github.com/repos/{owner}/{repo}/releases/latest")
            tag = data.get("tag_name") or "v1.0.0"
            name = data.get("name") or tag
            notes = (data.get("body") or "").strip() or "Signed release build published on GitHub Releases."
            published = (data.get("published_at") or "")[:10]
            apk_url = ""
            apk_name = ""
            apk_size = 0
            shots = []
            for a in data.get("assets") or []:
                aname = a.get("name") or ""
                dl = a.get("browser_download_url") or ""
                if aname.lower().endswith(".apk") and not apk_url:
                    apk_url = dl
                    apk_name = aname
                    apk_size = int(a.get("size") or 0)
                elif aname.lower().endswith((".png", ".jpg", ".jpeg", ".webp")):
                    shots.append(dl)
            for m in md_img.findall(notes):
                if m not in shots:
                    shots.append(m)
            out[app_id] = {
                "versionTag": tag,
                "releaseName": name,
                "whatsNew": notes,
                "apkDownloadUrl": apk_url,
                "apkFileName": apk_name,
                "apkSizeBytes": apk_size,
                "publishedAt": published,
                "screenshotUrls": shots[:6],
                "releasePageUrl": data.get("html_url") or f"https://github.com/{owner}/{repo}/releases/latest",
            }
            print(f"[OK] {app_id}: {tag} ({round(apk_size/1024/1024, 2)} MB)")
        except Exception as e:
            print(f"[WARN] {app_id}: {e}")

    assets_dir = Path("app/src/main/assets")
    assets_dir.mkdir(parents=True, exist_ok=True)
    (assets_dir / "catalog_releases.json").write_text(json.dumps(out, indent=2), encoding="utf-8")
    print(f"Wrote catalog_releases.json with {len(out)} releases (including private repo releases).")

if __name__ == "__main__":
    main()
