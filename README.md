# ChatCraft Server Plugin (owner program)

This Spigot/Paper plugin (1.8.8+, Java 8) gets your server **free visibility in
the ChatCraft app's server list**. After a one-time verification, the app shows
your server to players browsing for servers — featured placement, language
matched, no payment and no ads on your side.

## Install

1. Drop `ChatCraft-<version>.jar` into your server's `plugins/` folder and
   start the server once (it creates `plugins/ChatCraft/config.yml`).
2. Optionally edit `plugins/ChatCraft/config.yml`:
   - `name` — display name in the app (default: your `server.properties` motd)
   - `listing: false` — stay verified but stop appearing in the Featured list
   - `languages: [en, pt]` — languages your server is listed under
   - `address: play.example.com:25565` — your public address (used by `/chatcraft verify`)
   - `vote-links:` — up to 3 https vote links shown in the app
3. In game, as an operator: `/chatcraft verify` (or `/chatcraft verify host[:port]`).
4. Open the printed link **on your phone with the ChatCraft app** and confirm.
   The app relays a one-time token to your server; verification completes and the
   plugin stores credentials in `plugins/ChatCraft/credentials.yml`
   (file permissions are set to owner-only, `rw-------`).
5. Check `/chatcraft status` any time: verified or not, listed or not, and the
   last heartbeat result.

## What the plugin sends

Every 60 minutes (and once at startup and right after a successful
verification) the plugin sends one HTTPS heartbeat to
`https://api.chatcraft.app/owner/v1/heartbeat` with exactly these fields —
**nothing else, no player data is ever sent**:

```json
{
  "name": "My Server",
  "languages": ["en"],
  "listing": true,
  "premium": true,
  "gameVersion": "1.8.8",
  "pluginVersion": "1.0.0",
  "voteLinks": ["https://vote.example.com"]
}
```

The heartbeat is authenticated with `Authorization: Bearer <affiliationId>:<key>`
from `plugins/ChatCraft/credentials.yml`. **The key is a bearer secret: it is
never logged and never sent anywhere except that header.** If the backend
answers 401, the plugin logs "key rejected, run /chatcraft verify again" —
re-run `/chatcraft verify` to get fresh credentials.

Verification itself (`/chatcraft verify`) sends only your server address
(`host`, `port`) and your player UUID; the token that comes back is single-use,
expires after 15 minutes, and is never logged.

A Featured server that sends no heartbeat for 1 day stops being served, so
keep the plugin enabled.

## Commands

| Command | Permission | What it does |
|---|---|---|
| `/chatcraft verify [host[:port]]` | `chatcraft.admin` (ops by default) | Starts verification; prints the link to open in the ChatCraft app |
| `/chatcraft status` | `chatcraft.admin` (ops by default) | Shows verified/listed state and the last heartbeat result |

## Build

```
./gradlew build
```

produces a single `build/libs/ChatCraft-<version>.jar` (shadow jar, no
obfuscation). Compile target is Java 8; the Spigot API 1.8.8 is `compileOnly`
and Gson is the one shipped inside the server jar, so the plugin bundles
nothing extra.
