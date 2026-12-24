# ROADMAP

Actionable work only. Historical and completed roadmap material is archived in CHANGELOG.md; blocked work is kept in Roadmap_Blocked.md.

## Issue Intake (2026-09-26)

Open GitHub issues checked against this list on 2026-09-26. Neither was on the list before.

### P1

- [ ] P1: Android/data never finishes loading through Shizuku (issue #3)
  Reported: Hot12345, 2026-09-14, v1.6.2 on Android 16, bug, no log.
  Why: with Shizuku running and the app authorized, opening Android/data shows the loading state forever. On Android 16 the shell user may need the directory listed through a different path (the `/storage/emulated/0/Android/data` walk fails under the new restrictions, or the binder call never returns and there is no timeout).
  Next: reproduce on the S22 with Shizuku; add a timeout with an error state to the Shizuku listing path so it can never spin forever; then fix the listing itself.
  Evidence: https://github.com/SysAdminDoc/FileExplorer/issues/3
  Complexity: M

### P3

- [ ] P3: Android TV support, the remote does not work (issue #2)
  Reported: alabotski, 2026-08-30, enhancement.
  Why: the app installs on Android TV but nothing is focusable from the remote, so it cannot be used there.
  Next: decide whether TV is a target. If yes: D-pad focus order on the file list and toolbar, a leanback launcher intent, and a check on a TV emulator image. If no: say so on the issue and leave the closing to Matt.
  Evidence: https://github.com/SysAdminDoc/FileExplorer/issues/2
  Complexity: M

## Research-Driven Additions

Source material and reasoning are in RESEARCH.md (dated 2026-12-24); references such as "S1" point to its Security, Privacy and Reliability section.

### Notes on existing items

- Issue #3 item (P1 above): upstream reports describe two further causes that the shrinker keep rule does not address. (1) On Shizuku 13.6.0 the UserService never connects on some MediaTek, HyperOS (Android 16) and Android 17 devices (RikkaApps/Shizuku #1198, #2633, #2800; d4rken-org/sdmaid-se PR #2606). (2) The item's own hypothesis has upstream support: RikkaApps/Shizuku #1574 (open since 2025-10-31, 14 comments) reports Android/data unreachable through Shizuku on Android 16 in seven file managers, and a 2026-09-07 comment shows `adb shell ls` working on a file under `Android/data/<pkg>/files/` while `cat` and `adb pull` return "permission denied"; ZArchiver 1.0.10 is reported working again (2026-06-09). Reproduce on an Android 16 device with current system updates before choosing a listing strategy. Follow-ups: "Offer a working route into Android/data when Shizuku cannot bind or the shell user is denied" (P1) and "Replace Shizuku shell-text listing with a typed AIDL file service" (P2).
- Issue #2 item (P3 above): the failure competitors still have open after basic D-pad focus is top-bar and overflow-menu reachability (FossifyOrg/File-Manager #56, TeamAmaze/AmazeFileManager #4655). Follow-up: "Cover every screen with a D-pad-only traversal test" (P3).
- Pull request #7: its wrapper change (8.14.8, with `validateDistributionUrl` and `networkTimeout` removed) is superseded by "Move the Gradle wrapper to 8.14.9 and pin its checksum" (P1).
- Roadmap_Blocked.md U-02 (terminal): no change. The Termux route needs a permission declared by the caller, a user grant in system settings and `allow-external-apps=true` in Termux's properties file (https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent). Demand: zhanghai/MaterialFiles #901, 16 reactions.
- Roadmap_Blocked.md L-03 and L-04 (extra cloud providers, rclone config import): no change. "Add any installed DocumentsProvider tree as a browsable storage location" (P2) covers part of the need with no credentials and no bundled runtime. newhinton/Round-Sync, the rclone-on-Android reference, last released on 2024-09-10.
- Roadmap_Blocked.md U-05 (NFS): no change. zhanghai/MaterialFiles #286 has 20 reactions and no implementation since 2020-05-07.
- Roadmap_Blocked.md secure local discovery and cross-device transfer: when unblocked it depends on "Target API 36, then API 37 with the local-network permission flow" (P2).

### P0

- [ ] P0 — Require opt-in, a per-install token and path scoping on the automation broadcast
  Why: `AutomationReceiver` is exported with no permission, so any installed app can make this app copy, move, overwrite or upload files using its all-files, root and Shizuku access.
  Evidence: `feature/transfer/src/main/AndroidManifest.xml` (receiver `android:exported="true"`, no `android:permission`, actions `COPY`/`MOVE`/`ZIP`/`UPLOAD`), present in the merged manifest of the published v1.6.2 APK; `AutomationContract.parse` checks only NUL bytes, source count and key length; `FileRepositoryFactory.getTransferRepository` picks root or Shizuku from the destination path; `verifyExportedSurfaceSmoke` in root `build.gradle.kts` does not inspect receivers or library-module manifests; CVE-2026-40000 (same class in another file manager, https://nvd.nist.gov/vuln/detail/CVE-2026-40000); RESEARCH.md S1.
  Touches: `feature/transfer` (`AutomationReceiver.kt`, `AutomationContract.kt`, `TransferService.kt` result broadcast, manifest), `feature/settings` (switch, token display and regenerate, path allowlist), root `build.gradle.kts`, `docs/DEVELOPMENT.md`, `README.md` permission table row "Transfer and share services", `SECURITY.md`.
  Acceptance: with the Settings switch off (the default) every automation broadcast returns `RESULT_CANCELED` with result data `automation_disabled` and starts no service; with it on, a request whose `token` extra does not match the per-install random token is rejected with `bad_token`; a request whose canonical source or destination lies inside this app's data directory, `.vault`, or another package's `Android/data`, `Android/obb` or `Android/media` directory is rejected with `path_not_allowed` unless the user added that path to the allowlist in Settings; the result broadcast is sent only with `setPackage(<reply_package extra>)`; the Gradle gate fails when any module manifest declares an exported receiver, service or activity that has no `android:permission` and is not named in a reviewed list inside the build script; JVM tests cover each rejection reason.
  Complexity: M

### P1

- [ ] P1 — Raise junrar to 7.6.1 or later and BouncyCastle to 1.85 or later, and put RAR extraction under a watchdog
  Why: both pinned versions are inside published High and Critical advisories, and the junrar one sits on the extraction call this app makes: a crafted RAR4 archive pins a CPU core because the byte budget and cancellation check are only reached when data is written.
  Evidence: GHSA-h9h9-2rmf-rvhp (junrar `<= 7.6.0`, fixed 7.6.1, https://github.com/advisories/GHSA-h9h9-2rmf-rvhp); `core/data/.../ArchiveHelper.kt:676` `archive.extractFile(header, boundedOutput)`; GHSA-9pwp-9qqc-pr26, GHSA-cggx-vw4r-j93f, GHSA-qp49-qgx5-5m26 (bcprov fixed 1.85); pins `junrar = 7.6.0`, `bouncycastle = 1.84` in `gradle/libs.versions.toml`; current releases 8.1.2 and 1.87 on Maven Central (2026-12-24); RESEARCH.md S2, S3.
  Touches: `gradle/libs.versions.toml`, `core/data/src/main/java/com/explorer/fileexplorer/core/data/ArchiveHelper.kt`, `core/data/src/test`, `core/network` SFTP tests.
  Acceptance: the catalog pins junrar at 7.6.1 or later (junrar 8 is a major version: read its release notes before choosing it) and bcprov/bcpkix at 1.85 or later; each RAR entry extraction runs under a watchdog that closes the archive and fails the operation when no byte is written for 30 seconds; a JVM test with a stub extraction that never writes proves the watchdog fires and the coroutine completes with an error; if the advisory's proof-of-concept archive can be obtained it is added as a fixture that must fail within 5 seconds; existing archive and SFTP tests pass; an OSV query for both coordinates at the new pins returns no advisory.
  Complexity: S

- [ ] P1 — Move the Gradle wrapper to 8.14.9 and pin its checksum
  Why: 8.14.4 predates four advisory batches, including two Critical code-injection advisories that apply to builds using a version catalog and Kotlin DSL, and the wrapper download has no checksum pin.
  Evidence: https://github.com/gradle/gradle/security/advisories/GHSA-3cfg-jpcr-gfp3 (fixed 8.14.7); https://github.com/gradle/gradle/security/advisories/GHSA-586q-8676-p43g and https://github.com/gradle/gradle/security/advisories/GHSA-882j-w269-vr32 (fixed 8.14.9, released 2026-12-10); `gradle/wrapper/gradle-wrapper.properties` (8.14.4, no `distributionSha256Sum`); `settings.gradle.kts` (exclusive-content JitPack repository); RESEARCH.md S8.
  Touches: `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew`, `gradlew.bat`, the upgrade-readiness check in root `build.gradle.kts`.
  Acceptance: the wrapper properties name `gradle-8.14.9-bin.zip`, carry the `distributionSha256Sum` that gradle.org publishes for that file, and keep `validateDistributionUrl=true` and `networkTimeout=10000`; the upgrade-readiness check fails when `distributionSha256Sum` is missing or the wrapper version is below 8.14.9; `gradlew --version` prints 8.14.9; `gradlew assembleRelease testDebugUnitTest` passes.
  Complexity: S

- [ ] P1 — Point backup exclusions at the real DataStore path and add device-transfer rules
  Why: neither rules file excludes the security preferences they name, and a device-to-device transfer copies the database and vault payloads because there is no `<device-transfer>` section; `SECURITY.md` and `README.md` state these are excluded.
  Evidence: `feature/security/.../SecurityScreen.kt:58` `preferencesDataStore("security_prefs")` writes `files/datastore/security_prefs.preferences_pb`; `app/src/main/res/xml/backup_rules.xml` excludes `sharedpref` / `security_prefs.preferences_pb`; `data_extraction_rules.xml` excludes `root` / `datastore/security_prefs.preferences_pb` and has only `<cloud-backup>`; https://developer.android.com/identity/data/autobackup (a missing `<device-transfer>` section means that mode "is fully enabled for all content"); `SECURITY.md` lines 16–17; RESEARCH.md S5.
  Touches: `app/src/main/res/xml/backup_rules.xml`, `app/src/main/res/xml/data_extraction_rules.xml`, root `build.gradle.kts` (new check), `SECURITY.md`, `README.md` privacy paragraph.
  Acceptance: both files exclude `domain="file" path="datastore/security_prefs.preferences_pb"`, `domain="file" path=".vault/"`, the three `file_explorer.db*` database files and the `sharedpref` files `cloud_accounts.xml`, `share_server.xml` and `usb_storage.xml` (persisted tree grants do not travel); `data_extraction_rules.xml` has a `<device-transfer>` section with the same exclusions; a Gradle check fails when an exclusion names a DataStore or SharedPreferences file that no source file declares; after `adb shell bmgr backupnow` and a restore onto a wiped emulator, `files/datastore/security_prefs.preferences_pb`, `files/.vault/` and `databases/file_explorer.db` do not exist; `SECURITY.md` lists what is and is not backed up, including whether `plugin_trust` travels.
  Complexity: S

- [ ] P1 — Ship the Android build of zstd-jni and remove desktop natives and unused BouncyCastle tables from the APK
  Why: the v1.6.2 APK contains Windows and macOS zstd libraries and no Android one, so `.zst` and `.tar.zst` have no native codec to load, and 3,173,063 of its 8,368,770 compressed payload bytes are files Android never uses.
  Evidence: v1.6.2 APK entry listing: `win/{amd64,x86,aarch64}/libzstd-jni-1.5.6-4.dll` and `darwin/{aarch64,x86_64}/libzstd-jni-1.5.6-4.dylib` (1,958,248 bytes compressed), no `lib/<abi>/libzstd-jni*.so`, `org/bouncycastle/pqc/legacy/picnic/*` (1,214,815 bytes compressed); `ArchiveHelper.kt:717` (`CompressorStreamFactory.ZSTANDARD`); `zstd-jni-1.6.0-3.aar`, 975,617 bytes, at https://repo1.maven.org/maven2/com/github/luben/zstd-jni/1.6.0-3/; RESEARCH.md S4.
  Touches: `gradle/libs.versions.toml` (`zstd-jni` 1.6.0-3 with the `aar` artifact type), `core/data/build.gradle.kts`, `app/build.gradle.kts` (`packaging.resources.excludes`), root `build.gradle.kts` (APK content check), `core/data/src/androidTest`.
  Acceptance: the release APK has `lib/<abi>/libzstd-jni-*.so` for every ABI it ships and no entry under `win/`, `darwin/`, `linux/`, `freebsd/` or `org/bouncycastle/pqc/legacy/picnic/`; a Gradle check on the built APK fails if either condition regresses; the release APK is at least 2 MB smaller than a build of the parent commit; an instrumented test creates a `.tar.zst`, lists it and extracts it on an arm64 emulator or device; the SFTP connection tests pass with the Picnic resources removed.
  Complexity: S

- [ ] P1 — Narrow the FileProvider path map and grant shared URIs explicitly
  Why: `file_paths.xml` maps the filesystem root and the whole of the app's `files/` and `cache/` directories, which Android's guidance says not to do, and the document picker now landing hands URI grants to other apps.
  Evidence: `app/src/main/res/xml/file_paths.xml` (`<root-path name="root" path="."/>`, `<files-path path="."/>`, `<cache-path path="."/>`); https://developer.android.com/privacy-and-security/risks/file-providers ("Do not use the <root-path> path element in the configuration"); CVE-2026-40000 abused a file manager's `root_path` provider entry; Android 18 stops implicit URI grants on `ACTION_SEND` for apps targeting API 38 (https://developer.android.com/about/versions/18/features-and-changes); RESEARCH.md S7.
  Touches: `app/src/main/res/xml/file_paths.xml`, the `ACTION_SEND` / `ACTION_VIEW` call sites in `feature/browser/.../BrowserScreen.kt`, `app/.../PickerIntentResolver.kt`, a staging helper in `core/data`, root `build.gradle.kts`.
  Acceptance: `file_paths.xml` contains no `root-path`, `files-path` or `cache-path` element with `path="."`; it declares `external-path`, one `root-path` limited to `storage/` for removable volumes, and `cache-path path="shared/"`; a file that lives outside shared storage (root or Shizuku location) is copied to `cache/shared/<random>/` before it is shared, and that folder is emptied at app start when older than 24 hours; every outgoing `ACTION_SEND`, `ACTION_SEND_MULTIPLE` and `ACTION_VIEW` intent sets `ClipData` and `FLAG_GRANT_READ_URI_PERMISSION`; a test asserts `FileProvider.getUriForFile` throws for `files/.vault/x`, `files/datastore/security_prefs.preferences_pb` and `databases/file_explorer.db`; the Gradle gate fails on a `path="."` under those three element types.
  Complexity: M

- [ ] P1 — Let WebDAV reach self-hosted servers: per-connection HTTP opt-in and certificate fingerprint trust
  Why: `http://` WebDAV is refused by the platform default and HTTPS with a self-signed or private-CA certificate fails the system trust store, which together describe most home NAS setups; `docs/CAPABILITIES.md` lists WebDAV as "HTTP or HTTPS".
  Evidence: `core/network/.../webdav/WebDavFileRepository.kt:53-57` (default `OkHttpSardine()`, `if (connection.useTls) "https" else "http"`); the v1.6.2 merged manifest has neither `usesCleartextTraffic` nor `networkSecurityConfig`; https://developer.android.com/privacy-and-security/security-config ("cleartext support is disabled by default"); `core/network/.../sftp/SftpKnownHostsStore.kt` as the in-repo trust-on-first-use precedent; RESEARCH.md S6. Runtime failure not yet reproduced on a device.
  Touches: `core/network/.../webdav/WebDavFileRepository.kt`, a new WebDAV trust store beside `SftpKnownHostsStore`, the connection entity and a Room migration in `core/database`, the connection editor in `feature/network`, `app/src/main/res/xml/network_security_config.xml` and the manifest attribute, `docs/CAPABILITIES.md`.
  Acceptance: the connection editor shows the server certificate's SHA-256 fingerprint when the system trust store rejects it and offers a "Trust this certificate" switch; the fingerprint is stored per connection under `noBackupFilesDir`, and later connections succeed only while it matches; a changed certificate produces a distinct "certificate changed" error that names both fingerprints; an `http://` connection works only when that connection has "Allow unencrypted HTTP" switched on, and the connection list labels it "Unencrypted"; the network security config permits cleartext at the platform level while the WebDAV client itself refuses cleartext for connections without the switch; MockWebServer tests cover system-trusted, fingerprint-trusted, changed-fingerprint and cleartext-refused cases.
  Complexity: M

- [ ] P1 — Offer a working route into Android/data when Shizuku cannot bind or the shell user is denied
  Why: on Shizuku 13.6.0 the UserService never connects on some devices, and some Android 16 builds deny the shell user inside Android/data; in both cases the user sees an error, has no way into the folder and cannot tell which of the two happened.
  Evidence: RikkaApps/Shizuku #1198, #2633, #2800 (bind failure) and #1574 (shell user denied on Android 16), all open on 2026-12-24; d4rken-org/sdmaid-se PR #2606 (same failure, resolved by timing out and reporting it); FossifyOrg/File-Manager PR #152 (opens data/obb in the system Files app on Android 14+); `core/storage/.../ShizukuManager.kt` `BIND_TIMEOUT_MS = 10_000L` (uncommitted); RESEARCH.md S9. The system-Files hand-off needs validation on Android 16.
  Touches: `core/storage/.../ShizukuManager.kt`, `feature/browser/.../FolderErrorBanner.kt`, `BrowserViewModel.kt`, the diagnostics export in `feature/settings`, `docs/CAPABILITIES.md`.
  Acceptance: when the UserService does not connect within the timeout, the folder banner reads "Shizuku <server version> (uid <uid>) did not start the file service"; when the server version is 13.6.0 it adds that this build has open upstream reports of the failure; when the service is bound but a list or read call returns a permission error, the banner reads "Android denied the Shizuku shell user access to this folder" and is a distinct state; both states have an "Open in system Files" action that launches the system document browser at `Android/data`; the same facts are written to `DiagnosticLog`; `docs/CAPABILITIES.md` lists the Shizuku builds and Android versions each release was exercised on; JVM tests drive the timeout path and the permission-denied path with a fake binder and assert banner state and log entry.
  Complexity: S

### P2

- [ ] P2 — Replace Shizuku shell-text listing with a typed AIDL file service
  Why: parsing `ls -lAp` through a 4 MiB output cap drops modification times, cannot list very large folders and cannot copy between Android/data and any other location; both closed-source leaders logged fixes for these exact cases, and MaterialFiles avoids the class by binding a typed remote file service. A service running as the shell user still inherits any OS denial (RikkaApps/Shizuku #1574), so a device check on Android 16 comes first.
  Evidence: `core/data/.../ShizukuFileRepository.kt` (`ls -lAp --`; copy and move require `ShizukuPaths.isAllowed` on both ends), `ShellProcessRunner.MAX_OUTPUT_BYTES = 4 * 1024 * 1024`, `ShizukuLsEntry` has no time field (uncommitted, read 2026-12-24); `ShizukuPaths.kt` hardcodes `/storage/emulated/0/Android/data` and `/obb`; zhanghai/MaterialFiles `provider/root/ShizukuFileServiceLauncher.kt` (binds `IRemoteFileService`); Total Commander history 2025-10-16 ("Folders with more than about 10-20'000 entries couldn't be listed via Shizuku") and 2025-11-05 (https://plugins.ghisler.com/android/history2.txt).
  Touches: `core/storage/src/main/aidl/` (new `IShizukuFileService`), `core/storage/.../ShizukuShellService.kt`, `core/storage/consumer-rules.pro`, `core/storage/.../ShizukuPaths.kt`, `core/data/.../ShizukuFileRepository.kt`, `verifyReleaseShrinkerKeeps` in root `build.gradle.kts`.
  Acceptance: listing returns name, size, mode, modification time and symlink target from `java.io.File` / `android.system.Os` calls inside the UserService, with no shell process, in pages of at most 1,000 parcelables; a folder holding 50,000 entries lists completely on an emulator; copy and move work in both directions between `Android/data/<pkg>/` and `Download/` through `ParcelFileDescriptor` pipes with progress and cancellation; the allowed roots are derived from the current user's mounted volumes, with no hardcoded `/storage/emulated/0`; on first use per folder the service probes list, read and write separately and the UI offers only the operations that passed (the approach of d4rken-org/butler PR #249); the result of running list, read, copy-out and copy-in on an Android 16 device with current system updates is recorded in `docs/CAPABILITIES.md` before the work is merged; the shrinker keep gate covers the new service and its parcelables; JVM tests run the repository against an in-process fake of the AIDL interface.
  Complexity: L

- [ ] P2 — Add stream open and write to the `FileRepository` contract and test every provider pair
  Why: with only whole-file operations, each cross-provider copy is a special case chosen by `getTransferRepository` (USB if any source is USB, otherwise the destination's repository), and the viewers read through `File(path)`, so a remote or Shizuku-only file needs a local copy before it can be opened.
  Evidence: `core/data/.../FileRepository.kt` (list, copy, move, delete, create, rename, search and checksum methods; no stream method); `core/data/.../FileRepositoryFactory.kt:50-52`; `File(path)` / `ZipFile(path)` / `RandomAccessFile` in `feature/editor` (`EditorScreen.kt`, `HexEditorScreen.kt`, `DocumentPreviewScreen.kt`, `DocumentPreviewParser.kt`); RESEARCH.md Architecture Assessment.
  Touches: `core/data/.../FileRepository.kt` and every implementation (local, root, Shizuku, USB, `NetworkRepoAdapter`, plugin), `feature/transfer/.../TransferQueueManager.kt`, the viewer entry points in `feature/editor`, `core/data/src/test`.
  Acceptance: `FileRepository` exposes `openInput(path)` and `openOutput(path)` implemented by every repository; when source and destination repositories differ and no native path exists, the transfer engine copies through those streams with progress, cancellation and the existing conflict handling; a parameterized JVM test copies a 5 MB file across every ordered pair of fake-backed repositories and compares SHA-256 digests; the text viewer opens a file served by an SFTP fake without writing a temporary copy to shared storage.
  Complexity: L

- [ ] P2 — Capture uncaught crashes to a local file and include them in the diagnostics export
  Why: the only log is an in-memory operation log, so a crash leaves nothing to attach; issue #3 arrived with no log and two outside contributors had to guess at the cause.
  Evidence: no `UncaughtExceptionHandler` in any Kotlin source at `6492cdc`; `DiagnosticLog` is in-memory, exported by `shareDiagnosticLog` in `feature/settings/.../SettingsScreen.kt`; issue #3 ("no log"), pull request #4; RESEARCH.md S13.
  Touches: `app/src/main/java/com/explorer/fileexplorer/App.kt`, `core/data/.../DiagnosticLog.kt`, `feature/settings/.../SettingsScreen.kt`, both backup rule files.
  Acceptance: a handler installed in `Application.onCreate` writes `files/diagnostics/crash-<epoch>.txt` (stack trace, app version and versionCode, SDK level, device model, the last 200 `DiagnosticLog` entries) and then calls the previous handler; at most 5 crash files are kept; the next launch shows a snackbar "Crash report saved" with a Share action; the diagnostics export includes the crash files; `files/diagnostics/` is excluded in `backup_rules.xml` and `data_extraction_rules.xml`; nothing is transmitted without the user choosing Share; a JVM test covers the writer and the 5-file rotation.
  Complexity: S

- [ ] P2 — Refresh network and storage libraries, with a per-connection legacy-algorithm switch for SFTP
  Why: sshj 0.50.0 is a security and hardening release whose default profile drops SHA-1 RSA signatures, DSA, SHA-1 key exchange, CBC modes and HMAC-SHA1, so taking it without a switch cuts off older NAS firmware; five other pins trail current stable releases.
  Evidence: https://github.com/hierynomus/sshj/releases/tag/v0.50.0 (`SecurityProfile.LEGACY` restores the old set); Maven metadata on 2026-12-24: sshj 0.40.0 → 0.50.0, smbj 0.13.0 → 0.15.0, zip4j 2.11.6 → 2.12.0, DataStore 1.1.1 → 1.3.0, biometric 1.2.0-alpha05 → 1.4.0, coroutines 1.9.0 → 1.11.0; `sevenzipjbinding = "16.02-2.01"` in `gradle/libs.versions.toml` is referenced by no library entry.
  Touches: `gradle/libs.versions.toml`, the SFTP client in `core/network/.../sftp/`, the connection entity and editor (`core/database`, `feature/network`), `verifyDependencyProvenance` in root `build.gradle.kts`.
  Acceptance: the catalog carries the versions above and no unused `[versions]` key (a Gradle check fails on one); SFTP to a server with current defaults connects with no setting changed; a connection with "Allow legacy algorithms" on connects to an in-process test SSH server that offers only `ssh-rsa` and `diffie-hellman-group14-sha1`; without the switch the error states that the server offers only legacy algorithms and names the switch; SMB, ZIP, biometric-unlock and settings-persistence tests pass.
  Complexity: M

- [ ] P2 — Add a manual update check against GitHub Releases
  Why: the APK is distributed only through GitHub Releases and the app has no way to learn a newer build exists; 5,064 downloads of v1.6.2 will not receive the Shizuku fix unless each user revisits the repository.
  Evidence: release asset counters on 2026-12-24 (v1.6.2: 5,064 of 5,689 total); no `releases/latest` or `api.github.com` reference in Kotlin sources; release notes already publish the APK SHA-256 (https://github.com/SysAdminDoc/FileExplorer/releases/tag/v1.6.2); issue #6 install flow in flight.
  Touches: `feature/settings` (About section), a small client in `core/network`, the APK install flow added for issue #6, `README.md` privacy paragraph.
  Acceptance: Settings → About has a "Check for updates" button that requests `https://api.github.com/repos/SysAdminDoc/FileExplorer/releases/latest`, compares `tag_name` with the installed version and shows the newer version's notes; a "Check when the app starts" switch exists, is off by default and checks at most once per 24 hours; "Download" saves the APK asset to cache, verifies it against the SHA-256 in the release body, and hands it to the install flow, refusing on mismatch; with the button unused and the switch off no request to github.com is made; JVM tests cover version comparison (1.6.2 < 1.7.0, 1.10.0 > 1.9.9) and digest mismatch; the README privacy paragraph lists the check.
  Complexity: S

- [ ] P2 — Accept shared files ("Save to FileExplorer") and "Open with" for the built-in viewers
  Why: the manifest has no incoming `SEND` or `VIEW` filters, so other apps cannot save into a folder through this app and the viewers being built for issue #5 can only be reached from inside it.
  Evidence: `app/src/main/AndroidManifest.xml` at `6492cdc` and uncommitted (only `MAIN`, picker and tile filters); issue #5; Microsoft "Dirty Stream" guidance for share targets — never trust the provider-supplied filename (https://www.microsoft.com/en-us/security/blog/2024/05/01/dirty-stream-attack-discovering-and-mitigating-a-common-vulnerability-pattern-in-android-apps/); Total Commander history 2026-02-13 ("Added some missing BROWSABLE categories to the intent filters", https://plugins.ghisler.com/android/history2.txt).
  Touches: `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `PickerContract.kt` (folder choice), a new filename sanitizer in `core/data`, viewer entry points in `feature/editor`.
  Acceptance: FileExplorer appears in the system share sheet for any MIME type; choosing it opens the folder chooser and writes each stream into the chosen folder; the stored name comes from `OpenableColumns.DISPLAY_NAME` passed through a sanitizer that removes path separators, `..` segments, control characters and leading dots, caps the name at 255 bytes and resolves collisions with a numeric suffix; the canonical destination is checked to be inside the chosen folder before the first byte is written; a JVM test feeds `../../databases/x.db`, `a/b.txt`, an empty name and a 300-character name; `ACTION_VIEW` filters for image, video, audio, PDF, text and archive MIME types open the matching built-in viewer read-only from a `content://` URI; no incoming URI is converted to a file path.
  Complexity: M

- [ ] P2 — Add any installed DocumentsProvider tree as a browsable storage location
  Why: it reaches cloud and sync apps' storage through providers the user already has installed, with no OAuth credentials and no bundled sync runtime; it is the top-voted open request at Fossify and the second at Prism.
  Evidence: FossifyOrg/File-Manager #50 (33 reactions, open since 2024-02-03); Raival-e/Prism-File-Explorer #39 (15 reactions); `core/data/.../UsbStorageManager.kt` `saveTree` already accepts any tree URI and persists the grant, but the entry point (`usbTreePicker` in `BrowserScreen.kt`), labels and error text are USB-only.
  Touches: `core/data/.../UsbStorageManager.kt` and `UsbFileRepository` (generalise or wrap), `feature/browser/.../NavigationDrawerContent.kt` and `BrowserScreen.kt`, `core/model/RepositoryCapabilityMatrix`, `docs/CAPABILITIES.md`.
  Acceptance: the drawer has an "Add storage provider" entry that launches `ACTION_OPEN_DOCUMENT_TREE`; the chosen tree appears as a location labelled with the provider's name and root title, survives a restart through its persisted grant, and can be removed (which releases the grant); list, open, copy in, copy out, rename, delete and create-folder work when the provider's document flags allow them and are disabled with the reason shown when they do not; a revoked grant shows "Access was removed" with a re-grant action; an instrumented test runs the flow against a test DocumentsProvider.
  Complexity: M

- [ ] P2 — Install `.apks`, `.xapk` and `.apkm` containers through PackageInstaller sessions
  Why: the install work for issue #6 covers single APK files; split containers are the adjacent request across the field and Shizuku-backed installation is the request that follows it.
  Evidence: issue #6; d4rken-org/butler PR #88 (merged 2026-08-27: flat `.apks`, `.xapk`, `.apkm`; bundletool sets with `toc.pb` rejected; staging in `/data/local/tmp` for the shell UID; OBB placement); BugeStudioTeam/Buge-Files #93 (2026-12-23); zhanghai/MaterialFiles #1693 (2026-12-20).
  Touches: `feature/apps` (`ApkAnalyzer.kt`, new installer), `core/storage` Shizuku service (session commands), `feature/browser` open action, `app/src/main/AndroidManifest.xml` (install-result receiver, not exported).
  Acceptance: opening one of the three container types lists its APKs and installs the base plus the config splits matching the device's ABIs, density and locales (all splits when split metadata cannot be read) in one `PackageInstaller.Session`; `.xapk` OBB files are copied to `Android/obb/<package>/` after a successful install, through Shizuku or root when direct write is denied; a bundletool `.apks` containing `toc.pb` is rejected with a message that says why; with Shizuku ready the install completes without the system installer screen; failure statuses from the session are shown verbatim with the package name; JVM tests cover split selection against fixture manifests for each container type.
  Complexity: M

- [ ] P2 — Migrate the build to AGP 9.2 or later and Kotlin 2.4.20 or later
  Why: compileSdk 37 with Compose needs AGP 9.2.0 or later, which gates the API 37 work below; the pinned Kotlin Gradle plugin is inside a Moderate build-cache advisory; AGP 9.5.0 adds the `MissingExplicitUriGrant` lint check that guards the FileProvider item.
  Evidence: androidx.pdf 1.0.0-alpha17 note, "a minimum AGP version of 9.2.0 is required when using Compose" (https://developer.android.com/jetpack/androidx/releases/pdf); GHSA-r937-wjx7-w2jp (Kotlin fixed 2.4.20-Beta1, https://github.com/advisories/GHSA-r937-wjx7-w2jp); Maven metadata on 2026-12-24: AGP 8.13.0 → 9.5.3, Kotlin 2.2.21 → 2.5.0; https://developer.android.com/about/versions/18/features-and-changes.
  Touches: `gradle/libs.versions.toml`, `gradle/wrapper/*` (the Gradle version that AGP release requires), every module `build.gradle.kts`, `gradle.properties`, the custom verify tasks in root `build.gradle.kts`, KSP, Hilt and Room plugin versions.
  Acceptance: `gradlew assembleRelease testDebugUnitTest lintRelease` and every custom `verify*` task pass on AGP 9.2 or later with Kotlin 2.4.20 or later; compileSdk is 37; the release APK installs and cold-starts on API 26 and API 36 emulators; `verifyReleaseShrinkerKeeps` passes on the new R8; the configuration phase prints no deprecated-DSL warning.
  Complexity: L

- [ ] P2 — Target API 36, then API 37 with the local-network permission flow
  Why: at targetSdk 37 every SMB, SFTP, FTP and WebDAV connection to a LAN host, the share server's listening sockets and Cast discovery fail (TCP timeout, UDP `EPERM`) until the user grants `ACCESS_LOCAL_NETWORK`; no code blocker was found for 36.
  Evidence: https://developer.android.com/privacy-and-security/local-network-permission; https://developer.android.com/about/versions/17/behavior-changes-17; https://developer.android.com/about/versions/16/behavior-changes-16; localsend v1.18.1 release note (same permission added for Android 17, https://github.com/localsend/localsend/releases/tag/v1.18.1); `MainActivity.kt` already calls `enableEdgeToEdge()`; RESEARCH.md S14. Depends on the AGP migration item for compileSdk 37.
  Touches: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, a new local-network helper in `core/network`, connection screens and `ShareServerService` in `feature/network`, `feature/browser/.../CastMedia.kt`, `MIN_TARGET_SDK` / `MIN_COMPILE_SDK` in root `build.gradle.kts`, the permission table in `README.md`.
  Acceptance: step 1 — targetSdk 36 ships with every screen usable in split-screen and both orientations on a tablet emulator and back navigation working on API 36; step 2 — at targetSdk 37 on an API 37 emulator, connecting to a private-range or link-local host with the permission denied shows "Local network access is off" with a button that opens the permission request, not a generic timeout; with it granted the connection succeeds; starting the share server in LAN mode requests the permission first; connecting to a public host never triggers the request; `ACCESS_LOCAL_NETWORK` is declared only in the build that targets 37; JVM tests cover the host classifier (IPv4 private ranges, IPv6 unique-local and link-local, `.local` names); the two build-gate constants are raised with each step.
  Complexity: M

- [ ] P2 — Run network transfers as user-initiated data transfer jobs on Android 14 and later
  Why: `dataSync` foreground services are limited to 6 hours per 24 hours at targetSdk 35, Android 18 places no-UI `dataSync` processes under memory limits and recommends this migration, and an automation broadcast received in the background cannot start the service on Android 12 and later.
  Evidence: https://developer.android.com/about/versions/15/behavior-changes-15; https://developer.android.com/about/versions/18/features-and-changes ("Migrate `dataSync` transfers to WorkManager or user-initiated data transfer jobs"); https://developer.android.com/develop/background-work/background-tasks/uidt; https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start; `AutomationReceiver.kt` (`runCatching { ContextCompat.startForegroundService(...) }` returns the exception text); RESEARCH.md S10, S11.
  Touches: `feature/transfer` (`TransferService.kt`, `TransferQueueManager.kt`, a new `JobService`, manifest permission `RUN_USER_INITIATED_JOBS`), `AutomationReceiver.kt`, `docs/DEVELOPMENT.md`.
  Acceptance: on API 34 and later an upload or download to SMB, SFTP, FTP or WebDAV started from the UI runs in a job built with `setUserInitiated(true)`, appears in the system Task Manager, continues after the app is swiped from recents and reports progress in the existing notification; on API 26–33, and for local-only copies on every version, the existing service path is unchanged and its `onTimeout` handling keeps its test; an automation request received while the app is in the background returns result data `background_start_not_allowed` and posts a notification whose tap starts the transfer; `docs/DEVELOPMENT.md` documents that result code.
  Complexity: L

### P3

- [ ] P3 — Cover every screen with a D-pad-only traversal test
  Why: the TV work for issue #2 adds focus to the file list; the failure other file managers still have open is toolbar and overflow actions that focus cannot reach, and nothing in the test suite would catch a regression.
  Evidence: issue #2; FossifyOrg/File-Manager #56 ("Google TV: Cannot access the top menu", open since 2024-02-15); TeamAmaze/AmazeFileManager #4655 (2026-06-27); instrumented tests at `6492cdc` contain no key-event traversal.
  Touches: `app/src/androidTest`, `core/ui/src/androidTest`, focus modifiers in `feature/browser`, `feature/settings`, `feature/network`, `feature/transfer`, `feature/security`, `feature/apps`, `feature/search`, `feature/editor`.
  Acceptance: one instrumented Compose test per top-level screen (browser, settings, network connections, transfer queue, storage analyzer, trash, security, apps, search, viewer) sends only `DPAD_UP/DOWN/LEFT/RIGHT`, `DPAD_CENTER` and `BACK` key events and asserts that every node with an `onClick` semantics action — top-bar actions and overflow entries included — gains focus at least once and can be activated; the tests run on a TV emulator profile at 1920x1080; a screen that fails is fixed in the same change.
  Complexity: M

- [ ] P3 — Turn on automated accessibility checks in the Compose instrumented tests
  Why: accessibility coverage is one test of one file row; the Compose test library can run label, contrast, touch-target and traversal-order checks on every interaction at no authoring cost per screen.
  Evidence: `core/ui/src/androidTest/.../AccessibilitySemanticsTest.kt` (single test `fileRowExposesActionsDescriptionAndTouchTargetInRtlLargeText`); https://developer.android.com/develop/ui/compose/accessibility/testing (`ui-test-junit4-accessibility`, `enableAccessibilityChecks()`, from Compose 1.8.0); `androidx.compose.ui:ui-test-junit4-accessibility` is absent from every build file.
  Touches: `gradle/libs.versions.toml`, `core/ui/build.gradle.kts`, `app/build.gradle.kts`, the instrumented tests in `core/ui` and `app`.
  Acceptance: the artifact is an `androidTestImplementation` dependency; every screen-level Compose test calls `enableAccessibilityChecks()` before its first action; the browser, settings, network, transfer and viewer screens produce zero check failures in the default dark theme and in the light theme; a deliberately unlabeled clickable in a test fixture fails the suite.
  Complexity: S

- [ ] P3 — Register the nine translations for Android's per-app language setting
  Why: the app ships Arabic, German, Spanish, French, Japanese, Korean, Brazilian Portuguese, Russian and Simplified Chinese but declares no locale config, so Android 13 and later do not list it under per-app languages.
  Evidence: `core/designsystem/src/main/res/values-{ar,de,es,fr,ja,ko,pt-rBR,ru,zh-rCN}/strings.xml`; no `localeConfig` or `generateLocaleConfig` in any manifest or build file; https://developer.android.com/guide/topics/resources/app-languages.
  Touches: `app/build.gradle.kts` (`androidResources { generateLocaleConfig = true }`), `app/src/main/res/resources.properties` (`unqualifiedResLocale=en-US`), `feature/settings`.
  Acceptance: the merged manifest has `android:localeConfig` listing English and the nine translations (a hand-written `locales_config.xml` is used if the generated one omits library-module locales); on an API 33 or later emulator, system Settings → Apps → FileExplorer → Language lists all ten; the app's Settings screen has a Language row that opens `Settings.ACTION_APP_LOCALE_SETTINGS` on API 33 and later and is hidden below; `verifyAccessibilityLocalization` fails when a `values-*` folder exists that the locale config does not list.
  Complexity: S

- [ ] P3 — Make the privacy statement match the bundled Cast transport component
  Why: the README says the app has no behavioural analytics SDK, while the APK contains Google's `datatransport` runtime brought in by the Cast framework dependency.
  Evidence: v1.6.2 merged manifest (`com.google.android.datatransport.runtime.backends.TransportBackendDiscovery`, `...scheduling.jobscheduling.JobInfoSchedulerService`); dependency `com.google.android.gms:play-services-cast-framework` 22.3.1 in `gradle/libs.versions.toml`; `README.md` privacy paragraph; `CastContext.getSharedInstance` in `feature/browser/.../CastMedia.kt` and `CastButtonFactory.setUpMediaRouteButton` in `BrowserScreen.kt`; RESEARCH.md S12.
  Touches: `README.md`, `docs/CAPABILITIES.md`, `feature/browser/.../CastMedia.kt`, `feature/browser/.../BrowserScreen.kt`, `feature/settings`.
  Acceptance: the README privacy paragraph and `docs/CAPABILITIES.md` name the Cast SDK and its transport component; neither `CastContext.getSharedInstance` nor `CastButtonFactory.setUpMediaRouteButton` runs until the user opens a media file or taps a Cast control, and an instrumented test asserts the Cast context has not been created after a cold start into the browser; Settings has a "Cast support" switch (on by default) that, when off, removes the Cast button and prevents SDK initialisation for the life of the process.
  Complexity: S

- [ ] P3 — Create symbolic links in root, Shizuku and app-private locations
  Why: link creation is absent, it is a standing request against the closest open-source competitor, and it is cheap once a privileged file service exists.
  Evidence: zhanghai/MaterialFiles #702 (11 reactions, open since 2022-03-12); `Files.createSymbolicLink` appears only in tests at `6492cdc`.
  Touches: `core/data/.../FileRepository.kt` (new operation and capability flag), `LocalFileRepository`, `RootFileRepository`, `ShizukuFileRepository`, the action menu in `feature/browser`.
  Acceptance: "Create link" is offered where the repository reports the capability; it creates the link through `android.system.Os.symlink` locally and the equivalent call in the root and Shizuku paths; the listing shows the link and its target; the action is not shown on shared-storage paths where the filesystem rejects links; a JVM test creates and resolves a link in a temporary directory and asserts the unsupported-path error.
  Complexity: S

- [ ] P3 — Show a storage trend and days-until-full estimate in the storage analyzer
  Why: the analyzer reports a snapshot only; a trend answers "when will this fill up" and is a recent addition in the most-starred storage tool in the same niche.
  Evidence: d4rken-org/sdmaid-se v2.0.4-rc0 release notes, 2026-08-25 ("estimate days until full, and warn before space runs out"); `core/data/.../StorageAnalyzer.kt`, `feature/browser/.../StorageAnalyzerScreen.kt`.
  Touches: `core/database` (new table and migration), `core/data/.../StorageAnalyzer.kt`, `feature/browser/.../StorageAnalyzerScreen.kt`.
  Acceptance: one used/free sample per volume per day is stored when the analyzer opens (at most 365 rows per volume); the screen draws used space over the last 30 and 90 days and shows "Full in about N days" from a linear fit over the last 30 samples; the estimate is hidden with fewer than 7 samples or a non-positive slope; JVM tests cover the fit and its edge cases, and `AppDatabaseMigrationTest` covers the migration.
  Complexity: M

- [ ] P3 — Use androidx.pdf for PDF viewing on API 28 and later
  Why: search, text selection, link navigation and password entry come with the library, where the `PdfRenderer` reader being written for issue #5 has to build each one by hand.
  Evidence: issue #5; https://developer.android.com/jetpack/androidx/releases/pdf (1.0.0-beta01 on 2026-08-26; read and render backported to API 28); zhanghai/MaterialFiles #1115 (PDF viewer request, open since 2024-01-24); MiXplorer changelog ("Added text selection support to the PDF viewer"). Depends on the AGP migration item (alpha17 note).
  Touches: `gradle/libs.versions.toml`, `feature/editor/build.gradle.kts`, `feature/editor/.../PdfReader.kt` and `PdfSession.kt` (uncommitted), `CHANGELOG.md`.
  Acceptance: on API 28 and later a PDF opens in the androidx.pdf viewer with text search, selection and copy, link taps and a password field for encrypted files; on API 26–27 the `PdfRenderer` reader is used; the APK size change is recorded in `CHANGELOG.md`; an instrumented test opens a three-page fixture, searches for a known word and asserts one hit.
  Complexity: M
