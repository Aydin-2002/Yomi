# Yomi 1.0.0

Yomi is an unofficial fork of [Mihon 0.21.3](https://github.com/mihonapp/mihon/tree/v0.21.3).
It uses the original reader and source APIs and adds extension management in English.
Credit to the Mihon and Tachiyomi contributors. The upstream [Apache 2.0 license](LICENSE) is retained.
No endorsement by Mihon is implied. The Android package is `app.yomi`.
The release name is independent from the internal migration number, which starts after upstream version code 39.
Upstream app updating and Firebase telemetry are disabled. The extension stores still supply updates.

## Browse → Extensions

* Add your extension repository and choose languages and content filters first. **Install All** queues the next 50, 100, 200, 500 or all eligible packages in alphabetical order. Each signed package is installed once, privately inside Yomi. Changing the manual installer does not change batch installs. Private installs disappear if you clear Yomi's data or uninstall Yomi. Link handling may differ from Android package installs.
* A previously auto-removed package is skipped until a newer version appears under the same signing key. Manual installation remains available. Conflicting store keys require manual choice.
* **Trust All** lists installed, signed packages still awaiting trust and applies trust only on confirmation. Repository signature checks remain in place.
* The lock applies to a whole extension, independently of the source pin. Locking skips health checks and automatic removal. Updating preserves the lock and invalidates the previous result.

## Pulse icon → Health Checker

Start checks all active sources on the first run. Subsequent choices include unchecked, failed and Cloudflare. Results are saved locally after each completed extension. Pause blocks new steps. Stop keeps completed results. After network loss, restart manually with Check unchecked. An interrupted attempt is not a failure. The seven filters and per-row details are available under Health results. Retry on a single row never enables deletion.

The queue defaults to three concurrent extensions (1–5), one check per source host, 15 seconds per catalog/details/pages step, 30 seconds for an image and a five-second retry delay. A source may internally perform more than one HTTP request. Time limits depend on extensions cooperating with cancellation. Private results and locks are separate from regular library backups.

The probe uses Popular with Latest fallback, a sample title, details and chapters, an early chapter where available, and one real page downloaded to a temporary file and decoded by Yomi's image loader. It never uses global text search or opens a chapter in the reader. A pass means one sample decoded. It cannot certify every chapter or tell error artwork from a manga page.

Active All and English sources have priority. Any pass keeps the extension. Disabled sources are ignored. An extension without active sources is kept. A detected Cloudflare challenge is orange. Rate limits and unsupported checks are skipped. Login/payment failures can count toward failure. Repeated failures pause the queue for review.

**Automatic removal is off by default.** It only affects private installs. All active sources must fail three attempts each. Library membership is not protection. Lock sources you depend on, especially if they require a VPN. Source servers and network conditions can change between runs.

## Build and maintenance

Use JDK 21, the included Gradle wrapper, Android SDK platform 37.2 and the Android build tools. Use `:app:assembleRelease`. On Windows in paths containing an ampersand, launch Gradle directly from PowerShell:

```powershell
& "$env:JAVA_HOME\bin\java.exe" -jar .\gradle\wrapper\gradle-wrapper.jar :app:assembleRelease --max-workers=3
```

The upstream Gradle configuration falls back to local development signing when no private signing configuration is provided. Keep a consistent signing key for future updates. Do not commit keys or passwords.

The feature code lives under [app/yomi](app/src/main/java/app/yomi). Small integration changes in the original modules are marked with "Modified for Yomi". The original sources remain in the sibling mihon-0.21.3 directory on the development machine.
