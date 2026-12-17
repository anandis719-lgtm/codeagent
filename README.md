# CodeAgent — Android AI Coding Agent

An MVVM Android app (Kotlin + Jetpack Compose, Material 3) that talks to any LLM provider,
runs tools through MCP, executes shell commands in Termux behind an allow/deny gate, and
reaches other apps through intents, custom URL schemes, the file picker, and webhooks.

## Modules

| Module | Path | What it does |
|---|---|---|
| Multi-API settings | `data/api/ProfileStore.kt`, `data/api/LlmClient.kt` | EncryptedSharedPreferences profiles for unlimited OpenAI-compatible / Anthropic / Gemini endpoints, per-profile model, base URL, key, streaming flag; persistent chat in Room |
| MCP client | `data/mcp/McpClient.kt` | HTTP/SSE transport, JSON-RPC 2.0, initialize handshake, `tools/list`, `resources/list`, `tools/call` |
| Termux bridge | `data/termux/` | `com.termux.RUN_COMMAND` via `startService`, safety filter, allow/deny dialog, stdout/stderr/exitCode captured by `TermuxResultReceiver` and fed back into the agent loop |
| Connectors | `data/connector/ConnectorManager.kt` | Intent actions, `codeagent://` deep links, file picker, outbound webhooks; each exposed to the LLM as a tool |
| Agent loop | `data/api/AgentEngine.kt` | Streams the model, executes requested tools, replays results, loops up to 8 turns |
| UI | `ui/` | Compose chat with streaming deltas, tool-approval dialog, settings screen, Material 3 |

## Build the APK

### Requirements
- JDK 17 or 21
- Android SDK platform 35 + build-tools 35.0.0
- Internet for Gradle dependency resolution

### Steps

1. Point Gradle at your SDK. Create `local.properties` in the project root:

   ```properties
   sdk.dir=/absolute/path/to/Android/Sdk
   ```

2. From the project root, build the debug APK:

   ```bash
   ./gradlew assembleDebug
   ```

   Output: `app/build/outputs/apk/debug/app-debug.apk`

   Release (unsigned):

   ```bash
   ./gradlew assembleRelease
   ```

   To sign a release, add a `signingConfigs` block to `app/build.gradle.kts` with a keystore
   and wire it into the `release` build type.

3. Install on the device:

   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

   Or copy the APK to the phone and open it to install. On Android 14+ you may need to allow
   "Install unknown apps" for the file manager or browser you use.

> On a device without a PC, the same Gradle commands run inside Termux after installing
> `openjdk-21`, copying an Android SDK into `$HOME`, and setting `sdk.dir` in `local.properties`.

## Enable Termux external commands

CodeAgent sends commands to Termux with the `com.termux.RUN_COMMAND` intent, which Termux
blocks by default. Enable it once on the device:

1. Open **Termux**.
2. From the left drawer, select **Preferences** (or run `termux-setup-storage` first if this is a fresh install).
3. Tap **Allow External Apps** to enable `allow-external-apps = true`.

Alternative, editing the config directly in Termux:

```bash
mkdir -p ~/.termux
echo "allow-external-apps = true" >> ~/.termux/termux.properties
termux-reload-settings
```

Also grant the permission to CodeAgent after install:

```bash
adb shell pm grant com.v.agent com.termux.permission.RUN_COMMAND
```

or on-device: Settings → Apps → CodeAgent → Permissions → allow "Run commands in Termux"
(shown as "Allow external apps" on some Termux versions).

Finally, install a shell if your Termux has none:

```bash
pkg install bash
```

Every command still requires a tap on **Allow** in CodeAgent. The safety filter blocks
`rm -rf /`, `mkfs`, `dd if=… of=…`, `curl | sh`, `wget | sh`, fork bombs, power-off commands,
and recursive permission changes on `/` before the dialog is shown.

## Configure a provider

Open **Settings → Add profile**:

- **OpenAI / OpenRouter / Groq / Ollama** — kind `OPENAI_COMPATIBLE`.
  - OpenAI: `https://api.openai.com/v1`, model `gpt-4o-mini`
  - OpenRouter: `https://openrouter.ai/api/v1`, model e.g. `anthropic/claude-3.5-sonnet`
  - Groq: `https://api.groq.com/openai/v1`, model e.g. `llama-3.1-70b-versatile`
  - Ollama on-device / LAN: `http://127.0.0.1:11434/v1` (or the host IP), any local model, key `ollama`
- **Anthropic** — kind `ANTHROPIC`, base `https://api.anthropic.com/v1`, model `claude-3-5-sonnet-latest`.
- **Gemini** — kind `GEMINI`, base `https://generativelanguage.googleapis.com/v1beta`, key from AI Studio, model `gemini-1.5-pro`.

Tap **Use** to make a profile active. Keys are stored encrypted and never written to logs.

## Connect an MCP server

In **Settings → MCP Server**, enter the server's base URL (e.g. `http://192.168.1.10:3000`)
and tap **Discover tools**. CodeAgent performs the SSE handshake, lists tools, and adds them
to the model's tool set. Tool results render in the chat as structured output. The client
speaks the standard HTTP/SSE MCP transport (`/sse` event stream + session `/message` endpoint).

## Connectors

The seed connectors are: open URL, share text, `codeagent://run` deep link, file picker, and an
example webhook. Add more in `ConnectorManager.seedDefaults()`. Each enabled connector is
advertised to the LLM as `connector_<id>`; the model can call it with a `payload` string.
Intent actions and deep links launch other apps, file picker returns the chosen document's
text into the conversation, and webhooks POST the payload as JSON.

## Notes / verify status

- Tested by compilation: yes — Gradle `assembleDebug` passes via GitHub Actions (run `50042714657`); debug APK artifact `codeagent-debug-apk` produced. Repo: https://github.com/anandis719-lgtm/codeagent
  referenced in the delivery message.
- Termux RUN_COMMAND and MCP tool calls require a real device/emulator with Termux installed;
  those paths are correct by API contract but were not end-to-end executed here.
- Model APIs require valid keys/network; wire formats follow each vendor's documented JSON shape.

## Project layout

```
app/src/main/java/com/v/agent/
  AgentApp.kt, MainActivity.kt
  data/api/     ProfileStore, LlmClient, ApiModels, AgentEngine
  data/db/      ChatDatabase (Room)
  data/mcp/     McpClient
  data/termux/  CommandSafety, TermuxBridge, TermuxResultReceiver
  data/connector/ ConnectorManager
  domain/model/ Models
  di/           AppContainer
  ui/           chat, settings, components
app/src/main/AndroidManifest.xml
app/build.gradle.kts
```
