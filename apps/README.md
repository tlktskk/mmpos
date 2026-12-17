# mmPOS apps (Android · Windows · Mac)

The apps open the live mmPOS (https://tlktskk.github.io/mmpos/) in their own window, so every
change to `index.html` reaches every device without reinstalling. What the apps add over the browser:

- **Direct printing to the network receipt printer** (IP + port 9100 in the shop settings) from any
  device — phones and tablets included — without installing the Windows print helper.
- Printing through the system print dialog, saving CSV/backup files, opening maps / rider / order
  links in the normal browser, the Thai voice for new online orders, and keeping the kitchen screen on.

All of this lives in `shared/bridge.js`, which the apps inject into the page. It answers the page's
calls to the print helper (`http://localhost:9123`), so `index.html` needs no changes.

| Folder | What | Build |
|---|---|---|
| `shared/bridge.js` | the part shared by every app | — |
| `android/` | Android app (Java, WebView) | `./gradlew assembleRelease` |
| `desktop/` | Windows + Mac app (Tauri 2) | `tauri build` |

GitHub Actions (`.github/workflows/apps.yml`) builds all three when anything under `apps/` changes.
Run it by hand with "release" ticked to put the files on the Releases page.

**iPhone / iPad:** open the site in Safari → Share → Add to Home Screen. (A native iOS app needs a
Mac with Xcode and a paid Apple Developer account to install for more than 7 days.)

**Android signing key:** `android/mmpos-sideload.jks` (password `mmpos-sideload`) signs every APK, so
a new APK installs over the old one and keeps the shop's settings. It is only for installing the APK
directly; it is not meant for the Play Store.
