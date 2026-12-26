# SONIQ handoff (26 Dec 2026)

Written summary of the chat, not a word-for-word transcript. Read this first.

## What the owner asked for, in order
1. UI like the reference screenshots/video (tablet settings + KatMusic desktop): navy/black, blue #3D91FF, floating mini player, sidebar.
2. Not a device-music player: streams licensed music from their server, no downloads.
3. Two APKs: demo (300-400 sample songs) and real (login).
4. Friend's feedback: "UI is good, just make it a bit more black".
5. Spotify login that loads playlists and artists, plus a website for the redirect.
6. Paid subscription: ATLOS (crypto) and FamGateway (UPI), inside the app.
7. API base for everything: https://soniq.vampiremart.store/api
8. Windows .exe with the same UI.
9. Discord Rich Presence in exe and APK.
Replies should be short, casual and phone-friendly.

## Done
- Android (Kotlin/Compose) in `app/`, flavors `demo` and `real`. Builds passed up to the payments commit.
- Spotify PKCE sign-in (`Spotify.kt`), redirect pages in `docs/`.
- Premium screen (`Premium.kt`) and Cloudflare Worker in `payments/` (passed simulated tests only).
- Windows app (Electron) in `desktop/`, built by `.github/workflows/windows.yml`. UI checked in a headless browser, not on Windows.
- Discord status for Windows (`desktop/discord.js`), tested against a fake Discord pipe. On/off switch in Settings.

## Not done
- **Discord status in Windows:** set `CLIENT_ID` in `desktop/discord.js` (Application ID from discord.com/developers).
- **Discord status in Android:** not written. Official route is the Discord Social SDK (1.10+), which can set presence without account linking if the Discord app is signed in. The SDK AAR comes from the developer portal; don't commit it to this public repo. Don't use user-token libraries (account ban risk).
- **Spotify:** enable GitHub Pages (main, /docs), create a Spotify app with redirect `https://itzzdeadwarrior6.github.io/sirh/callback.html`, add repo variable `SPOTIFY_CLIENT_ID`. Dev mode allows 5 users and needs Premium. Not on Windows yet.
- **Payments:** deploy the Worker (domain must be on Cloudflare), set KV id, prices, ATLOS merchant ID and secrets `FAM_API_KEY`, `ATLOS_API_SECRET`, `ADMIN_KEY`. Never commit secrets. No real payment tested. Premium does not lock any content yet: the music server must check `/api/premium`. FamGateway is unofficial.
- **Music server:** the app assumes `POST /api/login` and `/api/register` (email, password -> token) and `GET /api/songs` (id, title, artist, url, art, duration seconds). `/songs` is an assumption; get the server code.
- No notification/background playback controls in Android. Google/Discord login not added. Nothing has been run on a real device by Claude; the owner reported the friend liked the Android UI.

## Downloads
Repo -> Actions -> latest green run -> Artifacts (`SONIQ-demo-apk`, `SONIQ-real-apk`, `SONIQ-windows`).
