# Xcluice Play developer MCP

Lets an agent publish, update and delete apps on Xcluice Play, signed in as the Xcluice developer account.
It does exactly what the Android app's developer screen does: APKs/icons/screenshots go to the Supabase
`play-assets` bucket and the listing is a row in `play_apps`. No GitHub token involved.

Endpoint: `https://<project>.vercel.app/mcp` (Streamable HTTP).
Auth: standard OAuth 2.1 (discovery, dynamic client registration, authorization code + PKCE, refresh tokens), which is what Gemini needs.
On the consent page enter `MCP_API_KEY` to approve. Clients without OAuth can still send `Authorization: Bearer <MCP_API_KEY>`.

## Tools
| Tool | What it does |
|---|---|
| `upload_release` | New app (name + package_name + APK) or a new version of an existing app (`app_id`). Old APK is cleaned up. 50 MB limit. |
| `update_release` | Edit version, notes (replace/append), name, summary, tab, category, tags, icon, screenshots; swap the APK. |
| `delete_release` | Remove an app, its listing and files (needs `confirm` = app id). |
| `list_real_apps` | Every app as users see it: tags, description, category, spotlight card settings (built-in apps are read from the app source, your edits merged on top). |
| `update_real_app` | Edit tags, description, name, category, tab, screenshots, icon, order, hide/show and the featured card (badge, headline, gradient colours) of any app, no release needed. |
| `set_spotlight` | Replace the Spotlight Releases / Featured Games cards for a tab in one call. |
| `reset_real_app`, `list_overrides` | Undo edits / see them all. |
| `list_apps`, `get_app`, `whoami` | Read. |
| `list_files`, `delete_file` | Tidy storage; refuses files an app still uses. |

APK/icon/screenshot are given as an `https` `url` (preferred) or `base64`. A failed upload leaves nothing behind.
Only apps owned by the developer account can be changed (Supabase row-level security enforces it too).

## Environment variables (Vercel)
- `MCP_API_KEY` secret for MCP clients. Server refuses everything if unset.
- `DEV_EMAIL`, `DEV_PASSWORD` login of the developer account (mominx).
- Optional: `OAUTH_CLIENT_ID` / `OAUTH_CLIENT_SECRET` for connector forms that ask for a fixed client (redirect must be https or localhost).
- Optional: `PUBLIC_URL` to force the issuer URL.
- Optional: `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY` (default to the project the app uses).

## Develop
`npm install && npm test` runs an end-to-end test against a fake Supabase.

## Connect
Give the connector the URL `https://<project>.vercel.app/mcp`. It discovers OAuth by itself; approve once with your key.

## Store curation
Edits are rows in the Supabase `play_overrides` table (public read, only the `mominx` account can write). Xcluice Play v1.8.9+ reads it on launch and pull-to-refresh.
