<p align="center"><img src="docs/icon.png" width="128" alt="GitStore icon"></p>

# GitStore

An App Store app for installing APKs straight from GitHub releases.

**Install:** download the latest `GitStore-*.apk` from [Releases](https://github.com/Deli5150/GitStore/releases) and open it on your phone. After that, GitStore keeps itself up to date.

| <img src="docs/screenshots/android-news.png" width="180" alt="News"> | <img src="docs/screenshots/android-apps.png" width="180" alt="Delta Apps"> | <img src="docs/screenshots/android-app-page.png" width="180" alt="App page"> | <img src="docs/screenshots/android-search.png" width="180" alt="Search"> | <img src="docs/screenshots/android-settings.png" width="180" alt="Settings"> |
|---|---|---|---|---|

- **News**: the latest releases of the Delta Apps (the store owner's repos) and the apps you follow, with release notes.
- **Delta Apps**: every repo (except GitStore itself) by the store owner (default `Deli5150`, changeable in Settings) that has an APK in its releases. A toggle at the top switches to **Following**: any GitHub repo you follow, with or without an APK. Turn on **All Repos** to also list the owner's repos that have no APK; badges on the icons then show which are Android apps, desktop apps (releases without an APK) or works in progress (no releases yet). Their button says VIEW and opens the repo on GitHub.
- **Icons**: GitStore reads each app's `AndroidManifest.xml` and draws its real launcher icon, including adaptive and vector icons, before falling back to an icon in the README or repo.
- **Google Sync** (profile picture on the News tab): sign in with Google to back up settings and followed apps to a private file in Google Drive's hidden app-data folder, and restore them on other devices.
- **Search** (magnifier on the Delta Apps tab): search GitHub, paste `owner/repo` or a link, or enter a username to follow all of their apps.
- **App page**: icon, name, GET/OPEN/UPDATE, an info strip (stars, downloads, developer, version, size, language, forks, updated), What's New (latest full release), Version History (install any older APK), README screenshots, About, and Information.

Icons and screenshots come from each repo's README (images named or captioned "icon"/"logo" become the icon), falling back to launcher icons found in the repo tree.

## Updates
GitStore checks this repo's releases each time it opens. When a newer version is out, a **GitStore Update** banner appears on the News tab, and Settings → GitStore Updates has Check for Updates and a Beta updates switch. Updates install through Android's installer. They are signed with the same key, so your data is kept.

## Google Sync setup

Google only lets a signed app use Drive if its package name and signing key are registered in a Google Cloud project:

1. In [Google Cloud Console](https://console.cloud.google.com/), create a project and enable the **Google Drive API**.
2. Configure the **OAuth consent screen** (External). Add the scopes `drive.appdata`, `userinfo.email` and `userinfo.profile`. While the app is in Testing, add your Google account as a test user.
3. Create **OAuth client IDs** of type **Android** with package `com.deltaapps.gitstore`. Make one for each signing key's SHA-1:
   - release: `keytool -list -v -keystore ~/.android/gitstore-release.keystore -alias gitstore`
   - debug: `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`

The app needs no client ID or secret in code. The consent screen links to the [home page](https://deli5150.github.io/GitStore/) and [privacy policy](https://deli5150.github.io/GitStore/privacy.html), served by GitHub Pages from `docs/`. Until this is done, signing in shows "Google Sync isn't set up for this build".

## GitHub rate limits
Without a token GitHub allows 60 API requests an hour per IP. GitStore keeps responses fresh locally (10 min for releases, 6 h for READMEs and file trees), reads READMEs from raw.githubusercontent.com (free), and saves a snapshot so the store opens instantly and keeps working when limited. Pull to refresh forces a recheck. Add a personal access token (no scopes needed) in Settings for 5,000/hour.

## Build
```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew assembleDebug
```
Release builds are minified. They are signed with `GITSTORE_RELEASE_*` from `~/.gradle/gradle.properties` if set, otherwise with the debug key.

## Releasing
1. Bump `versionCode` (+1) and `versionName` (e.g. `1.0.0-beta.2`, or `1.0.0` for stable) in `app/build.gradle.kts`, then commit.
2. Run `scripts/release.sh [notes.md]`. It builds the signed APK, tags `v<version>` and publishes a GitHub Release with the APK attached. Versions containing `beta` are marked as pre-releases.

The signing key lives outside the repo at `~/.android/gitstore-release.keystore`. **Back it up.** Android only installs updates signed with the same key.
