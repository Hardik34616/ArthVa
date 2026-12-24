# ArthVa local transaction pipeline

## Supabase sign-in

- Enable email confirmation and six-digit email OTPs. Include `{{ .Token }}` in both **Confirm signup** and **Reset password** templates. A link-only email will not work with code entry.
- Supabase Auth receives the email, password and full name over HTTPS during signup. Recovery uses a temporary session. After changing the password the app requests global sign-out before returning to login.
- Each confirmed user ID has an encrypted local profile and Room rows. Financial data and onboarding progress stay on this device. Signing in on a new device starts with empty financial data.
- Existing local users register with the same email, verify it, then enter their original local password once. Import copies transactions to the new namespace and preserves tracking choices. Starting fresh skips import permanently for that account.
- A Keystore-encrypted session file outside Android backup allows offline reopening until token renewal requires connectivity. Logout clears local access and attempts online session revocation.
- For testing, use a real inbox to verify signup, resend, restart after onboarding, logout and reset. The instrumentation argument `liveAuth=true` enables a live invalid-login check without sending email.

## Using it

- Register or log in. The opening balance and monthly estimates come from onboarding. An empty account shows no transactions. If the balance is unknown, the trend can show net movement without inventing a starting balance.
- Open **Profile → Smart tracking**. Enable each source separately. Incoming banking messages require the Android SMS permission. For payment notifications, select only the apps you want, tap **Save and enable**, then allow access in Android Settings. Choose **Turn off** to pause notification tracking independently of SMS. Existing users must opt in to individual apps. On reconnect, only still-active alerts posted since approval and sign-in are eligible. The app checks actual Android access again when you return. Some installers restrict SMS permissions. Both sources are optional.
- Each source belongs to the local profile that explicitly enabled it. Enabling it for another profile moves that source. Logging out suspends capture. While signed in, a selected source can receive alerts in the background even if the UI process is recreated. Android permissions can be revoked in system settings.
- Use **+** to add a personal transaction. Turn off balance adjustment when entering a payment already reflected in your balance. Open a manual row from Home or Activity to edit or delete it. Open a detected transfer to correct its category. For automatic **Contacts** classification, enable the separate Contacts permission. Only a unique local display-name or phone match qualifies. Aliases, ambiguous names and missing phone numbers can prevent a match. No address book is copied.
- Reconcile the displayed balance in **Profile → Financial starting point**. This sets a new baseline. Editing an older record changes history without changing a later reconciled balance. Previously saved manual entries migrate once with no balance adjustment.

## How it works

The manifest receiver accepts protected incoming SMS broadcasts and joins multipart messages. It does not query historical messages. The notification listener checks package approval and device user before accessing notification text, skips grouped summaries, and uses the expanded body when present. The supported bank sender IDs and package names are listed in TransactionParser.kt. Initial UPI support includes Google Pay, PhonePe, Paytm and BHIM. Bank support is limited to recognized formats.

The parser requires a recognized transaction action and valid amount. It filters OTP, promotion, request, failure and pending language, and extracts a reference, counterparty and date when available. Unrecognized dates fall back to the event date. Missing counterparties use a generic label. Debits use negative paise and credits use positive paise. Category rules use the merchant name. Incoming payments and refunds count as income.

Each Room write checks for an exact event replay or a matching reference and signed amount within seven days. Without a shared reference, matching requires a different source, the same date and signed amount, and a two-minute time window. Matching account suffixes and compatible merchant names narrow the candidates. Conflicting account suffixes block fallback matching. In Activity, open any **Review duplicate** row and select the matching payment or **Keep as separate payment**. Unresolved entries are excluded from totals. Conflicting references stay separate. Manual entries are never automatically merged. These are heuristics. Merchant aliases, delayed alerts, or unrelated same-value transactions can cause missed or incorrect matches.

Payment fields are AES-GCM encrypted with a per-profile Android Keystore key before storage. SQLite sees the profile namespace, record IDs, ciphertext and a keyed matching tag. The tag allows looking up repeated amounts within one account without storing readable amounts. This leaks equality within the account. Message bodies, OTPs and unrelated notification text are not saved. App backups exclude transaction storage and routing preferences. There is no cloud recovery if local data or device keys are lost.

Room invalidates the active profile query after commits. The view model publishes its decoded records through StateFlow. Screens collect with lifecycle awareness. Existing local estimates and what-if tools continue to use profile values and recorded activity. No remote AI or direct UPI connection is involved.

## Verification

Run `gradlew.bat assembleDebug testDebugUnitTest assembleDebugAndroidTest lintDebug`. On a test emulator, run the Android tests with Android Studio or install both debug APKs and run `adb shell am instrument -w -e class com.example.arthva.PipelineTest com.example.arthva.test/androidx.test.runner.AndroidJUnitRunner`.

The tests use synthetic payloads and isolated account namespaces. No real SMS, banking notification or device permission change is required. Verify real delivery separately on a supported device with explicit consent before relying on automated capture. The ledger reflects observed alerts, not independently verified bank settlement. A private or missing notification, an unsupported message, an interrupted callback or revoked access may leave a gap.
