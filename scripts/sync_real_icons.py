import json
import re
import urllib.request
from pathlib import Path

UA = "XcluicePlay-IconSync/1.0"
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
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/vnd.github+json"})
    with urllib.request.urlopen(req, timeout=15) as r:
        return r.read()

def get_color(repo, branch, cname, fallback):
    if cname == "black": return "#000000"
    if cname == "white": return "#FFFFFF"
    for path in ["app/src/main/res/values/colors.xml", "app/src/main/res/values/ic_launcher_background.xml", "android/app/src/main/res/values/colors.xml"]:
        try:
            txt = fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{path}").decode("utf-8", errors="ignore")
            m = re.search(rf'<color\s+name="{re.escape(cname)}"[^>]*>\s*(#[0-9A-Fa-f]+)\s*</color>', txt)
            if m: return m.group(1)
        except Exception:
            pass
    return fallback

def sanitize(xml_str, repo, branch, fallback):
    return re.sub(r'@color/([A-Za-z0-9_]+)', lambda m: get_color(repo, branch, m.group(1), fallback), xml_str)

def solid_vec(hex_color):
    return f'<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108"><path android:fillColor="{hex_color}" android:pathData="M0,0h108v108h-108z"/></vector>\n'

for app_id, repo, branch, fallback in PUBLIC_REPOS:
    try:
        tree = json.loads(fetch(f"https://api.github.com/repos/Xcluice/{repo}/git/trees/{branch}?recursive=1").decode())
        paths = [t["path"] for t in tree.get("tree", []) if t.get("type") == "blob"]

        pngs = [p for p in paths if re.search(r'mipmap-[^/]+/ic_launcher\.(png|webp)$', p)]
        order = ["xxxhdpi", "xxhdpi", "xhdpi", "hdpi", "mdpi"]
        pngs.sort(key=lambda p: next((i for i, d in enumerate(order) if d in p), 99))
        if pngs:
            best = pngs[0]
            ext = Path(best).suffix
            (RES_NODPI / f"app_icon_{app_id}{ext}").write_bytes(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{best}"))
            print(f"Synced PNG icon for {app_id} from {best}")
            continue

        fg_p = next((p for p in paths if p.endswith(("drawable/ic_launcher_foreground.xml", "drawable-v24/ic_launcher_foreground.xml", "drawable/ic_launcher_fg.xml", "drawable/ic_star.xml"))), None)
        bg_p = next((p for p in paths if p.endswith(("drawable/ic_launcher_background.xml", "drawable/ic_launcher_bg.xml"))), None)
        ic_p = next((p for p in paths if p.endswith("mipmap-anydpi-v26/ic_launcher.xml")), None)

        if bg_p:
            bg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{bg_p}").decode("utf-8", errors="ignore"), repo, branch, fallback)
        else:
            col = fallback
            if ic_p:
                ic_txt = fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{ic_p}").decode("utf-8", errors="ignore")
                m = re.search(r'@color/([A-Za-z0-9_]+)', ic_txt)
                if m: col = get_color(repo, branch, m.group(1), fallback)
            bg_xml = solid_vec(col)

        fg_xml = sanitize(fetch(f"https://raw.githubusercontent.com/Xcluice/{repo}/{branch}/{fg_p}").decode("utf-8", errors="ignore"), repo, branch, "#FFFFFF") if fg_p else solid_vec("#FFFFFF")

        (RES_DRAWABLE / f"ic_app_{app_id}_bg.xml").write_text(bg_xml, encoding="utf-8")
        (RES_DRAWABLE / f"ic_app_{app_id}_fg.xml").write_text(fg_xml, encoding="utf-8")
        (RES_DRAWABLE / f"app_icon_{app_id}.xml").write_text(
            f'<?xml version="1.0" encoding="utf-8"?>\n<layer-list xmlns:android="http://schemas.android.com/apk/res/android">\n    <item android:drawable="@drawable/ic_app_{app_id}_bg" />\n    <item android:drawable="@drawable/ic_app_{app_id}_fg" />\n</layer-list>\n',
            encoding="utf-8"
        )
        print(f"Synced adaptive XML icon for {app_id}")
    except Exception as e:
        print(f"Fallback icon for {app_id}: {e}")
        (RES_DRAWABLE / f"app_icon_{app_id}.xml").write_text(solid_vec(fallback), encoding="utf-8")
