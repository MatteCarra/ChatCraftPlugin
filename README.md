# ChatCraft Server Plugin

> **NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.**

**Put your server on your staff's and your players' phones.** One free plugin for Spigot and Paper
(1.8.8+, Java 8, Minecraft Java Edition only) connects your server to the
[ChatCraft](https://chatcraft.app) app on Android and iOS:

- **Phone notifications for players (opt-in, end-to-end encrypted):** for example vote reminders 24 hours after a
  vote, event alerts or sold-auction alerts, sent from your other plugins with one console command or the small
  [Java API](#api-for-other-plugins). Players opt in with a QR code on PC or one tap on their phone; every
  notification has Mute and Report, and daily limits keep it from becoming spam.
  [Details](#phone-notifications-for-players)
- **Staff alerts and one-tap moderation:** `/report` and console alerts reach your moderators as an
  encrypted push, with the actions you define (kick, mute, ...) running under the staff member's own permissions.
  [Details](#staff-toolkit)
- **A free Featured spot in the app's server list**, shown to players whose language matches yours, plus up to
  3 **vote links** in the app. No payment, no ads on your side.
  [Install](#install)
- **Server directives (zero setup, no verification required):** control ChatCraft client behaviour on your server,
  starting with disabling the app's automatic join announcement by default just by installing the plugin.
  [Details](#server-directives)

**Open source (Apache-2.0), unobfuscated Java 8 jar, nothing bundled.** The hourly heartbeat never carries player
names, player counts or chat; staff alerts and player notifications travel end-to-end encrypted, and ChatCraft
never stores or needs notification content. Everything the plugin sends is listed under
[What the plugin sends](#what-the-plugin-sends), and an automated test pins the heartbeat to exactly the listed
fields (eight, plus the `notifications` block when you turn notifications on). Network calls run on a background thread and never stall the server thread. Verification takes about a
minute and needs no web account.

## Install

Download the jar from GitHub Releases, Hangar, SpigotMC or Modrinth, then:

1. Drop `ChatCraft-<version>.jar` into your server's `plugins/` folder and
   start the server once (it creates `plugins/ChatCraft/config.yml`).
2. Optionally edit `plugins/ChatCraft/config.yml`:
   - `name` — the name your server is listed under in the app (2 to 32 characters, no colour codes or emoji). Required for listing: set it here or with `/chatcraft name <text>`; without one the server is not listed
   - `listing: false` — stay verified but stop appearing in the Featured list
   - `languages: [en, pt]` — languages your server is listed under
   - `address: play.example.com:25565` — your public address (used by `/chatcraft verify`)
   - `vote-links:` — up to 3 https vote links shown in the app
3. In game, as an operator: `/chatcraft verify` (or `/chatcraft verify host[:port]`).
4. Open the printed link **on your phone with the ChatCraft app installed** (verification needs it) and confirm.
   The app relays a one-time token to your server; verification completes and the
   plugin stores credentials in `plugins/ChatCraft/credentials.yml`
   (file permissions are set to owner-only, `rw-------`).
5. Set the name your server is listed under: `name:` in `config.yml` or `/chatcraft name <text>`. Without a valid name the server stays verified but is not listed, and the plugin reminds you until you set one or set `listing: false`.
6. Check `/chatcraft status` any time (it also tells you when a newer plugin version exists): verified or not, listed or not, and the
   last heartbeat result.

## What the plugin sends

Every 60 minutes (and once at startup, right after a successful verification,
and when `/chatcraft directives` changes a setting; with phone notifications on,
also on `/chatcraft status` and after `/chatcraft notify rotate`) the plugin
sends one HTTPS heartbeat to `https://api.chatcraft.app/owner/v1/heartbeat` with
exactly these fields — **nothing else, no player data, no chat**:

```json
{
  "name": "My Server",
  "languages": ["en"],
  "listing": true,
  "premium": true,
  "gameVersion": "1.8.8",
  "pluginVersion": "1.2.0",
  "voteLinks": ["https://vote.example.com"],
  "directives": {
    "join_announcement": "off"
  }
}
```

`directives` mirrors your server's active directives (currently `join_announcement`:
`"off"` or `"on"`). The plugin also pushes the same directives directly to
connected ChatCraft clients over the `chatcraft:directives` plugin channel
(`CC|Directives` on 1.8–1.12), which works even when the server is not verified
and never inspects or intercepts player chat.

`premium` is true when the server runs in online mode, or when the players who
joined have Mojang account UUIDs: of the last 10 distinct players since startup,
counting only version 4 (Mojang) and version 3 (offline) UUIDs, all are version 4.
This also works when the server sits behind a proxy. The last result
is kept in `plugins/ChatCraft/notify-state.yml` and used until the next such join,
so a server switched from online mode to cracked is still sent as premium until
the first offline UUID joins. Only the true/false result is sent, never a UUID.

**Behind a proxy:** if players can reach your server's port directly, around the
proxy, they can join with a spoofed UUID (and so receive another player's
personal notification link). Firewall that port, as you already must for operator
permissions.

Only with `notifications.enabled: true`, the heartbeat also carries your topics
(an opaque id, the daily limit and the restricted flag of each) and whether
personal notifications are on:

```json
"notifications": {
  "topics": [{"ref": "<opaque id>", "maxPerDay": 3, "restricted": false}],
  "personal": true
}
```

Topic names and descriptions are not in it. The answer holds the state (active,
paused or off) and counts only. The plugin makes these other notification calls
to `https://api.chatcraft.app`, with the same authentication:

| When | What is sent |
|---|---|
| A player asks for a personal or restricted-topic link | the player's per-server id, or the topic's id |
| A notification is sent | topic or player, its per-server id, a random id against double delivery, the encrypted message |
| `/chatcraft notify rotate confirm` | nothing but the authentication |
| `/chatcraft appeal <text>` | your text |

Only when a staff phone is enrolled: each `/report` or `/chatcraft alert` is sent to
`https://relay.chatcraft.app/v1/push`. Each request holds, per staff device, its platform, its push token and the
alert encrypted with that device's key, signed with a key the plugin keeps in `push-key.der`. The relay sees the
ciphertext, the push tokens and your server's IP. The alert text itself (which can contain player names and the
reason a player typed) is only ever in the ciphertext.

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
| `/chatcraft` or `/chatcraft help` | everyone | Lists only the commands the sender may use (click one to type it), with a hint when the server is not verified yet |
| `/chatcraft verify [host[:port]]` | `chatcraft.admin` (ops by default) | Starts verification; prints the link to open in the ChatCraft app |
| `/chatcraft status` | `chatcraft.admin` (ops by default) | Shows verified/listed state and the last heartbeat result; with notifications on, sends a heartbeat first and adds their state, subscriber counts and sends against the limits |
| `/chatcraft staff [host[:port]]` | `chatcraft.staff` (ops by default) | Prints the single-use enrolment link (15 min) for a staff phone |
| `/chatcraft name [text]` | `chatcraft.admin` (ops by default) | Shows or sets the name the server is listed under (a `name` in `config.yml` wins). Without a valid name the server is not listed |
| `/chatcraft directives [join-announcement <on\|off>]` | `chatcraft.admin` (ops by default) | Shows or toggles server directives saved in `directives.yml` (`directives.join-announcement` in `config.yml` wins if set) |
| `/chatcraft staff list` | `chatcraft.admin` (ops by default) | Lists the enrolled staff phones by name, platform and last seen |
| `/chatcraft staff remove <name>` | `chatcraft.admin` (ops by default) | Removes a staff member's enrolled devices by name |
| `/chatcraft alert <text>` | `chatcraft.admin` (ops by default) | Raises a console alert to all enrolled staff devices |
| `/report <player> [reason]` | any player, when `reports: true` | Raises a report alert (rate-limited by `report-cooldown-seconds`) |
| `/chatcraft subscribe [topic\|personal]` | `chatcraft.subscribe` (everyone by default) | Without an argument, lists what the player can subscribe to; with one, gives the link |
| `/chatcraft notify <topic> <text>` | `chatcraft.notify` (ops by default) | Sends a topic notification |
| `/chatcraft notify player <name> [--in <duration>] <text>` | `chatcraft.notify` | Sends a personal notification now or later |
| `/chatcraft notify link <topic>` | `chatcraft.notify` | Prints a topic's reusable link (not for restricted topics) |
| `/chatcraft notify rotate confirm` | `chatcraft.admin` | Removes every phone subscription and starts over |
| `/chatcraft appeal <text>` | `chatcraft.admin` | Asks for a review when notifications are paused or off (at most 1000 characters) |

The `notify` commands also work from the console, so any plugin that can run a
console command can send notifications.

`--in` takes a delay in days, hours and minutes, in that order, up to `30d`:
`--in 90m`, `--in 24h`, `--in 1d12h`, `--in 2h30m`. Anything else (seconds, `1h30`, units
out of order) is refused with a line that shows the format again.

```
/chatcraft notify player Steve --in 24h Your vote is ready again!
```

## Server directives

Installing the plugin automatically tells ChatCraft clients to disable the
automatic join announcement on your server (`join_announcement: off`), with
**no verification or configuration required**.

- **In-game toggle:** `/chatcraft directives` shows the active setting and where
  it comes from (`default`, `command`, or `config`). Run
  `/chatcraft directives join-announcement <on|off>` to save the choice to
  `plugins/ChatCraft/directives.yml`, broadcast it immediately to online
  ChatCraft clients, and sync it on the heartbeat if verified.
- **Config override:** uncommenting `directives.join-announcement` (`true` or
  `false`) in `plugins/ChatCraft/config.yml` overrides `directives.yml` and
  `/chatcraft directives`.
- **How it works:** the plugin registers the `chatcraft:directives` plugin
  channel (`CC|Directives` on 1.8–1.12) and sends the current directives JSON
  when a client registers the channel, sends `{"t":"hello","v":1}`, or when an
  admin changes a directive. The plugin never registers a chat listener or
  inspects player chat.

## Staff toolkit

Players you grant `chatcraft.staff` to (in your permission plugin; ops have it by
default) enrol a phone once: `/chatcraft staff` prints a link
(`https://api.chatcraft.app/s?...`); open it in the ChatCraft app, which connects to
your server, registers the `chatcraft:staff` plugin channel and enrols the device.
From then on every alert — a player's `/report` or your `/chatcraft alert <text>` —
is sent to every enrolled device as an **encrypted push** (AES-256-GCM with a
per-device key made by the app; the relay only sees ciphertext, push tokens and IPs)
and, when the staff member is online, also in-session. In the app the staff member
sees the alert and can run your `staff-actions` templates (kick, mute, ...), which
the app sends as ordinary chat commands **as the staff player** — your server's own
permissions apply; the plugin never runs commands for staff.

Limits and rules: 3 devices per player, 30 per server; devices not seen for 30 days
are pruned, and a player who lacks `chatcraft.staff` when the plugin checks loses their
devices. The check runs about 5 seconds after a join (and is retried for up to a minute
while an AuthMe login is still pending; if the login takes longer, the check waits for the next join), never
inside the join tick. The plugin sends at most 100 pushes per hour across all staff, counted per device;
players' `/report` alerts may use at most 60 of them so console alerts always have
room. A batch that only partly fits is sent in part; the excess is dropped with a log
line and in-session delivery is unaffected. Pushes are sent on a background thread, so
a slow relay never stalls the server. A staff phone that is connected but in the
background gets the alert in-session silently, so if its push is dropped it is not
notified at all. Because the check removes devices of anyone without `chatcraft.staff`,
a permission plugin that grants it per world, or very late, can still drop a valid
enrolment (the staff member enrols again). Behind ViaVersion the channel name can differ between
plugin and app; staff messages are then not delivered. Pushes go through the
relay's signed `POST /v1/push` route with per-server, per-IP and global budgets.

Known gap: a staff member who loses `chatcraft.staff` and never joins again keeps
receiving report pushes until you run `/chatcraft staff remove <name>` or their
devices go stale after 30 days. Removing the ChatCraft app / deleting the server in
the app stops alerts on the phone immediately, but the plugin keeps the device entry
until removal or staleness (the phone may be offline, so the plugin is not told).

## Phone notifications for players

Players who opt in get your notifications on their phone through the ChatCraft app. ChatCraft never stores or needs
notification content: the plugin encrypts every message before it leaves your server. What the plugin sends in
addition: topic ids derived with a secret only your server has, with their daily limits and restricted flag; per-server
ids of players who ask for personal notifications (never names or UUIDs); encrypted notifications; your appeal text.
**Public topics are public**: anyone with the link can subscribe and read them. Use `permission` to restrict who can
subscribe, and staff alerts for anything confidential. **Do not reward players for subscribing or for tapping a
notification**: perks must not depend on an out-of-game product, and `NotificationOpenedEvent` proves nothing (any
client can send any id). The plugin keeps the list of players it issued personal links to and the pending scheduled
notifications on your server only (`notify-personal.yml`, `notify-schedule.yml`); they never leave it until sent.

Tapping a server notification tells that server you came from ChatCraft. Players
need a version of the ChatCraft app that supports server notifications.

### Setup

Verify the server first (see Install). Then add a `notifications` section to
`plugins/ChatCraft/config.yml` and restart the server (there is no reload
command). A `config.yml` made by an older version does not contain the section:
add it yourself.

```yaml
notifications:
  enabled: true           # default false
  topics:                 # at most 10
    - id: events          # [a-z0-9-]{1,24}; not personal, player, link or rotate
      name: "Events"      # required, 1 to 40 characters, shown to players
      description: "When a server event starts"   # optional, at most 100 characters
      max-per-day: 3      # required, 1 to 99; ChatCraft applies its own ceiling
      listed: true        # default true; false hides it from /chatcraft subscribe
      permission: ""      # a permission node makes the topic restricted
  personal: true          # default false
  skip-if-online: true    # default true: no personal push while the player is online here
```

An invalid or repeated topic is dropped with a console warning. At the first
start with `enabled: true` the plugin creates a **notify secret** in
`credentials.yml`. Every id and key comes from it: keep it private and back it up
with the server (without it, players have to subscribe again). Encryption needs
AES-256, so Java 8u161 or newer.

### Topics and who can subscribe

| Topic | In `/chatcraft subscribe` | Link |
|---|---|---|
| Public (default) | listed | reusable, anyone who has it can subscribe |
| Hidden (`listed: false`) | not listed; `/chatcraft subscribe <id>` still gives its link | reusable, **just as public** |
| Restricted (`permission`) | only for players with the permission | single-use, 15 minutes, tied to the request |

- **The permission is checked only when the link is given out.** A player who
  later loses it keeps receiving the topic. To cut them off, change the topic's
  `id` (everyone allowed subscribes again) or run `/chatcraft notify rotate confirm`.
- **Changing a topic's `id` makes a new topic:** nobody is subscribed to it, and
  the old subscriptions get nothing more (they are deleted after 30 days).
- `/chatcraft notify rotate confirm` removes every subscription, and empties the
  personal-link list and the scheduled notifications. Use it if `credentials.yml`
  leaked.

### Links in chat, and offline-mode servers

Players type `/chatcraft subscribe`, click, and confirm in the app (a PC shows a
QR code for the phone). Other plugins can offer a link with
`offerSubscription` (below), for example in a welcome message, an NPC or a menu.

Personal and restricted links belong to one player. For a player with an
offline-mode UUID:

- `/chatcraft subscribe` always gives the link, so your login plugin must block
  commands until the player has logged in (AuthMe does by default). Without a
  login plugin, anyone who joins under a name can get that name's notifications.
- `offerSubscription` gives it only once the player **has logged in**, and
  AuthMe is the only login plugin it can ask. Call it after the login, not on
  join; without AuthMe it offers public topics only.

**The link quota is shared by the whole server:** 120 personal or restricted link
requests per hour, for all players together. Don't offer these links to everyone
automatically on every join. Public topic links do not use the quota. For a
message on every join, use a clickable part that runs `/chatcraft subscribe personal`
(or the topic id) instead: the link is made only when the player clicks.

### Sending

- Text is plain, at most 200 characters (longer text is cut). The app removes
  colour codes written with `§` and shows web links and addresses as `…`; `&`
  colour codes appear as typed.
- Personal notifications reach only players who asked for a personal link on this
  server. For anyone else the command answers that the player has not asked.
- With `skip-if-online`, a personal notification is not pushed while the player
  is online here (judged when it is sent).
- `--in` delays are at most 30 days (format under [Commands](#commands)). Scheduled notifications
  survive restarts; at most 5 wait per player (the oldest is dropped) and 10,000 in all.
- If ChatCraft cannot be reached, a send is retried for a few minutes. Pending
  retries are lost on a restart.
- ChatCraft limits sends (starting values, may change): per 24 hours at most 3
  per topic and 6 across all topics; per player 10 an hour and 50 a day.

### Recipes

Run these as **console commands** from the other plugin's rewards or actions, with
that plugin's own placeholder for the player's name.

```
# VotingPlugin: in the vote rewards, a reminder when the vote is ready again
chatcraft notify player %player% --in 24h Your vote is ready again!

# Auction plugin: in the "item sold" action (use its seller placeholder)
chatcraft notify player %player% Your auction item was sold.

# Scheduler plugin: a topic message before an event
chatcraft notify events The event starts in 10 minutes!
```

Every command with `--in` adds another reminder: with several vote sites a player
may get several. To replace the waiting one instead, use the API with a `key`.

### API for other plugins

A Bukkit service, in `app.chatcraft.plugin.api`. Add `softdepend: [ChatCraft]` to
your `plugin.yml` and compile against the ChatCraft jar (`compileOnly`).

```java
ChatCraftNotifications chatCraft =
        Bukkit.getServicesManager().load(ChatCraftNotifications.class); // null without ChatCraft

void notifyTopic(String topicId, String text);
void notifyPlayer(UUID player, String text);                       // NotifyOptions.defaults()
void notifyPlayer(UUID player, String text, NotifyOptions options); // defaults() or always()
void notifyPlayerAt(UUID player, String text, Instant when);
void notifyPlayerAt(UUID player, String text, Instant when, String key);
void offerSubscription(Player player, String topicIdOrPersonal);   // a topic id or "personal"
```

- Every method may be called from any thread. They return nothing and report
  nothing about subscribers; a notification that cannot be sent is dropped,
  usually without a log line.
- `NotifyOptions.always()` pushes even while the player is online.
  `notifyPlayerAt` always follows `skip-if-online`.
- `notifyPlayerAt` with the same player and `key` replaces the waiting one; a
  `null` key never replaces. A time in the past is sent within about a minute.
  Unlike `--in`, there is no 30-day limit. It reads `credentials.yml` on the
  calling thread.
- `NullPointerException`: a `null` `player` (every method that has one), `null`
  `options`, `null` `when`, or a `null` `topicIdOrPersonal`.
- A `null` or empty `text`, and a `null` or unknown `topicId` in `notifyTopic`,
  send nothing and throw nothing.
- `offerSubscription` shows nothing to a player who is offline, lacks a
  restricted topic's permission, or cannot get a link; some reasons are logged to
  the console.

### Knowing a notification was opened

When a player joins by tapping a notification, the plugin fires
`NotificationOpenedEvent` on the main thread: `getPlayer()`, `getMid()` (the
notification's id), `getKind()` (`"topic"` or `"player"`) and `getTopicId()`
(`null` for `"player"`).

```java
@EventHandler
public void onOpened(NotificationOpenedEvent event) {
    // convenience or statistics only, never a reward
}
```

**It proves nothing.** All subscribers of a topic share the same id and any client
can send it. It also tells you that this player uses ChatCraft and, for a topic,
subscribes to it. It does not fire for notifications sent more than 24 hours
earlier or before the last restart, and may be lost behind ViaVersion.

### Reports and pauses

Players can mute or report your server from a notification. If too many report it,
phone notifications are paused for 72 hours, then resume with half the daily
limits for 30 days; another pause within 90 days turns them off until ChatCraft
reviews it. The console, operators who join and enrolled staff phones are told.
`/chatcraft status` shows the state, and `/chatcraft appeal <text>` asks for a
review (don't include player names or other player data).

### Files that stay on your server

| File in `plugins/ChatCraft/` | Holds |
|---|---|
| `credentials.yml` | the server key and the notify secret |
| `push-key.der` | the key that signs staff pushes to the relay |
| `notify-personal.yml` | UUIDs of players who were given a personal link |
| `notify-schedule.yml` | waiting scheduled notifications: UUID, text, time |
| `notify-state.yml` | the last pause notice and the `premium` result (written even with notifications off) |
| `directives.yml` | server directives toggled with `/chatcraft directives` |

## Build

```
./gradlew build
```

produces a single `build/libs/ChatCraft-<version>.jar` (shadow jar, no
obfuscation). Compile target is Java 8; the Spigot API 1.8.8 is `compileOnly`
and Gson is the one shipped inside the server jar, so the plugin bundles
nothing extra.

## Releasing

Versions come from `version` in `build.gradle` (the plugin's `plugin.yml` and the
heartbeat's `pluginVersion` follow it). To release, bump it, commit, then push a tag
that matches it:

```
git tag v1.1.1 && git push origin v1.1.1
```

The `Release` workflow checks that the tag equals the version, runs the tests, builds
the jar, checks that it is Java 8 bytecode, and publishes a GitHub release with
`ChatCraft-<version>.jar` and its SHA-256. Uploading to Hangar, SpigotMC and Modrinth
is a manual step for now; the release jar is the file to upload.

## License

Apache License 2.0, see `LICENSE`. The plugin talks to the ChatCraft service
(`api.chatcraft.app`, `relay.chatcraft.app`); the service itself is not part of this
repository.
