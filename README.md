# NoHorny

<p align="center">
  <img src=".github/nohorny.svg" alt="NoHorny logo" width="388">
</p>

[![Release](https://img.shields.io/github/v/release/xpdustry/nohorny?include_prereleases&color=008080)](https://github.com/xpdustry/nohorny/releases)
[![Downloads](https://img.shields.io/github/downloads/xpdustry/nohorny/total?color=008080)](https://github.com/xpdustry/nohorny/releases)
[![Mindustry 8.0](https://img.shields.io/badge/Mindustry-8.0-008080)](https://github.com/Anuken/Mindustry/releases)
[![Discord](https://img.shields.io/discord/519293558599974912?color=008080&label=Discord)](https://discord.xpdustry.com)

Are you sick of players turning your awesome Mindustry server into an NSFW gallery?
Do you want your logic displays back without the fear of seeing anime girls in questionable positions?

Introducing **NoHorny**, your automatic NSFW moderation plugin.
It detects unsafe logic displays, canvases, and pixel art made with sorters or illuminators.
It can delete the buildings, refund their cost, ban the offending players, and send your moderators a Discord alert.

Enjoy this family-friendly factory building game as the [cat](https://github.com/Anuken) intended it to be.

[Install](#install-the-plugin) · [Configure](#configure-the-plugin) · [How it works](#how-it-works) · [Self-host](#host-the-classification-server) · [Develop](#develop) · [Performance](#performance) · [Support](#support)

## Install the plugin

Use Mindustry build **159 or later** and run the server with **Java 25 or later**.

1. Download `nohorny-plugin.jar` from the [latest release](https://github.com/xpdustry/nohorny/releases/latest).
2. Put the JAR in your Mindustry server's `config/mods` directory.
3. Start or restart the Mindustry server.

Look for `NoHorny successfully initialized` and a message that the API is operational in the server log.
When upgrading from an older release, remove `nohorny-client.jar` before installing the new JAR.

The plugin uses **Xpdustry's public API** by default, so you don't need to host a separate server or configure an account.
It sends rendered images of the art to the API. See the [public server's privacy page](https://nohorny.xpdustry.com/privacy) for data retention.
You can also [host your own API](#host-the-classification-server).

The default policy, **`BAN_NSFW`**, deletes art rated `NSFW` and bans the author by UUID and IP when NoHorny can identify one.
If you'd rather handle bans yourself, run this in the Mindustry server console:

```text
config nohorny-auto-mod-policy DELETE_NSFW
```

## Configure the plugin

Change settings in the Mindustry server console with `config <key> <value>`.
Mindustry saves the settings, and changes take effect without restarting the server.
To read a setting, omit the value. To restore its default, use `default` as the value.

### Choose a moderation policy

The API gives each image a `SAFE`, `WARN`, or `NSFW` rating.
`WARN` means the classifier's score falls between the server's warning and NSFW thresholds.
Choose what the plugin does with those ratings:

```text
config nohorny-auto-mod-policy <policy>
```

| Policy | Action |
| --- | --- |
| `BAN_NSFW` | Delete `NSFW` art and ban the author if known. This is the default. |
| `DELETE_NSFW` | Delete `NSFW` art. |
| `DELETE_WARN` | Delete `WARN` and `NSFW` art. |
| `DISABLED` | Keep classification and alerts, but leave moderation to you. |

Deletion removes the **whole classified group**, including linked processors for logic displays.
NoHorny refunds the deleted buildings' item costs to their teams, except in infinite-resource modes.

Classifiers can make mistakes, and the author is inferred from who built or configured the art.
To review results before enabling automatic deletion or bans, use `DISABLED` with [Discord alerts](#send-discord-alerts).

<details>
<summary>All plugin settings</summary>

| Key | Value | Default |
| --- | --- | --- |
| `nohorny-auto-mod-policy` | One of the policies above. | `BAN_NSFW` |
| `nohorny-api-endpoint` | Classification API URL, including `/api`. | `https://nohorny.xpdustry.com/api` |
| `nohorny-api-auth-type` | `DISABLED`, `BASIC`, or `BEARER`. | `DISABLED` |
| `nohorny-api-auth-value` | `username:password` for `BASIC`, or the raw token for `BEARER`. | `null` |
| `nohorny-discord-webhook` | Discord webhook URL for `WARN` and `NSFW` alerts. | `null` |
| `nohorny-discord-webhook-name` | Override the webhook's username. | `null` |
| `nohorny-discord-webhook-proxy` | Use a proxy for Discord requests. | `false` |
| `nohorny-discord-webhook-image` | `AUTO`, `ALWAYS`, or `NEVER`. | `AUTO` |
| `nohorny-debug-tap` | Let admins double-tap tracked art to inspect it. | `false` |

`null` means unset. For example, `config nohorny-discord-webhook null` stops Discord alerts.
Setting `nohorny-api-endpoint` to `null` stops classification.

</details>

### Send Discord alerts

Create a Discord webhook in the channel your moderators use, then set its URL:

```text
config nohorny-discord-webhook https://discord.com/api/webhooks/999999/abcdefgh
```

Alerts include the rating, location, and author when known.
If the API provides a request page URL, the alert has a **View request** button for inspecting the result.
Alerts work with every moderation policy, including `DISABLED`.

<details>
<summary>Example Discord alert</summary>

![NoHorny alert with a View request button](.github/discord-example.png)

</details>

Choose when to attach the image with `config nohorny-discord-webhook-image <policy>`:

| Policy | Image upload |
| --- | --- |
| `AUTO` | Attach the image only when there is no request page URL. This is the default. |
| `ALWAYS` | Attach the image and include the request page link if available. |
| `NEVER` | Include the request page link if available, without attaching the image. |

If your host cannot reach Discord, `config nohorny-discord-webhook-proxy true` enables a public proxy from [ProxyScrape](https://proxyscrape.com/free-proxy-list).
For automatic deletion of old alerts, see [MAD](https://github.com/phinner/mad).

### Inspect tracked art

Enable `config nohorny-debug-tap true`, then double-tap a tracked display, canvas, sorter, or illuminator as an in-game admin.
NoHorny labels the group and saves its rendered image in `config/mods/nohorny/debug/`.
This lets you see which buildings NoHorny groups together and what image the classifier receives.

## How it works

The Mindustry plugin tracks building placement and configuration changes, then groups nearby art into images.
Logic displays are rendered from their processors' draw instructions, canvases from their pixel data, and sorter or illuminator art from the blocks' colors.
NoHorny renders these images on the server without taking screenshots of the game.

After a short wait for construction to finish, the plugin renders a group and sends it as a JPEG to the classification API.
The API returns a rating and score. The plugin then fires a [`ClassificationEvent`](nohorny-plugin/src/main/java/com/xpdustry/nohorny/client/ClassificationEvent.java), which the moderator and Discord alerts use.
Rendering and API requests run on background threads. The event fires on **Mindustry's main thread**, where another plugin can handle the result.

The wait and the API request mean moderation takes time. Art can be visible before NoHorny removes it.
Sorter and illuminator groups are ignored unless they span at least 8 tiles in both dimensions.

The code is split into these modules:

| Module | Responsibility |
| --- | --- |
| [`nohorny-plugin`](nohorny-plugin) | Track buildings, render art, call the API, and moderate the game. |
| [`nohorny-common`](nohorny-common) | Shared image types, geometry, and API response types. |
| [`nohorny-server`](nohorny-server) | The classification server as a library, started through the lifecycle API of `nohorny-common`. |
| [`nohorny-server-standalone`](nohorny-server-standalone) | The app that reads the configuration and runs the server on its own. |
| [`nohorny-frontend`](nohorny-frontend) | Solid 2 and Tailwind CSS app for statistics, request pages, and the admin panel. |

For the tracking code, start with [`NoHornyEventBus`](nohorny-plugin/src/main/java/com/xpdustry/nohorny/client/NoHornyEventBus.java) and [`GroupCollector`](nohorny-plugin/src/main/java/com/xpdustry/nohorny/client/GroupCollector.java).
For the server, start with [`NoHornyServerImpl`](nohorny-server/src/main/java/com/xpdustry/nohorny/server/NoHornyServerImpl.java).

## Host the classification server

> [!WARNING]
> The server is being rewritten. On this branch it only answers `GET /api/health`, without classification, accounts or pages yet.
> To self-host today, use the [4.0.0-beta.11 release](https://github.com/xpdustry/nohorny/tree/v4.0.0-beta.11#host-the-classification-server) and its instructions.

### Start the server

Use Java 25 or later.

1. Build `nohorny-server-standalone.jar`, see [Build and run locally](#build-and-run-locally).
2. Run `java -jar nohorny-server-standalone.jar`.
3. Check <http://127.0.0.1:8080/api/health>.

<details>
<summary>Run with Docker</summary>

```sh
docker build -t nohorny-server .
docker run -d --name nohorny-server \
	-p 127.0.0.1:8080:8080 \
	-v nohorny-data:/data \
	nohorny-server
```

The image listens on all the interfaces of its container, so the published port decides what the host exposes.
The mapping above keeps it accessible only from the host.
The `/data` volume keeps the database when you replace the container.

</details>

### Configure the server

The server reads an optional `config.yaml` from the working directory, or the file given as its first argument:

```yaml
http:
  host: 127.0.0.1
  port: 8080
data-directory: data
```

Each key can be overridden by an environment variable named after it, like `NOHORNY_HTTP_PORT=9090` for `http.port`.
The data directory holds the SQLite database.

## Develop

### Build and run locally

Use a JDK 25 or later.
**The plugin and server builds need only the JDK.** To build the frontend, also install Node.js 22.12 or later and [pnpm 12](https://pnpm.io).

Run these commands from the repository root:

| Task | Command | Output |
| --- | --- | --- |
| Build the plugin | `./gradlew :nohorny-plugin:shadowJar` | `nohorny-plugin/build/libs/nohorny-plugin.jar` |
| Build the server | `./gradlew :nohorny-server-standalone:shadowJar` | `nohorny-server-standalone/build/libs/nohorny-server-standalone.jar` |
| Run the server | `./gradlew :nohorny-server-standalone:run` | Server at `127.0.0.1:8080`. |
| Run Mindustry with the plugin | `./gradlew :nohorny-plugin:runMindustryServer` | Local sandbox server. |
| Check the frontend | `./gradlew :nohorny-frontend:check` | Type and lint checks. |
| Format Java and Gradle files | `./gradlew spotlessApply` | Formatted code and license headers. |

The server does not serve the frontend for now, so the pages call routes that do not exist yet.
For frontend work, start the Java server at `127.0.0.1:8080`, then run:

```sh
cd nohorny-frontend
pnpm install
pnpm dev
```

Vite proxies API and login requests to the Java server.
Set `NOHORNY_BACKEND` to use a different backend address.

To build the Docker image locally, run `docker build -t nohorny-server .`.

### Integrate another Mindustry plugin

Add these dependencies to your `build.gradle.kts`, using the version of NoHorny installed on the server:

```kotlin
repositories {
	maven { url = uri("https://maven.xpdustry.com/releases") }
}

dependencies {
	compileOnly("com.xpdustry:nohorny-common:4.0.0-beta.11")
	compileOnly("com.xpdustry:nohorny-plugin:4.0.0-beta.11")
}
```

Declare `"dependencies": ["nohorny"]` in your plugin's `plugin.json` or `mod.json` so Mindustry loads NoHorny as a dependency.
**Install NoHorny alongside your plugin**, and keep its classes out of your plugin JAR.
Up to `4.0.0-beta.10`, the artifact was named `nohorny-client`. The Java package remains `com.xpdustry.nohorny.client`.

Subscribe to `ClassificationEvent` to receive the classified group, nullable author, and [`ClassificationResponse`](nohorny-common/src/main/java/com/xpdustry/nohorny/common/ClassificationResponse.java):

```java
import arc.Events;
import arc.util.Log;
import com.xpdustry.nohorny.client.ClassificationEvent;
import mindustry.mod.Plugin;

public final class MyPlugin extends Plugin {
	@Override
	public void init() {
		Events.on(ClassificationEvent.class, event -> {
			Log.info("Art at (@, @) was rated @",
				event.group().x(), event.group().y(), event.response().rating());
		});
	}
}
```

The handler runs on Mindustry's main thread. `event.author()` is `null` when NoHorny cannot identify an author.
The response includes the classifier name, rating, score, request identifier, and optional request page URL.

Use [`NoHornySetting`](nohorny-plugin/src/main/java/com/xpdustry/nohorny/client/NoHornySetting.java) to change the same settings available in the console.
For custom moderation, call `NoHornySetting.AUTO_MOD_POLICY.set(AutoModeratorPolicy.DISABLED)` in `init()` to disable the built-in moderator.
Import `com.xpdustry.nohorny.client.NoHornySetting` and `com.xpdustry.nohorny.client.AutoModeratorPolicy` for that call.

### Call the API directly

You can use the classification API without Mindustry. Send the JPEG bytes as the request body:

```sh
curl --fail-with-body \
	-H 'Content-Type: image/jpeg' \
	--data-binary @art.jpg \
	http://127.0.0.1:8080/api/classify
```

Add `--user username:password` if you use an API account.
The JSON response has the fields in `ClassificationResponse`. `url` is optional and requires the server's `nohorny.public-url` setting.
Errors return a JSON `message`. A rate-limited request returns HTTP `429` with a `Retry-After` header in seconds.
For a health check, use `GET /api/status`.

## Performance

The benchmark puts NoHorny through a **deliberate worst-case load**: maps packed with art and up to **100 art changes every tick**.
The largest map is 500×500 tiles with about 150,000 buildings.
At 60 TPS, 100 changes per tick means **6,000 art changes a second**, continuously.

The benchmark advances the game clock and accepts every group instantly, so the trackers keep grouping art without waiting for the API.

Even under these conditions, NoHorny stays light on the benchmark machine:

- With no art changes, mean tracking overhead is below **0.05 µs per tick**, even on the map packed with 150,000 buildings.
- At 10 changes per tick, the highest mean overhead is **0.14 ms**, about **0.9%** of a tick's 16.7 ms budget at 60 TPS.
- At 100 changes per tick, the highest mean overhead is **1.07 ms**, still **under 7% of a tick** across every tested map and garbage collector.
- On the largest map, tracking adds **52 to 56 MiB** of heap, about **16%** on top of the map's own memory use.

At 100 changes per tick, Mindustry itself spends roughly **4 to 5.5 times as much** applying the changes as NoHorny spends tracking them.
G1 and Serial give comparable results.

The grouping also has a fixed amount of work per tick, so a huge piece of art or a flood of queued buildings
is spread over several ticks instead of stalling one.

These measurements cover tracking and grouping on Mindustry's main thread.
Image rendering and API requests run on background threads.

<details>
<summary>Benchmark conditions and results</summary>

The recorded run used Xpdustry's Xeon E5-1650 v4 server, Java 25, a 2 GiB heap, and G1 and Serial garbage collectors.
The 100×100, 250×250, and 500×500 maps were filled with canvases, logic displays, sorters, and illuminators.
Each large display had six processors with 100 draw instructions each.
Each tick applied 0, 10, or 100 random art changes.

The table shows mean main-thread time per tick.
The Mindustry columns measure the game's own cost to apply the changes. The NoHorny columns show the extra cost of tracking and grouping them.

| Map | Art changes per tick | Mindustry, G1 | NoHorny, G1 | Mindustry, Serial | NoHorny, Serial |
| --- | ---: | ---: | ---: | ---: | ---: |
| 100×100, 6k buildings | 0 | ~0 µs | +0.02 µs | ~0 µs | +0.04 µs |
| 250×250, 38k buildings | 0 | ~0 µs | +0.03 µs | ~0 µs | +0.04 µs |
| 500×500, 150k buildings | 0 | ~0 µs | +0.02 µs | ~0 µs | +0.04 µs |
| 100×100 | 10 | 395 µs | +77 µs | 367 µs | +68 µs |
| 250×250 | 10 | 412 µs | +98 µs | 429 µs | +104 µs |
| 500×500 | 10 | 427 µs | +114 µs | 480 µs | +144 µs |
| 100×100 | 100 | 3.83 ms | +0.71 ms | 3.57 ms | +0.87 ms |
| 250×250 | 100 | 4.16 ms | +0.94 ms | 4.18 ms | +1.00 ms |
| 500×500 | 100 | 4.12 ms | +0.91 ms | 4.77 ms | +1.07 ms |

The next table shows the initial map scan.
Heap use was measured after a full garbage collection in the run with 100 changes per tick.

| Map | Scan, G1 | Scan, Serial | Map heap | NoHorny heap |
| --- | ---: | ---: | ---: | ---: |
| 100×100 | 3.8 ms | 2.4 ms | 25 MiB | +2.5 to 2.7 MiB |
| 250×250 | 27 ms | 21 ms | 94 MiB | +14.1 to 14.3 MiB |
| 500×500 | 114 ms | 92 ms | 340 MiB | +52 to 56 MiB |

</details>

To reproduce the measurements, run the [JMH benchmarks](nohorny-plugin/src/jmh/java/com/xpdustry/nohorny/client):

```sh
./gradlew :nohorny-plugin:jmhFull
```

This uses 3 forks with G1 and Serial and takes about an hour.
For a shorter run with one fork and G1, use `./gradlew :nohorny-plugin:jmh`, which takes about 10 minutes.
Results are written to `nohorny-plugin/build/jmh/jmhFull.json` or `jmh.json`.

## Support

For help with setup or unexpected results, ask in `#support` on the [Xpdustry Discord server](https://discord.xpdustry.com).
For a bug report, include your Mindustry and NoHorny versions, relevant logs, and a request identifier or link if you have one.

NoHorny is available under the [MIT license](LICENSE.md).
