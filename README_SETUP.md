# RoomMate Expenses

Android app built with Kotlin, Jetpack Compose, Firebase Email/Password Authentication and Firebase Realtime Database.

## Included in this build
- Bold multi-colour Material 3 interface: gradient headers and hero cards, soft white list cards, pill chips and category-coloured badges across Home, Room (Overview, Members, Expenses, Notes, Split), Daily, Profile, Login, dialogs and the SMS expense popup
- **Complete Email/Password authentication: Sign in, Create account, and Forgot password**
- Sign-up collects name, mobile number, email and password; the profile is stored under `users/{uid}/profile`
- Create room asks only for a room name; joining asks only for the 6-digit room code
- Email format validation, 8+ character password rule, confirm password, and show/hide password controls
- Friendly authentication error messages and disabled buttons while a request is running
- **Link an existing anonymous account to email/password so its UID, rooms and expenses are preserved**
- Sign out and profile/account section with soft email-verification status and resend/refresh actions
- Firebase Auth state handling; sign-out clears the active room but keeps rooms saved under the account
- **Rooms are optional**: create a room or join with a six-digit invite code from Profile (tap the avatar at the top-left of the header to open Profile)
- Personal expenses live in the Home tab (shown in Personal mode) and are stored per user under `users/{uid}/personalExpenses`
- **Split** section inside the Room tab (Splitwise-style): create groups with a base currency and 6-digit invite code, split expenses equally, by exact amounts, percentages or shares, support multiple payers, foreign currencies with an exchange rate, receipt photos, search/category/month filters, CSV export, group activity, recurring bills (daily/weekly/monthly) with reminders, and settle-up with per-member UPI IDs (open it from the **Split** chip in Room, the **Split groups** shortcut on Room Overview, or a split notification, which switches to Room mode)
- Split groups support **Simplify debts** (minimum number of transfers) or true pairwise debts, partial/over settlements, admin roles, leaving/removing members while keeping history names, archiving (read-only) and deleting a group
- **Daily** tab (milk, maid, water and custom services): each service has a fixed monthly rate and a daily attendance log (Done / Half / Missed). Every Missed day deducts one day's share (monthly rate ÷ days in month) and Half deducts half; a service starting or stopping mid-month is prorated from its start/stop date, and the monthly total is split equally among the room members. Includes a Today checklist, month calendar, monthly bill with payments and "who owes whom" transfers, Mark settled, and editable custom services
- Daily is a standalone ledger stored under `rooms/{roomId}/daily` (it never writes to Split groups or room expenses). Any room member can mark attendance, record payments and mark transfers settled; only the room admin/creator can add, edit, stop or delete services and rates. An admin opening an empty Daily tab seeds Milk, Maid and Water at ₹0 so rates can be set
- Unmarked past days are not automatically charged as missed: they still count as delivered, show an "unmarked" badge, and can be marked done in one tap
- **Switch mode** card (Personal / Room) in Profile (tap the avatar at the top-left of the header). **Personal mode** shows only the **Home** tab (personal overview, expenses and notes); **Room mode** shows **Room** (with Overview, Members, Expenses, Notes and Split sections) and **Daily**. The mode is saved per account and restored on the next sign-in; creating, joining or opening a room and tapping a Split/Daily notification switches to Room mode automatically. There is no bottom Split tab and no bottom Profile tab: **Profile** opens from the circular avatar button (tap it again or press Back to return to the previous tab)
- WhatsApp number is optional; personal expenses never show a room member's phone number
- The active room is saved under the signed-in account in Firebase and is restored after an app restart, reinstall, or login on another device
- Room-wide monthly spending dashboard and personal monthly total
- Add, edit and delete expense entries with a date field: today is selected by default and earlier dates can be chosen manually
- Adding or editing an expense (personal or room) opens a popup form with item, amount, date and category; validation is shown inside the popup and the "Expense added" confirmation still appears after saving a new expense
- Filter expenses by name, by a from/to date range, and (in Room expenses) by member from a member-name drop-down; the list updates only when **Apply filters** is tapped and **Clear filters** resets every filter
- Only the member who added an expense can edit or delete it; deletion always asks for confirmation
- Remove member asks for confirmation; removed members can no longer write expenses because database rules check room membership
- Saved rooms and room memberships are stored under `users/{uid}/savedRooms` and `users/{uid}/roomMemberships`, and are listed in Profile, so opening a joined room does not require the code again
- Notebook is available in both Home (private) and Room (shared) sections
- **Home** (Personal mode) keeps personal Overview, Expenses and Notes; **Room** (Room mode) keeps Overview, Members, Expenses, Notes and Split; **Profile** holds the Personal/Room mode switch, account details, create room, join room and saved rooms only (no personal spending or name/mobile editing)
- Room dashboard includes a category pie chart for the current month
- Categories: Food, Rent, Bills, Travel, Shopping and Other
- Live member and expense lists
- Admin badge and removal UI
- Launcher icon
- GitHub Actions workflow to build and upload a signed release APK
- In-app GitHub Releases updater: checks for new versions, verifies the APK SHA-256, and opens the Android installer
- Notification bell in the top-right of every main screen with an unread badge
- System notifications for new room expenses, notes, members, available updates, and the first launch after every successful app update
- Firebase Cloud Messaging push for new releases via the `updates` topic

## Notifications

The bell icon in the top-right opens the notification history. New room activity added by other members (expenses, notes and joins) creates both a bell badge and an Android system notification. New releases create an **Update available** notification in the same way. The first launch after an update records an **App updated to vX** notification so every successful new version is visible in the bell. On Android 13+ the app asks for notification permission once; if it is denied, alerts still appear in the bell.

Background reminders also run through WorkManager: a split reminder checks due recurring bills and shows when you owe in a group, and a **Daily reminder** runs each evening around 20:00 and notifies you if today's active services (Milk, Maid, Water or custom) are still unmarked. Tapping a split notification opens Room → Split (switching to Room mode if needed); tapping a daily notification opens the Daily tab in Room mode. Reminders use WorkManager and may be delayed by Android battery optimisations.

For release push notifications, the app subscribes to the FCM topic `updates`. The release workflow sends a message to that topic after publishing a GitHub Release when the repository secret `FIREBASE_SERVICE_ACCOUNT` is configured. The push only alerts users; the app still requires tapping **Download & install** and approving the Android install screen.

## Automatic updates

The release workflow in `.github/workflows/android-apk.yml` builds the signed APK and publishes it as a GitHub Release tagged with the app's `versionName` (for example `v1.11`). The release notes contain the `versionCode` and the APK's SHA-256 digest. The app reads those release notes from GitHub over HTTPS and only downloads the release asset when the published `versionCode` is newer than the installed one.

Users see an **Update available** card in the app. Tapping **Download & install** downloads the APK, verifies its SHA-256 against the digest in the release notes, and opens the Android installer. On Android 8+ the user may first need to allow this app to install unknown apps from the system settings screen that opens. The final Install tap is always required by Android; the app cannot install silently.

Rules for safe updates:

- Increase `versionCode` for every release. Keep the `versionName` tag unique, such as `v1.12`.
- Keep the same release signing key. A different keystore prevents an in-place update and forces users to uninstall first.
- Never publish an APK whose digest does not match the `sha256` line in the release notes.
- Manual check is available at **Profile → Check for updates**; automatic checks run at most once every six hours in release builds.

## Firebase setup
1. Keep your project's `app/google-services.json` in place.
2. In Firebase Console, enable **Authentication → Sign-in method → Email/Password**.
3. Under **Authentication → Settings → Authorized domains**, add your Firebase Hosting/domain if you deploy a web client; the Android app uses the default Firebase domains.
4. Optional: customize **Templates → Password reset** and **Verify email** so users recognize the messages.
5. Keep **Anonymous** enabled only if you still have existing guest accounts to migrate; the app now opens on a sign-in screen for new users, and the Profile screen (top-left avatar) lets an existing guest link an email/password to keep the same UID.
6. Create a Realtime Database and verify its URL/region in Firebase.
7. Publish database rules appropriate to your test and production needs. The included `firebase-database.rules.json` requires `auth != null` for room reads/writes, restricts room reads to members, lets a user write only their own member record, allows expense writes only by current room members (and updates/deletes only by the expense author), and allows a user to read/write only their own `profile`, `personalExpenses` and `personalNotes`. Room notes use the same membership and author-ownership checks. Daily services are stored under `rooms/{roomId}/daily`: any current member can write daily entries (with their own `updatedBy`) and create payments/settlements (with their own `paidByUid`/`createdBy`), only the author can delete them, and only the admin/creator can manage services, rates and the one-time default seed (`meta/seeded`). Split groups (`splitGroups`), invite-code mappings (`splitInviteCodes`) and the per-user split group pointers under `users/{uid}/splitGroups` have matching membership checks: only active members can add or edit split data, recurring schedule timestamps may be advanced by any active member so due bills are generated once, members may only change their own UPI ID or leave, and admins/creator manage group settings and members. Publish the updated database rules and `storage.rules` (receipt photos under `splitReceipts/`) together.

### Deploy rules with Firebase CLI (recommended)

Manual Console publishing is easy to mis-target, especially when a project has more than one database. This repo includes `firebase.json` and `.firebaserc`, so the CLI deploys the checked-in rules to the app's database:

```powershell
npm install -g firebase-tools
firebase login
cd D:\Workspace\RoomMateExpenses
firebase deploy --only database,storage --project roommate-expenses-b6c22
```

If the project has multiple Realtime Databases, target the one used by the app:

```powershell
firebase deploy --only database:roommate-expenses-b6c22-default-rtdb,storage --project roommate-expenses-b6c22
```

After publishing, verify from a terminal. This must return `401` or `403`, not `200`:

```powershell
curl.exe -o NUL -w "%{http_code}`n" "https://roommate-expenses-b6c22-default-rtdb.firebaseio.com/rooms.json"
```

You can also open Realtime Database → Rules in the Console and confirm the text starts with `".read": false` and `".write": false` and that the publish timestamp is fresh.

### Automatic rules deployment

`.github/workflows/firebase-rules.yml` deploys the Realtime Database and Storage rules whenever `firebase-database.rules.json`, `storage.rules` or the workflow changes on `main`, or when the workflow is run manually. Add this repository secret first:

- `FIREBASE_SERVICE_ACCOUNT` — the full JSON key from **Firebase Console → Project settings → Service accounts → Generate new private key**. The service account needs permission to manage Realtime Database and Storage rules, for example **Firebase Admin SDK Administrator Service Agent** or **Editor**.

Never commit the service-account JSON. If the secret is missing, the workflow fails with a clear message instead of silently skipping deployment.

The included rules files are a starting point, not a security audit. Split receipt files are readable by any signed-in user who knows the storage path because Storage rules cannot look up Realtime Database membership; tighten them with a trusted backend before real users rely on the app. Do not use public read/write rules for a deployed app. WhatsApp numbers and UPI IDs are user-entered and are not verified by this app.

## Build APK with GitHub Actions
Push the repository to GitHub. Open **Actions → Build RoomMate Expenses Release APK** and download the `RoomMateExpenses-release-apk` artifact after the run succeeds. The workflow also runs on pushes to `main`.

## Install and update on Android (avoid "The app wasn't installed")
Install **only the APK**, never the ZIP:

1. Open **Releases** (not the green **Code** button): `https://github.com/gulshanshane108-dev/RoomMateExpenses./releases/latest`
2. Download **`app-release.apk`** (about 8 MB). A file named `RoomMateExpenses-...zip` or any `Source code (zip)` link is the project source and **cannot be installed**.
3. Tap the downloaded `app-release.apk` and approve the Android install prompt. If your phone blocks it, allow **Install unknown apps** for the file manager you used.

Permanent fix for repeat installs: after the signed release is installed once, use **Profile → Check for updates** (or the in-app **Update available** banner). It downloads the same signed APK, verifies it, and opens the installer — no Downloads folder, no ZIPs, and no signature mismatch. Before that first signed release, remove any older debug build once; debug and release builds use different keys and cannot update each other.

### Required repository secrets
The release build is signed with one permanent keystore so later APKs can be installed as direct updates. Add these secrets under **Settings → Secrets and variables → Actions**:

- `RELEASE_KEYSTORE_B64` — base64 text of the release `.jks` keystore
- `RELEASE_STORE_PASSWORD` — keystore password
- `RELEASE_KEY_ALIAS` — key alias, for example `roommate`
- `RELEASE_KEY_PASSWORD` — key password

Never commit the keystore or passwords to the repository. If this is the first signed release, users must remove any older debug build once; after that, every release using this same keystore updates in place and keeps app data. Always increase `versionCode` for each release.

## Notes
This is an improved feature build, not yet a release-certified production app. Test sign-up, sign-in, account linking, room creation/joining, concurrent expense updates, member removal, split groups (invites, expenses, settlements, recurring bills, receipt uploads), daily services (rates, attendance marks, proration, payments, settlements, default seeding), and database/Storage rules with separate test accounts before distributing it. The app does not include verified phone login, UPI payment verification, or paid Cloud Functions. Keep using the same signing key for updates so app data is not lost.
