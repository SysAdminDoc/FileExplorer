# FileExplorer research

Date: 2026-12-24. Replaces all prior research.

Reviewed: `main` at `6492cdc` (v1.6.2, versionCode 22), the uncommitted working tree as it stood on 2026-12-24 01:44 EST, the published `FileExplorer-v1.6.2.apk` (opened and listed entry by entry), all open issues and pull requests, and the external sources listed at the end. Times from GitHub and Maven are converted from UTC to US Eastern. That working tree was committed between 02:23 and 02:25 EST the same day (`b09170d`, `6f62b63`, `0205866`, `bef001b`, `357f3d9`, `dd02d6d`) and pushed at 02:43 EST; where the text below says "uncommitted", "untracked" or "in flight", read "in those six commits, not yet in a release". Findings were re-checked against `dd02d6d`.

Confidence labels: **Verified** (read in code, in the shipped APK, or on the cited page), **Likely** (follows from verified facts, not exercised on a device), **Assumption**, **Needs live validation**.

## Executive Summary

FileExplorer v1.6.2 is a 19-module Kotlin/Compose file manager covering local storage, USB through SAF, root (libsu), Android/data through Shizuku, SMB/SFTP/FTP/WebDAV, cloud adapters that wait on credentials, archives, viewers, a vault, a LAN share server, a plugin API and automation broadcasts. It ships only as a sideloaded APK on GitHub Releases: 9 releases, 5,689 asset downloads, 5,064 of them v1.6.2 (about 4,950 of those are the APK itself, the rest its checksum and fingerprint files); 74 stars, 9 forks. All four open issues (APK install, viewers, the Shizuku hang, TV) already have work on `main`, committed on 2026-12-24 and not yet released. The largest risks are elsewhere and none of them is on the tracker: an exported automation broadcast receiver with no caller restriction (S1); two bundled libraries with published High and Critical advisories; a Zstandard feature that ships Windows and macOS binaries but no Android one; backup rules that miss the files they name; a WebDAV client that cannot reach most self-hosted servers; and a Gradle wrapper five patch releases behind a line that received two Critical advisories in the last seven weeks, one of which reaches this build (S8). Competitor activity in the last six months sits in the same three places users asked about here: Shizuku access, package installation including split containers, and TV remote control.

Top opportunities, in order:

1. Gate the automation broadcast behind an opt-in switch, a per-install token and path scoping (P0).
2. Raise junrar past 7.6.0 and BouncyCastle past 1.84 (P1).
3. Switch zstd-jni to its Android AAR and strip desktop natives and unused BouncyCastle tables, about 3.17 MB of an 8.37 MB payload (P1).
4. Point the backup exclusions at the real DataStore path and add device-transfer rules (P1).
5. Make WebDAV usable against self-hosted servers: per-connection HTTP opt-in and certificate fingerprint trust (P1).
6. Narrow the FileProvider from `/` to the storage mounts and a staging folder (P1).
7. Handle a Shizuku UserService that never binds (Shizuku 13.6.0 on some Android 16/17 ROMs) and a shell user that some Android 16 builds deny, then replace `ls` parsing with a structured AIDL file service (P1, P2).
8. Move the Gradle wrapper to 8.14.9 with a pinned checksum (P1).
9. Prepare for targetSdk 37: local-network runtime permission across every LAN feature, AGP 9.2+ for compileSdk 37, network transfers as user-initiated data transfer jobs (P2).
10. Reach features with cross-project demand: any DocumentsProvider as a storage location, split-APK containers, share target and "Open with", a manual update check (P2).

## Product Map

- **What it is.** A single-APK Android file manager, MIT licensed, minSdk 26, compileSdk 36, targetSdk 35, Kotlin 2.2.21, AGP 8.13.0, Gradle 8.14.4, Compose BOM 2026.06.00, Hilt, Room. (Verified: `gradle/libs.versions.toml`, `app/build.gradle.kts`.)
- **Who uses it.** People who need Android/data and root-level access (issue #3), NAS and SSH users, Android TV owners (issue #2), and people who want one app to view and install files (issues #5, #6).
- **Modules by size.** `core/data` 7,349 lines, `feature/browser` 6,464, `core/network` 3,121, `app` 1,322; 19 Gradle modules in total; 46 JVM test files and 5 instrumented test files tracked at `6492cdc`.
- **Core workflows.** Browse and manage local files (copy, move, delete to a local trash, archive, search); reach Android/data and root-only paths; connect to a NAS or server and transfer in the background; view or edit a file in place; share files to the LAN from the phone.
- **Storage back ends.** Local `java.io`, root, Shizuku (`ShizukuFileRepository`, restricted to `/storage/emulated/0/Android/data|obb`), USB through SAF tree URIs (`UsbStorageManager.saveTree` accepts any tree URI, but the entry point and labels are USB-only), SMB (smbj), SFTP (sshj), FTP (commons-net), WebDAV (sardine-android on OkHttp 4.12), cloud adapters, plugins.
- **Surfaces other apps can reach.** `MainActivity` (launcher), `FileDocumentsProvider` (exported, `MANAGE_DOCUMENTS`), the share-server Quick Settings tile, `rikka.shizuku.ShizukuProvider`, and `AutomationReceiver` (exported, no permission; S1). The private `FileProvider` grants URIs for a path map that includes `<root-path path="."/>`.
- **Languages.** Nine translations (ar, de, es, fr, ja, ko, pt-BR, ru, zh-CN); no `localeConfig`, so Android 13+ does not list the app under per-app languages. (Verified.)
- **Distribution.** GitHub Releases only; release notes already publish the APK SHA-256. There is no update check in the app. (Verified: no `releases/latest` or `api.github.com` reference in Kotlin sources.)
- **In flight: on `main` since 2026-12-24, not yet released (do not duplicate).** Shizuku hardening for issue #3 (R8 keep rule, `verifyReleaseShrinkerKeeps`, 10 s bind timeout, 30 s command timeout, `ls` parser, folder error banner); TV launcher, banner and D-pad focus for issue #2; built-in media, PDF, Office and ODF viewers for issue #5; APK install permission and SAF picker intent filters from PR #7 for issue #6.
- **Reuse elsewhere.** `Mimir-apk/mimir-alpha` vendors 12 main files from commit `06f4f03` into its `core-files` module under the MIT notice. The app is listed in `timschneeb/awesome-shizuku` (11,388 stars), `UrkeJH/ShizukuDhizuku-list` and `chr243/awesome-shizuku`. (Verified by code search.)

## Competitive Landscape

| Project | State on 2026-12-24 | Learn | Avoid |
|---|---|---|---|
| zhanghai/MaterialFiles (9,865 stars) | v1.7.5, 2026-09-20: "Added support for Shizuku"; new ZIPs use AES-256 | Shizuku is bound to its existing remote file service (`ShizukuFileServiceLauncher` returns `IRemoteFileService`, bind wrapped in a timeout), so it makes structured calls with no shell text parsing | Core requests left open for years, by thumbs-up count: Recycle Bin #276 (43, open since 2020-05-03), NFS #286 (20), Termux #901 (16), rclone #215 (12), symlink #702 (11) |
| FossifyOrg/File-Manager (1,963 stars) | 1.6.5, 2026-11-21 | PR #152 (merged 2025-04-06) sends users to the system Files app for data/obb on Android 14+, a working fallback when privileged access fails | #56 "Google TV: Cannot access the top menu" open since 2024-02-15; #50 SAF remote storage (33 reactions) open since 2024-02-03, its second most-voted open request behind Recycle Bin #89 (38) |
| TeamAmaze/AmazeFileManager (6,528 stars) | v3.11.5, 2026-11-29 | Shizuku is the long-standing ask (#4048, 7 reactions, since 2024-01-12) and now has an open backend PR (#4795, 2026-11-30) | #4655 TV remote control still open (2026-06-27) |
| Raival-e/Prism-File-Explorer (1,399 stars) | v1.3.2, 2025-09-12, no release in 15 months | Its vote ranking: Shizuku #43 (34), cloud and SAF storages #39 (15), swipe between photos #115 (6) | Stalled releases while top requests stay open |
| MiXplorer (closed source) | v6.72.2, build 2026-12-17: ZIM reading; v6.72.0: modify non-ZIP archives | Changelog records PDF text selection, a Gocryptfs container manager, "Improved large list loading via Shizuku", "Silent App Installer with Shizuku", Chromecast support that does not go through the Google Cast SDK, DLNA | v6.71.14 (build 2026-09-03) had to fix "unauthorized directory access in the new HTTP server interface". A built-in server is an attack surface |
| Total Commander for Android (closed source) | v3.62 final, 2026-02-15 | Its history is a Shizuku test matrix: folders above 10 to 20k entries not listing (2025-10-16), wrong folders in Android/data (2025-11-05), moves between Shizuku folders (2024-06-23, 2026-02-05), Termux command button (2024-12-27) | none |
| d4rken-org/butler (180 stars) | PR #88 merged 2026-08-27 | Installs `.apk`, `.apks`, `.xapk`, `.apkm`, every APK a container declares with no device-side split filtering; rejects bundletool sets; stages to `/data/local/tmp` for the shell UID; silent with root or ADB. PR #249 (2026-09-21): offer only the access methods that work for a folder (a wording change; it does not probe access) | none |
| d4rken-org/sdmaid-se (8,790 stars) | v2.0.4-rc0, 2026-08-25 | PR #2606 (2026-08-04) ends "endless loading when Shizuku or root fails to connect"; storage trend with days-until-full | none |
| RikkaApps/Shizuku (37,670 stars) | Latest release v13.6.0, 2025-05-25 | Maintained forks exist: thedjchi/Shizuku v13.7.0 (2026-07-02, 7,564 stars), d4rken-org/porter v0.8.2-rc0 (2026-11-09, Apache-2.0). Whether they resolve the UserService failure was not checked | Depending on one upstream build: UserService failures #1198, #2633, #2800 are open; a revert of the UserService context change landed in Shizuku-API on 2026-11-19 (`707ea66b11`) and is in no release |
| dev2ex/twig (264 stars, GPL-3.0) | v1.19.1, 2026-12-21 | NAS, S3, restic and Git browsing in one manager | Niche reach: its Show HN (2026-10-20) drew 9 points and 3 comments. GPL-3.0 code cannot be copied into this MIT project |
| localsend/localsend (105,896 stars) | v1.19.1, 2026-12-12 | v1.18.1 (2026-08-12): "add missing ACCESS_LOCAL_NETWORK permission that is required for Android 17+", the same change every LAN feature here needs | none |
| BugeStudioTeam/Buge-Files (82 stars) | #93 opened 2026-12-23 | Split-container install ("apks, xapk & apkm") is asked for across projects | none |
| newhinton/Round-Sync (2,479 stars) | Last release v2.5.6, September 2024 | none | A bundled rclone runtime is a maintenance commitment; this one has gone 27 months without a release |

## Reported Issues

Own tracker: 4 open issues, 2 open pull requests, all read in full; 1 closed issue.

| Item | Opened (Eastern) | Summary | Status against the code |
|---|---|---|---|
| #6 | 2026-12-01 09:19 EST | Install APKs from the browser | In flight: `REQUEST_INSTALL_PACKAGES` is in the working-tree manifest |
| #5 | 2026-11-18 17:01 EST | Built-in media gallery and full PDF/Office/ODF viewer | In flight: `feature/editor` parsers, `PdfReader`, `MediaGalleryScreen` untracked |
| #3 | 2026-09-14 06:11 EDT | Android/data keeps loading through Shizuku, v1.6.2, Android 16 | In flight. Recorded root cause: R8 merged `ShizukuShellService` into its AIDL stub and removed the no-arg constructor, so the Shizuku server could not instantiate it. Two further, independent causes are reported upstream (see S9) |
| #2 | 2026-08-30 01:37 EDT | Android TV: remote does nothing | In flight: leanback launcher, banner, D-pad focus in `LargeScreenBrowser.kt` |
| PR #7 | 2026-12-01 12:24 EST, updated 2026-12-14 08:47 EST | SAF picker + install permission, +1217/−226 in 17 files | Being hand-integrated. The PR also moves the wrapper to 8.14.8 and deletes `validateDistributionUrl=true` and `networkTimeout=10000`, bumps to 1.7.0/23, and rewrites `AndroidManifest.xml` line endings; none of that should land. The working-tree wrapper is unchanged (Verified 2026-12-24 01:44 EST) |
| PR #4 | 2026-10-24 16:57 EDT | Shizuku command timeout, `ls` parser, rebind recovery, +243/−55 | Already hand-ported. Its commits carry an author identity the repository's commit rules do not accept, and the author did not build it |
| #1 (closed) | closed 2026-05-18 23:32 EDT | Theme modes | Done |

No open report was judged stale or unreproducible; all four are being worked.

Cross-project signals that bear on these issues:

- Shizuku hangs are a recognised class. sdmaid-se PR #2606 says the hang "happens on many MediaTek/HyperOS devices because of a bug in Shizuku v13.6.0" and gives the root cause as "`Shizuku.bindUserService()` returns normally but `onServiceConnected` never fires". Shizuku #2633 (2026-10-27) shows the same on Android 16 / HyperOS with a `UserServiceRecord … is not started in 30000 ms` log; #2800 (2026-12-08) reports UserService failing on Android 17.
- Android 16 can also deny the shell user itself. Shizuku #1574 (open since 2025-10-31, 14 comments; Galaxy Z Fold 7, Shizuku 13.6.0 over adb) reports Android/data access failing in FV File Manager, MiXplorer, MT Manager, SD Maid SE, Solid Explorer, Total Commander, X-plore and ZArchiver. Later comments: access "started abruptly" failing on another device (2026-01-23); ZArchiver 1.0.10 is reported working again (2026-06-09); and on 2026-09-07 a user shows `adb shell ls` succeeding on a file under `Android/data/<pkg>/files/` while `cat` and `adb pull` return "permission denied". This matches the hypothesis already written into the issue #3 roadmap item.
- TV: the two open competitor issues describe the specific failure to test for, toolbar and overflow actions that focus cannot reach.
- APK install: the neighbouring ask is split containers (butler PR #88, Buge-Files #93) and Shizuku-backed silent install (MaterialFiles #1693, 2026-12-20).
- Reddit produced no usable signal: no API credentials on this machine and search snippets returned nothing citable.

## Security, Privacy and Reliability

**S1. Exported automation broadcast receiver has no caller restriction (confused-deputy class). Verified (code, and the receiver is in the merged manifest of the published v1.6.2 APK); unfixed.**
`feature/transfer/src/main/AndroidManifest.xml` declares `AutomationReceiver` with `android:exported="true"` and no `android:permission`, and neither `AutomationReceiver.onReceive` nor `AutomationContract.parse` adds a caller, setting or path check. Because this file is tracked in a public repository, it records the flaw class and the files only; reproduction steps and the list of reachable targets are deliberately left out until a fixed release is out, and belong in private maintainer notes or a draft GitHub security advisory. The Gradle gate did not catch it: `verifyExportedSurfaceSmoke` reads only the app manifest's activity, service and provider elements, and the all-manifest loop in `verifyAndroidUpgradeReadiness` only requires that `exported` be stated. CVE-2026-40000 (ZTE File Manager, CVSS 3.1 base score 1.8) is the same class: a file manager component that third-party apps can reach and pass file paths to.

**S2. junrar 7.6.0 carries a High advisory on the path this app uses. Verified (advisory and call site); impact Likely.**
GHSA-h9h9-2rmf-rvhp / CVE-2026-97370: "RarVM VM_JMP maxOpCount bypass causes infinite CPU loop during RAR4 extraction", affected `<= 7.6.0`, fixed 7.6.1 (released 2026-07-21; current 8.1.2). `ArchiveHelper.kt:676` (`extractRar`) calls `archive.extractFile(header, boundedOutput)`. The app's byte budget and coroutine cancellation check act on written output and do not bound this class (CPU-exhaustion denial of service), so the fix is the dependency bump plus a time-based watchdog. GHSA-89m4-43j5-vhhx (Low, `LocalFolderExtractor`) does not apply: the app runs its own extraction loop.

**S3. BouncyCastle 1.84 is below the fix line of three advisories. Verified (pin and advisories); reachability Needs live validation.**
GHSA-9pwp-9qqc-pr26 / CVE-2026-8763 (Critical), GHSA-cggx-vw4r-j93f / CVE-2026-12860 (High), GHSA-qp49-qgx5-5m26 / CVE-2026-13506 (High), all affecting `< 1.85`; current 1.87. BouncyCastle is here for sshj (SFTP). Which of the three sit on sshj's call paths was not established.

**S4. Zstandard is advertised but has no native library on Android. Verified (APK contents); runtime failure Likely.**
The catalog pins the plain jar `com.github.luben:zstd-jni:1.5.6-4`. The v1.6.2 APK contains `win/{amd64,x86,aarch64}/libzstd-jni-1.5.6-4.dll` and `darwin/{aarch64,x86_64}/libzstd-jni-1.5.6-4.dylib` (1,958,248 bytes compressed, 4,798,617 uncompressed) and no `libzstd-jni` under `lib/<abi>/` (only `libandroidx.graphics.path.so` and `libdatastore_shared_counter.so`). `ArchiveHelper.kt:717` (`openTarInputStream`) opens `.zst` through `CompressorStreamFactory.ZSTANDARD`, which needs that native. Maven Central publishes `zstd-jni-1.6.0-3.aar` (975,617 bytes, 2026-12-21). The APK also carries `org/bouncycastle/pqc/legacy/picnic/*` at 1,214,815 bytes compressed. Together that is 3,173,063 of 8,368,770 compressed bytes (38%).

**S5. Backup exclusions miss their targets and device transfer is unrestricted. Verified (files, DataStore declaration, platform doc).**
`SecurityScreen.kt:58` declares `preferencesDataStore("security_prefs")`, which writes `files/datastore/security_prefs.preferences_pb`. `backup_rules.xml` excludes `domain="sharedpref" path="security_prefs.preferences_pb"`; `data_extraction_rules.xml` excludes `domain="root" path="datastore/security_prefs.preferences_pb"`. Neither matches. `data_extraction_rules.xml` has only `<cloud-backup>`; the platform documentation states: "If there are no rules for a particular backup mode, such as if the `<device-transfer>` section is missing, that mode is fully enabled for all content except for `no-backup` and `cache` directories". So a device-to-device transfer copies the Room database and `.vault/` payloads whose Keystore keys do not travel. The `cloud_accounts`, `share_server`, `plugin_trust` and `usb_storage` SharedPreferences files are not excluded either; their secrets are Keystore-wrapped ciphertext (`CredentialCipher`), so this is stale state and metadata on a restored device, not plaintext exposure. `SECURITY.md` lines 16 to 17 and `README.md` line 96 state more than the rules deliver.

**S6. WebDAV cannot reach most self-hosted servers. Verified (code, shipped manifest); behaviour Likely.**
`WebDavFileRepository.kt:57` (`connect`) builds `http://` when `useTls` is false and uses a default `OkHttpSardine()`. The shipped manifest has neither `usesCleartextTraffic` nor `networkSecurityConfig`, and "Starting with Android 9 (API level 28), cleartext support is disabled by default", so HTTP connections are refused. HTTPS uses the default trust store, which for apps targeting API 24+ is system CAs only, so a NAS with a self-signed or private-CA certificate fails too; there is no fingerprint prompt like the one SFTP has (`SftpKnownHostsStore`). `docs/CAPABILITIES.md` lists WebDAV as "HTTP or HTTPS".

**S7. FileProvider exposes the filesystem root and the app's private directories. Verified (file); abuse path Likely.**
`file_paths.xml` declares `<root-path name="root" path="."/>`, `<files-path path="."/>` and `<cache-path path="."/>`. Android's guidance: "Do not use the `<root-path>` path element in the configuration" and "avoid sharing a broad path range like `.` or `/`". The provider is not exported, so exposure needs a grant; the picker now being added (GET_CONTENT, OPEN_DOCUMENT, CREATE_DOCUMENT) returns grants to callers, which raises the cost of a path bug. Android 18 changes grants for apps targeting API 38: the system "no longer automatically grants" read access on `ACTION_SEND` / `ACTION_SEND_MULTIPLE` streams, and the `MissingExplicitUriGrant` lint check ships in AGP 9.5.0. The app already meets this on the flag: all six call sites that build a FileProvider URI (`openFile` and `launchShare` in `BrowserScreen.kt`, `openCollectionFile` in `CollectionsScreen.kt`, `shareApk` in `AppsScreen.kt`, `openWith` in `MediaGalleryScreen.kt`, `buildFileResultUri` in `MainActivity.kt`) set `FLAG_GRANT_READ_URI_PERMISSION`; only `shareApk` sets no `ClipData`.

**S8. Gradle 8.14.4 predates four advisory batches. Verified (wrapper file, advisories).**
Fixed in 8.14.6 (2026-10-07), 8.14.7 (2026-11-10, including Critical GHSA-3cfg-jpcr-gfp3, code injection through version catalog accessors), 8.14.8 (2026-11-19) and 8.14.9 (2026-12-10, including Critical GHSA-586q-8676-p43g, code injection through Kotlin DSL plugin accessors, and High GHSA-882j-w269-vr32, repository content filter `includeModule` matching by regular expression). Of the three named, one reaches this build. GHSA-3cfg-jpcr-gfp3 "runs in every build that imports or defines the catalog"; this build defines `gradle/libs.versions.toml` and imports no published catalog, so the exposure is building or IDE-syncing an outside branch that edits that file. GHSA-586q-8676-p43g does not apply: "Builds without precompiled script plugins are not affected", and there is no `buildSrc` and no included build. GHSA-882j-w269-vr32 does not apply: only `includeModule` is affected, and `settings.gradle.kts` uses `includeGroup`, `includeGroupByRegex` and `excludeGroup`, which "match exactly as documented". The other advisories in the 8.14.6 and 8.14.8 batches were not assessed. The wrapper has `validateDistributionUrl=true` but no `distributionSha256Sum`. The Kotlin Gradle plugin pin (2.2.21) is also inside GHSA-r937-wjx7-w2jp / CVE-2026-53914 (Moderate, build cache deserialisation, fixed 2.4.20-Beta1).

**S9. Shizuku can fail for two reasons the R8 fix does not cover. Verified (upstream reports); effect here Needs live validation.**
First, a UserService that never connects on Shizuku 13.6.0: #1198 (MediaTek, open since 2025-06-08), #2633 (Android 16 / HyperOS, 2026-10-27), #2800 (Android 17, 2026-12-08); "Android 17" tracking issue #2180 has 25 reactions; PR #2843 ("Android 17 support, security and stability fixes, start on boot without root") is open (2026-12-18). Second, the shell user being denied by the OS: #1574 reports Android/data unreachable through Shizuku on Android 16 across seven file managers, with a later comment showing the shell user able to list a file but not read it. A file service that runs as the shell user inherits that limit whatever its design, so list, read and write have to be probed separately and reported separately. The working tree now times out the bind after 10 s and reports it with its own message (`ShizukuManager.SERVICE_START_FAILED`, "The Shizuku service did not start. Restart Shizuku and try again."), but it offers no other route into the folder, does not tell the user which Shizuku build is running, and reports a shell-user denial as raw `ls` output classed as a retryable transport error (`ShizukuFileRepository.commandFailure`), not as a permission state. Separately, in the working tree as read on 2026-12-24, `ShizukuFileRepository` copies and moves only when both ends are inside Android/data or Android/obb, lists by parsing `ls -lAp` through a 4 MiB output cap, returns no modification time, and hardcodes `/storage/emulated/0`.

**S10. Automation silently depends on the app being visible. Likely.**
On Android 12+ a broadcast received in the background cannot start the foreground service; `AutomationReceiver` catches the failure and returns `RESULT_CANCELED`. Tasker-style use, the documented purpose, mostly happens in the background.

**S11. Transfer service is a `dataSync` foreground service. Verified (manifest permission, platform docs).**
For apps targeting API 35 "The system permits an app's `dataSync` services to run for a total of 6 hours in a 24-hour period". Android 18 lists `dataSync` among the service types subject to elevated process memory limits while the app has no visible UI and recommends "Migrate `dataSync` transfers to WorkManager or user-initiated data transfer jobs".

**S12. Privacy statement versus bundled components. Verified (APK).**
README says there is no behavioural analytics SDK. The APK contains Google's `datatransport` runtime (`TransportBackendDiscovery`, `JobInfoSchedulerService`, `transport-backend-cct.properties`) pulled in by `play-services-cast-framework`. Whether it transmits anything when Cast is never used was not measured.

**S13. No crash capture. Verified.**
No `UncaughtExceptionHandler` anywhere in the Kotlin sources. `DiagnosticLog` is in-memory and operation-level. Issue #3 arrived with no log and two outside contributors had to guess at the cause.

**S14. LAN features face a runtime permission at targetSdk 37. Verified (platform docs).**
"Starting in Android 17 (API level 37), local network protections are enforced for apps targeting Android 17 or higher", covering outgoing and incoming TCP, UDP, and `.local` resolution, "to **all networking APIs** … networking libraries like Cronet and OkHttp". That is SMB, SFTP, FTP, WebDAV, the share server's listening sockets and Cast. `NsdManager`'s system picker and the Cast output switcher avoid the prompt. Also at 37: certificate transparency on by default, native libraries loaded with `System.load()` must be read-only, and the large-screen orientation opt-out ends. At 36: edge-to-edge opt-out is disabled and predictive back is on by default (the manifest already sets `enableOnBackInvokedCallback="true"`).

## Architecture Assessment

- **Repository contract has no stream primitive.** `FileRepository` exposes list, copy, move, delete and similar whole-file operations but nothing that opens a byte stream. `getTransferRepository` picks the USB repository if any source is USB, otherwise the destination's repository, so every cross-provider copy is a special case, and the viewers in `feature/editor` read through `File(path)`, `ZipFile(path)` and `RandomAccessFile`, so they only work on paths a local API can open. This is the root of three separate limits: no copy across the Android/data boundary, no viewer on remote or Shizuku files, and no generic provider-to-provider transfer. (Verified.)
- **Shizuku runs shell text.** `ShizukuShellService` executes `sh -c` and returns stdout; the repository parses `ls`. The UserService is a JVM process running as the shell UID and can call `java.io.File` and `android.system.Os` directly and hand back `ParcelFileDescriptor`s, which is what MaterialFiles does. (Verified for both code bases.)
- **Build gates are strong but have two blind spots.** The root build verifies upgrade readiness, exported surfaces and, in the working tree, R8 keeps. Blind spots: exported receivers and library-module manifests (S1), and backup rules are checked for existence, not for matching real paths (S5). `MIN_TARGET_SDK = 35` and `MIN_COMPILE_SDK = 36` are hand-maintained constants that will need raising with S14.
- **Toolchain runway.** androidx.pdf 1.0.0-alpha17 notes "Updated Compose `compileSdk` to API 37. This means that a minimum AGP version of 9.2.0 is required when using Compose." compileSdk 37 is the precondition for targetSdk 37, so AGP 9 and Gradle 9 are on the critical path. Pinned versus current stable: AGP 8.13.0 / 9.5.3, Kotlin 2.2.21 / 2.5.0, Compose BOM 2026.06.00 / 2026.12.00, DataStore 1.1.1 / 1.3.0, lifecycle 2.8.7 / 2.11.1, navigation 2.8.5 / 2.10.2, Coil 3.3.0 / 3.7.0, sshj 0.40.0 / 0.50.0, smbj 0.13.0 / 0.15.0, zip4j 2.11.6 / 2.12.0, biometric 1.2.0-alpha05 / 1.4.0. (Verified against Maven metadata on 2026-12-24.) sshj 0.50.0 is "a security and hardening release": its default profile "no longer offers" `ssh-rsa`, DSA, SHA-1 key exchange, CBC modes or HMAC-SHA1, with `SecurityProfile.LEGACY` to restore them. Older NAS firmware will need a per-connection switch.
- **Dead catalog entries.** Three `[versions]` keys are used by no library or plugin entry: `sevenzipjbinding = "16.02-2.01"` (7z goes through commons-compress), `compose-compiler = "1.5.15"` and `material3 = "1.3.1"`.
- **Tests.** 46 JVM test files cover contracts, parsers and policies. Instrumented coverage is one accessibility test (`AccessibilitySemanticsTest`, a single file-row case), a DocumentsProvider contract test, a database migration test and an exported-surface smoke test. Nothing exercises a D-pad traversal, a backup/restore round trip, or a provider-pair copy matrix. `androidx.compose.ui:ui-test-junit4-accessibility` (available since 1.8.0) is not used.
- **targetSdk 36 has no code blocker found.** `MainActivity` already calls `enableEdgeToEdge()`, the manifest sets `enableOnBackInvokedCallback="true"`, and no activity locks orientation or disables resizing. (Verified by search at `6492cdc`; behaviour on a tablet Needs live validation.)

## Rejected Ideas

- **Bundle an rclone runtime.** Stays blocked (`Roadmap_Blocked.md` L-04). Round-Sync, the reference implementation, last released in September 2024; MaterialFiles #215 has been open since 2019-12-22. Adding any DocumentsProvider as a location covers part of the need with no runtime. Sources: github.com/newhinton/Round-Sync, MaterialFiles #215.
- **Embedded terminal.** Stays blocked (U-02). New evidence for the Termux route: the caller must declare `com.termux.permission.RUN_COMMAND`, the user must grant it in system settings and set `allow-external-apps=true` in `~/.termux/termux.properties`. That is three manual steps before the first command. Sources: Termux RUN_COMMAND wiki, MaterialFiles #901, Total Commander history 2024-12-27.
- **NFS client.** Stays blocked (U-05). MaterialFiles #286 has 20 reactions and has been open since 2020-05-07 without an implementation. Source: MaterialFiles #286.
- **Git, restic and S3 browsing.** twig occupies this niche under GPL-3.0; its launch post drew 9 points. No request on this tracker. Sources: dev2ex/twig, Hacker News item 50167416.
- **Publishing core modules as Maven artifacts.** One downstream consumer (1 star) vendors files directly and records the commit; an API-stability promise would cost more than it returns. Source: Mimir-apk/mimir-alpha NOTICE.
- **ZIM, Gocryptfs, DLNA server parity with MiXplorer.** No demand signal outside a closed-source changelog. Source: MiXplorer v6 changelog.
- **Plugin catalog, offline journal, multi-user workspaces.** All three stay in `Roadmap_Blocked.md`. This pass found no new demand; the only related signal is FossifyOrg/File-Manager #116 (work-profile file shuttling, 2 reactions). Source: FossifyOrg/File-Manager #116.
- **Adding explicit URI grants to share and open intents.** Already in place: all six call sites that build a FileProvider URI set `FLAG_GRANT_READ_URI_PERMISSION` (S7). What remains is the path map and one missing `ClipData`, both covered by the FileProvider roadmap item. Source: code at `dd02d6d`.
- **Raising the Gradle wrapper on the strength of the two 8.14.9 advisories.** Neither reaches this build (S8); the wrapper item stands on the version-catalog advisory and the missing checksum pin. Sources: GHSA-586q-8676-p43g, GHSA-882j-w269-vr32.
- **Filtering splits by device when installing `.apks`, `.xapk` or `.apkm`.** The reference implementation installs every declared APK because a sideloaded app cannot fetch a dropped split later. Source: d4rken-org/butler PR #88.
- **Carried over from the 2026-08-08 research, no new evidence:** a blanket secure-erase promise, an Android Auto UI, standalone Brotli archives, custom icon packs, a Kotlin Multiplatform scaffold.

## Sources

Own repository
- https://github.com/SysAdminDoc/FileExplorer/issues/2
- https://github.com/SysAdminDoc/FileExplorer/issues/3
- https://github.com/SysAdminDoc/FileExplorer/issues/5
- https://github.com/SysAdminDoc/FileExplorer/issues/6
- https://github.com/SysAdminDoc/FileExplorer/pull/4
- https://github.com/SysAdminDoc/FileExplorer/pull/7
- https://github.com/SysAdminDoc/FileExplorer/releases/tag/v1.6.2

Shizuku and forks
- https://github.com/RikkaApps/Shizuku/issues/1198
- https://github.com/RikkaApps/Shizuku/issues/1574
- https://github.com/RikkaApps/Shizuku/issues/2180
- https://github.com/RikkaApps/Shizuku/issues/2633
- https://github.com/RikkaApps/Shizuku/issues/2800
- https://github.com/RikkaApps/Shizuku/pull/2843
- https://github.com/RikkaApps/Shizuku-API/commit/707ea66b11
- https://github.com/thedjchi/Shizuku
- https://github.com/d4rken-org/porter
- https://github.com/timschneeb/awesome-shizuku

Competitors and adjacent projects
- https://github.com/zhanghai/MaterialFiles/releases/tag/v1.7.5
- https://github.com/zhanghai/MaterialFiles/blob/HEAD/app/src/main/java/me/zhanghai/android/files/provider/root/ShizukuFileServiceLauncher.kt
- https://github.com/zhanghai/MaterialFiles/issues/215
- https://github.com/zhanghai/MaterialFiles/issues/276
- https://github.com/zhanghai/MaterialFiles/issues/286
- https://github.com/zhanghai/MaterialFiles/issues/702
- https://github.com/zhanghai/MaterialFiles/issues/901
- https://github.com/zhanghai/MaterialFiles/issues/1115
- https://github.com/zhanghai/MaterialFiles/issues/1693
- https://github.com/FossifyOrg/File-Manager/issues/50
- https://github.com/FossifyOrg/File-Manager/issues/56
- https://github.com/FossifyOrg/File-Manager/issues/89
- https://github.com/FossifyOrg/File-Manager/issues/116
- https://github.com/FossifyOrg/File-Manager/pull/152
- https://github.com/TeamAmaze/AmazeFileManager/issues/4048
- https://github.com/TeamAmaze/AmazeFileManager/issues/4655
- https://github.com/TeamAmaze/AmazeFileManager/pull/4795
- https://github.com/Raival-e/Prism-File-Explorer/issues/39
- https://github.com/Raival-e/Prism-File-Explorer/issues/43
- https://github.com/Raival-e/Prism-File-Explorer/issues/115
- https://github.com/d4rken-org/butler/pull/88
- https://github.com/d4rken-org/butler/pull/249
- https://github.com/d4rken-org/sdmaid-se/pull/2606
- https://github.com/d4rken-org/sdmaid-se/releases/tag/v2.0.4-rc0
- https://github.com/BugeStudioTeam/Buge-Files/issues/93
- https://github.com/dev2ex/twig
- https://news.ycombinator.com/item?id=50167416
- https://github.com/localsend/localsend/releases/tag/v1.18.1
- https://github.com/newhinton/Round-Sync
- https://github.com/Mimir-apk/mimir-alpha/blob/HEAD/NOTICE
- https://mixplorer.com/latest/Changelog_v6.txt
- https://plugins.ghisler.com/android/history2.txt
- https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent

Advisories
- https://github.com/advisories/GHSA-h9h9-2rmf-rvhp
- https://github.com/advisories/GHSA-89m4-43j5-vhhx
- https://github.com/advisories/GHSA-9pwp-9qqc-pr26
- https://github.com/advisories/GHSA-cggx-vw4r-j93f
- https://github.com/advisories/GHSA-qp49-qgx5-5m26
- https://github.com/advisories/GHSA-r937-wjx7-w2jp
- https://github.com/gradle/gradle/security/advisories/GHSA-586q-8676-p43g
- https://github.com/gradle/gradle/security/advisories/GHSA-882j-w269-vr32
- https://github.com/gradle/gradle/security/advisories/GHSA-3cfg-jpcr-gfp3
- https://nvd.nist.gov/vuln/detail/CVE-2026-40000
- https://www.microsoft.com/en-us/security/blog/2024/05/01/dirty-stream-attack-discovering-and-mitigating-a-common-vulnerability-pattern-in-android-apps/

Upstream releases and registries
- https://github.com/junrar/junrar/releases/tag/v7.6.1
- https://github.com/hierynomus/sshj/releases/tag/v0.50.0
- https://repo1.maven.org/maven2/com/github/luben/zstd-jni/1.6.0-3/
- https://repo1.maven.org/maven2/com/github/junrar/junrar/maven-metadata.xml
- https://repo1.maven.org/maven2/org/bouncycastle/bcprov-jdk18on/maven-metadata.xml
- https://dl.google.com/android/maven2/androidx/datastore/datastore-preferences/maven-metadata.xml
- https://dl.google.com/android/maven2/androidx/compose/ui/ui-test-junit4-accessibility/maven-metadata.xml
- https://api.osv.dev/v1/query

Platform documentation
- https://developer.android.com/privacy-and-security/local-network-permission
- https://developer.android.com/privacy-and-security/risks/file-providers
- https://developer.android.com/privacy-and-security/security-config
- https://developer.android.com/identity/data/autobackup
- https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- https://developer.android.com/develop/background-work/background-tasks/uidt
- https://developer.android.com/about/versions/15/behavior-changes-15
- https://developer.android.com/about/versions/16/behavior-changes-16
- https://developer.android.com/about/versions/17/behavior-changes-17
- https://developer.android.com/about/versions/17/behavior-changes-all
- https://developer.android.com/about/versions/18/features-and-changes
- https://developer.android.com/jetpack/androidx/releases/pdf
- https://developer.android.com/guide/topics/resources/app-languages
- https://developer.android.com/develop/ui/compose/accessibility/testing

## Open Questions

1. Does the `.zst` path fail on a device the way the APK contents predict, and has any user hit it? Nobody has reported it.
2. Which of the three BouncyCastle advisories are reachable through sshj as this app configures it?
3. Can the shell user list, read and write inside Android/data on a current Android 16 image, and what does ZArchiver 1.0.10 do differently from the Shizuku clients that fail there (Shizuku #1574)? The answer decides whether the typed Shizuku file service is worth building.
4. On a phone running Shizuku 13.6.0 where the UserService never binds, do the maintained forks (thedjchi/Shizuku, d4rken-org/porter) bind it? The answer decides what the error banner should recommend.
5. Do user-initiated data transfer jobs accept a job with no network constraint? The guide shows only network transfers; if a network is mandatory, local copies stay on the `dataSync` service and its 6-hour cap.
6. Should the automation feature survive in its broadcast form at all, given that Android 12+ blocks background service starts for it? A bound, token-checked service or a `PendingIntent`-based contract may serve Tasker users with a smaller surface.
7. Is `plugin_trust` meant to follow the user to a new device? The answer decides whether it belongs in the backup exclusions.
8. Does the `datatransport` runtime send anything when the Cast button is never used? A packet capture on a clean install would settle the README wording.
9. androidx.pdf is at 1.0.0-beta01 (2026-08-26) with a floor of API 28; this app's floor is 26. Is a two-reader arrangement acceptable, or does the `PdfRenderer` reader committed in `bef001b`, which already searches on API 35 and on API 31 to 34 with SDK extension 13, stay the only one?
10. How many users run the app on Android TV? Issue #2 is one report; the answer sets how much D-pad test coverage is worth building.
