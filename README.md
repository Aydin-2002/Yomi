<p align="center">
  <img src=".github/assets/yomi.png" width="112" alt="Yomi logo">
</p>
<h1 align="center">Yomi</h1>
<p align="center">
  An independent fork of <a href="https://github.com/mihonapp/mihon">Mihon</a> for Android.<br>
  Find out which manga sources can actually load a page on your connection.
</p>
<p align="center">
  <a href="https://github.com/Aydin-2002/Yomi/releases"><strong>Releases</strong></a> ·
  <a href="#health-checker">Health Checker</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="YOMI.md">راهنمای فارسی</a>
</p>

## Health Checker

A source can show covers and chapter titles while every page in the reader stays blank.
Yomi checks the whole path, from browsing the catalog to downloading and decoding a real page.

1. Open **Browse → Extensions**. Lock any extension you want to leave alone, especially one that needs a VPN.
2. Tap the **heart with a pulse**. Choose all extensions, unchecked ones, or a group to retry.
3. Review the removal setting and tap **Start**. You can pause or stop the queue and return to unchecked extensions later.

| Result | What it means |
| --- | --- |
| 🟢 Pass | Yomi loaded a sample page. Other chapters may still fail. |
| 🟠 Cloudflare | A challenge blocked the check. Yomi keeps the extension so you can retry it. |
| 🔴 Failed | The check failed three times. You can retry it on another connection. |
| Skipped | A lock, rate limit, or unsupported check prevented testing. The extension stays installed. |
| ~~Removed~~ | Yomi removed the private installation during this run. |

> [!IMPORTANT]
> **Automatic removal is off by default.** If enabled, it removes a privately installed extension only after
> every active source fails three attempts. A single pass keeps the extension. Having titles in your library
> does **not** protect it. Use the lock beside the extension to skip both testing and removal.

<details>
<summary>How the check works</summary>

Yomi tries Popular, then Latest if needed. It opens a sample title, loads its details and chapter list,
and tries an early chapter. It downloads a page to a temporary file and decodes it without opening the reader
or adding to reading history. An error message served as an image can still pass.

Enabled All and English sources take priority. Disabled sources are ignored. Extensions with no active
sources stay installed. Login or payment requirements can count as failures. Repeated failures pause the queue for review.

By default, three extensions run at once (adjustable from one to five), with one check per host.
Catalog, details and page-list steps each get 15 seconds. Images get 30 seconds. Retries wait five seconds.
An extension may make multiple requests or take longer to cancel.

</details>

## Getting started

1. Visit [Yomi Releases](https://github.com/Aydin-2002/Yomi/releases) and choose an APK if available.
   Use **arm64-v8a** for most recent phones, **x86_64** for a matching emulator, or **universal** if unsure.
2. Install Yomi alongside Mihon. They use separate app storage.
3. Add an extension repository you trust, then choose your languages and content filters under **Browse → Extensions**.

### Managing extensions

- **Install All** queues the next 50, 100, 200, 500, or all remaining eligible extensions in alphabetical order.
  Batch installs are private to Yomi. Clearing app data or uninstalling Yomi removes them.
- **Trust All** shows signed extensions waiting for approval. Review the list before confirming.
  Only trust publishers you know. Repository signature checks still apply.
- **Locks** apply to entire extensions, independently of source pins. Updates preserve locks and reset health results to unchecked.
- **New versions** of automatically removed extensions become eligible again when signed with the same key.
  You can reinstall manually at any time. Conflicting repository keys require a manual choice.

## Why Yomi exists

I use Mihon and wanted a quicker way to check a long list of extensions on my own connection.
I have no programming background, so I used ChatGPT (Astra 6.3) to help develop the Yomi features.
Keeping this work in a separate fork lets me test ideas without changing Mihon.
Anyone interested is welcome to try it.

Yomi 1.0.0 keeps the reader and source APIs from [Mihon 0.21.3](https://github.com/mihonapp/mihon/tree/v0.21.3).
The new controls are in English. Yomi uses its own package (`app.yomi`) and release numbering.
Mihon's app updater and Firebase telemetry are disabled. Extension updates still come from your repositories.
Health results and locks are separate from regular library backups.

<details>
<summary>Build and maintenance</summary>


Use JDK 21, the included Gradle wrapper, Android SDK platform 37.2 and the Android build tools. Use `:app:assembleRelease`. On Windows in paths containing an ampersand, launch Gradle directly from PowerShell:

```powershell
& "$env:JAVA_HOME\bin\java.exe" -jar .\gradle\wrapper\gradle-wrapper.jar :app:assembleRelease --max-workers=3
```

The upstream Gradle configuration falls back to local development signing when no private signing configuration is provided. Keep a consistent signing key for future updates. Do not commit keys or passwords.

The feature code lives under [app/yomi](app/src/main/java/app/yomi). Small integration changes in the original modules are marked with "Modified for Yomi".

</details>

## Credits and license

Thank you to the **Mihon** and **Tachiyomi** contributors for building the reader, extension system,
and tools that make Yomi possible. See the [original Mihon README](README-Mihon.md) for the upstream project.

Yomi is an unofficial personal fork. It is not endorsed by the Mihon team or intended to replace Mihon.

Licensed under the [Apache License 2.0](LICENSE).
