#!/usr/bin/env python3
"""
Syncs real launcher icons from every public Xcluice Android repo during CI.
Fixes:
- Authenticates GitHub API requests with GITHUB_TOKEN so CI never hits the 60 req/hr rate limit
- Parses AndroidManifest.xml + adaptive-icon XML (<background>/<foreground>) to resolve custom drawable names (e.g. ic_bg / ic_fg)
- Preserves existing committed icons instead of overwriting with blank solid rectangles on errors
"""
import json
import os
import re
import urllib.request
from pathlib import Path

UA = "XcluicePlay-IconSync/2.0"
TOKEN = os.environ.get("GITHUB_TOKEN", "").strip()
RES_DRAWABLE = Path("app/src/main/res/drawable")
RES_NODPI = Path("app/src/main/res/drawable-nodpi")
RES_DRAWABLE.mkdir(parents=True, exist_ok=True)
RES_NODPI.mkdir(parents=True, exist_ok=True)

PUBLIC_REPOS = [
    ("dieforwin", "Dieforwin", "main", "#131B21"),
    ("minimilitia3d", "MiniMilitia3D", "main", "#131B21"),
    ("jetstrike", "Jetstrike", "main", "#0C4A6E"),
    ("oreogem", "OreoGem", "main", "#0F172A"),
    ("pexipdf", "pexipdf", "main", "#0B0F19"),
    ("xcluice_chat", "Xcluice", "android-app", "#111214"),
    ("custosis", "Custosis", "main", "#141416"),
    ("sniptext", "Klyne", "main", "#18181B"),
    ("oppocaller", "OppoCaller", "main", "#0F172A"),
    ("digitalwellbeing", "DigitalWellbeing", "main", "#00897B"),
    ("blitz", "Blitz", "main", "#0F172A"),
    ("ytgrab", "Ytgrab", "main", "#18181B"),
    ("secretspace", "SecretSpace", "main", "#111214"),
    ("glyde", "glyde-keyboard", "main", "#111214"),
    ("salah", "Salah", "main", "#000000"),
    ("manzil", "Manzil", "main", "#0F172A"),
    ("iconstudio", "Iconstudio", "main", "#111214"),
    ("jarvis", "Jarvis", "main", "#111214"),
    ("syllabustracker", "SyllabusTracker", "main", "#111214"),
    ("frostweather", "FrostWeather", "main", "#0F172A"),
    ("geminishell", "GeminiShell", "main", "#111214"),
]


def fetch(url):
    headers = {"User-Agent": UA, "Accept": "application/vnd.github+json"}
    if TOKEN and "api.github.com" in url:
        headers["Authorization"] = f"Bearer {TOKEN}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as r:
        return r.read()


def get_color(repo, branch, paths, cname, fallback):
    if cname == "black":
        return "#000000"
    if cname == "white":
        return "#FFFFFF"
    color_files = [p for p in paths if re.search(r"values[^/]*/(colors|ic_launcher_background|themes|styles)\.xml$", p)]
    for path in color_files:
        try:
            txt = fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{path}").decode("utf-8", errors="ignore")
            m = re.search(rf'<color\s+name="{re.escape(cname)}"[^>]*>\s*(#[0-9A-Fa-f]+)\s*</color>', txt)
            if m:
                return m.group(1)
        except Exception:
            pass
    return fallback


def sanitize(xml_str, repo, branch, paths, fallback):
    return re.sub(
        r"@color/([A-Za-z0-9_]+)",
        lambda m: get_color(repo, branch, paths, m.group(1), fallback),
        xml_str,
    )


def solid_vec(hex_color):
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" '
        'android:width="108dp" android:height="108dp" '
        'android:viewportWidth="108" android:viewportHeight="108">'
        f'<path android:fillColor="{hex_color}" android:pathData="M0,0h108v108h-108z"/>'
        "</vector>\n"
    )


def find_drawable_xml(paths, res_name):
    candidates = [
        p for p in paths
        if re.search(rf"(drawable|mipmap)(-[^/]+)?/{re.escape(res_name)}\.xml$", p)
        and "anydpi" not in p
    ]
    if not candidates:
        return None
    candidates.sort(key=lambda p: (0 if "/drawable/" in p else 1, len(p)))
    return candidates[0]


def fetch_tree(repo, branch):
    try:
        return branch, json.loads(fetch(f"https://api.github.com/repos/Xcluice/{repo}/git/trees/{branch}?recursive=1").decode())
    except Exception:
        info = json.loads(fetch(f"https://api.github.com/repos/Xcluice/{repo}").decode())
        default_br = info.get("default_branch", "main")
        return default_br, json.loads(fetch(f"https://api.github.com/repos/Xcluice/{repo}/git/trees/{default_br}?recursive=1").decode())


for app_id, repo, branch, fallback in PUBLIC_REPOS:
    existing_xml = RES_DRAWABLE / f"app_icon_{app_id}.xml"
    try:
        resolved_branch, tree = fetch_tree(repo, branch)
        paths = [t["path"] for t in tree.get("tree", []) if t.get("type") == "blob"]

        # 1. Detect icon resource name from AndroidManifest.xml (defaults to ic_launcher)
        icon_name = "ic_launcher"
        manifest_p = next((p for p in paths if p.endswith("AndroidManifest.xml")), None)
        if manifest_p:
            try:
                mtxt = fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{manifest_p}").decode("utf-8", errors="ignore")
                mm = re.search(r'android:icon="@(?:mipmap|drawable)/([A-Za-z0-9_]+)"', mtxt)
                if mm:
                    icon_name = mm.group(1)
            except Exception:
                pass

        # 2. Prefer high-res raster icon (xxxhdpi -> mdpi) if available
        pngs = [
            p for p in paths
            if re.search(rf"(mipmap|drawable)-[^/]+/{re.escape(icon_name)}\.(png|webp)$", p)
            or re.search(r"mipmap-[^/]+/ic_launcher\.(png|webp)$", p)
        ]
        order = ["xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "mdpi", "nodpi"]
        pngs.sort(key=lambda p: next((i for i, d in enumerate(order) if d in p), 99))
        if pngs:
            best = pngs[0]
            ext = Path(best).suffix
            # Remove any conflicting xml with same resource name before writing raster
            if existing_xml.exists():
                existing_xml.unlink()
            (RES_NODPI / f"app_icon_{app_id}{ext}").write_bytes(
                fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{best}")
            )
            print(f"[OK] Synced raster icon for {app_id} from {best}")
            continue

        # 3. Parse adaptive-icon XML (<background> & <foreground>) to find real layer names
        ic_p = next(
            (p for p in paths if re.search(rf"(mipmap|drawable)-anydpi-v26/{re.escape(icon_name)}\.xml$", p)),
            next((p for p in paths if p.endswith("mipmap-anydpi-v26/ic_launcher.xml")), None),
        )
        bg_ref = None
        fg_ref = None
        if ic_p:
            ic_txt = fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{ic_p}").decode("utf-8", errors="ignore")
            m_bg = re.search(r'<background[^>]+android:drawable="(@(?:drawable|mipmap|color)/[A-Za-z0-9_]+)"', ic_txt)
            m_fg = re.search(r'<foreground[^>]+android:drawable="(@(?:drawable|mipmap|color)/[A-Za-z0-9_]+)"', ic_txt)
            if m_bg:
                bg_ref = m_bg.group(1)
            if m_fg:
                fg_ref = m_fg.group(1)

        # Resolve background XML
        bg_xml = None
        if bg_ref and bg_ref.startswith("@color/"):
            bg_xml = solid_vec(get_color(repo, resolved_branch, paths, bg_ref.split("/", 1)[1], fallback))
        elif bg_ref and "/" in bg_ref:
            bg_p = find_drawable_xml(paths, bg_ref.split("/", 1)[1])
            if bg_p:
                bg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{bg_p}").decode("utf-8", errors="ignore"), repo, resolved_branch, paths, fallback)
        if not bg_xml:
            bg_p = next((p for p in paths if p.endswith(("drawable/ic_launcher_background.xml", "drawable/ic_launcher_bg.xml", "drawable/ic_bg.xml"))), None)
            if bg_p:
                bg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{bg_p}").decode("utf-8", errors="ignore"), repo, resolved_branch, paths, fallback)
            else:
                bg_xml = solid_vec(fallback)

        # Resolve foreground XML
        fg_xml = None
        if fg_ref and "/" in fg_ref and not fg_ref.startswith("@color/"):
            fg_p = find_drawable_xml(paths, fg_ref.split("/", 1)[1])
            if fg_p:
                fg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{fg_p}").decode("utf-8", errors="ignore"), repo, resolved_branch, paths, "#FFFFFF")
        if not fg_xml:
            fg_p = next(
                (p for p in paths if p.endswith((
                    "drawable/ic_launcher_foreground.xml",
                    "drawable-v24/ic_launcher_foreground.xml",
                    "drawable/ic_launcher_fg.xml",
                    "drawable/ic_fg.xml",
                    "drawable/ic_star.xml",
                ))),
                None,
            )
            if fg_p:
                fg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{resolved_branch}/{fg_p}").decode("utf-8", errors="ignore"), repo, resolved_branch, paths, "#FFFFFF")

        # Only write adaptive XML if we actually resolved a real foreground vector (never overwrite with a blank white square)
        if fg_xml and "<vector" in fg_xml or (fg_xml and "<layer-list" in fg_xml) or (fg_xml and "<inset" in fg_xml):
            (RES_DRAWABLE / f"ic_app_{app_id}_bg.xml").write_text(bg_xml, encoding="utf-8")
            (RES_DRAWABLE / f"ic_app_{app_id}_fg.xml").write_text(fg_xml, encoding="utf-8")
            existing_xml.write_text(
                f'<?xml version="1.0" encoding="utf-8"?>\n'
                f'<layer-list xmlns:android="http://schemas.android.com/apk/res/android">\n'
                f'    <item android:drawable="@drawable/ic_app_{app_id}_bg" />\n'
                f'    <item android:drawable="@drawable/ic_app_{app_id}_fg" />\n'
                f'</layer-list>\n',
                encoding="utf-8",
            )
            print(f"[OK] Synced adaptive XML icon for {app_id} (bg={bg_ref}, fg={fg_ref})")
        else:
            if not existing_xml.exists():
                existing_xml.write_text(solid_vec(fallback), encoding="utf-8")
            print(f"[WARN] Could not resolve vector foreground for {app_id}; kept existing/fallback")
    except Exception as e:
        print(f"[WARN] Fallback icon for {app_id}: {e}")
        if not existing_xml.exists():
            existing_xml.write_text(solid_vec(fallback), encoding="utf-8")
