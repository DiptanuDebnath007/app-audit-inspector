# AppAudit Inspector (Android QA & UX Auditor)

An on-device Android application you install on your phone to inspect **any other installed Android app**, automatically traverse its screens, find user-facing bugs, functional errors, layout defects, accessibility gaps, and UX improvement opportunities, and produce **annotated screenshots + detailed explanations** you can share directly as HTML or PDF.

## What It Detects

1. **Functional Bugs**
   - **Unresponsive / Dead Buttons**: Clickable controls that trigger no screen change, dialog, or toast feedback when tapped.
   - **Error & Crash Text**: Surfaces error banners, stack traces, `"Something went wrong"`, HTTP 4xx/5xx messages, or network failures shown to users.
   - **Empty / Stuck Loading Screens**: Blank screens with no meaningful content or screens stuck showing a loading spinner.
2. **UI & Layout Bugs**
   - **Clipped / Off-Screen Controls**: Buttons or labels extending outside viewport bounds.
   - **Overlapping Interactive Controls**: Sibling clickable views overlapping and causing mis-taps.
   - **Collapsed / Zero-Size Clickables**: Enabled interactive views with `0px` dimensions.
   - **Truncated Labels**: Button or heading text cut off with `...` / `…`.
3. **UX, Copy & Accessibility Improvements**
   - **Small Touch Targets (`< 48x48 dp`)**: Controls hard to tap accurately with a thumb.
   - **Missing TalkBack Labels**: Icon/image buttons missing `contentDescription`.
   - **Unlabeled Input Fields**: Editable text fields missing hints or labels.
   - **Developer Placeholder Copy**: Leaked strings like `TextView`, `Lorem ipsum`, `TODO`.
   - **High Screen Clutter**: Overly dense screens with too many simultaneous clickable targets.
4. **Optional AI Visual UX Review**
   - Paste an optional Gemini API key in **Settings** to analyze captured screenshots for visual polish, contrast, and product UX improvements. Works 100% offline without a key using the built-in heuristic engine.

## How to Build the Installable `.apk` File

Because this Mac workspace does not currently have Java JDK or the Android SDK installed, you can generate the `.apk` using either option below:

### Option A: Android Studio (Local)
1. Install [Android Studio](https://developer.android.com/studio).
2. Open `/Users/diptanudebnath/Desktop/faulty` in Android Studio and let Gradle sync.
3. Click **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. Copy `app/build/outputs/apk/debug/app-debug.apk` to your Android phone and tap it to install (or run `adb install app/build/outputs/apk/debug/app-debug.apk`).

### Option B: GitHub Actions (No Local Android Studio Needed)
1. Push this folder to a GitHub repository.
2. Go to the **Actions** tab and run **Build Android APK** (`.github/workflows/build-apk.yml`).
3. Download the `AppAudit-Inspector-debug-apk` artifact (`app-debug.apk`) and install it on your phone.

## Using AppAudit on Your Phone

1. Open **AppAudit Inspector** and enable:
   - **Accessibility Inspector Service** (required to read UI trees, crawl screens, and capture screenshots).
     - *Android 13/14/15 sideload note*: If Android greys out the Accessibility toggle for a manually installed APK, open **Phone Settings > Apps > AppAudit Inspector > 3-dot menu (top right) > Allow restricted settings**, then return and enable it.
   - **Floating Control Overlay** (gives you a draggable **Scan / Pause / Stop** pill while inside the target app).
2. Pick the target app on the **Inspect** tab and tap **Audit**.
3. Let AppAudit crawl automatically (with **Safe Mode** enabled by default to skip Delete/Logout/Pay buttons), or tap **Pause** to log in manually, navigate to any screen, and tap **Scan** on the floating pill.
4. Tap **Stop** (or wait for the crawl limit) to review the **Report** with annotated screenshots, plain-English **User Impact**, **Detailed Explanation**, **How to Fix / Improve**, and **Share HTML** / **Save PDF** export.
# app-audit-inspector
