# Safe Keeping

A document vault for one family: ID, payslips, bank and savings statements, P60s, insurance, car papers and the
children's documents, kept **encrypted on the phone**, with their dates watched and a mortgage pack kept ready.
It's built like the family's other apps (the car-care app, Forever Home): a live Claude artifact page wrapped in a small Android app.

This repository holds code only. **No document, figure or name from the vault is ever stored here or in Claude.**

## What's in it

| Screen | What it does |
|---|---|
| Home | Mortgage pack ring, jobs due now, the next things to expire, documents added lately |
| Add | Photograph a paper document (page by page), pick PDFs or pictures, or share them in from a banking, payroll or email app |
| Filing | Claude reads the pages (on your own Claude plan, no API key) and fills in the kind, dates, pay or account details, and anything a mortgage underwriter commonly asks about. You check it before it's saved. Or fill it in yourself |
| Documents | Search, eight shelves (ID & address, Work & pay, Banks & savings, Home & insurance, Car, Family, Visa & settlement, Other), whose it is, every page, notes, share, open in another app, save a copy, edit, delete. Choose several to send or save together |
| Mortgage pack | What most UK lenders and brokers ask for (photo ID, proof of address, 3 months of payslips per job, the latest P60, 3 months of statements for the account pay goes into, proof of deposit), checked against what's on file and how recent it is, for one or both of you. Gaps in statements are named by date. "Before a lender sees it" gathers buy now pay later, gambling, missed payments and tax-code problems (emergency codes, BR on the main job, two jobs both using the allowance). Income on file per job. Send the whole pack with a covering list |
| Visa | For each application (Skilled Worker switch, indefinite leave to remain, British citizenship): **a decision** worked through as a caseworker does, with validity first (fail: rejected as invalid), then suitability (Part Suitability), then eligibility (fail: refused), then evidence (missing: a caseworker would ask for it). The outcome is **Grant expected**, **Refusal expected** (naming the rule), **Invalid**, **Too early** or **Can't decide yet**. **A caseworker review** has Claude read the bundle's documents as a senior UKVI caseworker would: right document, in date, legible, in English or translated, consistent with each other. It can only make the decision stricter. **The application bundle** puts every document the application needs in upload order, each marked ready, missing, out of date or needing a certified translation. It saves to Downloads › Safe Keeping › (application and date) with numbered, descriptive file names and a contents list. Every check shows the rule as written and links to its source (GOV.UK, the Immigration Rules including HC 791, the Skilled Worker caseworker guidance). A trips-abroad log counts whole days away: the most in any 12 months (ILR, 180), the last 12 months (citizenship, 90) and 5 years (citizenship, 450). Key dates become reminders that keep coming back |
| Dates | Jobs due now and coming up, every expiry date, your own jobs, reminder time |
| Settings | Names, the lock, encrypted backups and restore, delete everything, updates, connection, background log |

**Reminders keep coming back** every evening until each job is done. The app makes its own: the next payslip from
each job (weekly ones once a month), the next statement for each current account, renewals before ID, insurance and
MOT expire, the P60 each June, a backup every 30 days, and from 6 weeks before you plan to apply, anything the pack
still lacks. Jobs about documents tick themselves off when the document arrives.

## Where the documents are

- **On the phone, encrypted.** Each file and the index are sealed with AES-256-GCM under a random data key. That key is
  sealed by a key in Android's key store, which can't be copied off the phone (`Vault.java`, `Crypt.java`).
- **The lock** is the phone's own screen lock (fingerprint, face or PIN), asked for on opening and after you've been
  away (straight away, 1 minute or 5 minutes). Screenshots are blocked and the app shows blank in recent apps.
  While locked, the page gets nothing from the vault.
- **Claude** sees a document only when you ask it to read one: pictures of up to 6 pages go to Claude for that reading.
  Its answer is kept on the phone, with long numbers (accounts, cards, sort codes, NI, passport, licence) cut to the last 4.
- **Sharing and opening** make a plain copy in the app's private cache for the app you pick; copies are cleared within the hour.
- **Saving copies** puts plain copies in Downloads › Safe Keeping, for websites that ask you to pick files (the UKVI forms, a broker's upload). A reminder keeps coming back until you delete them, which the app can do in one tap.
- **Backups** are one `.skbak` file, sealed with a key made from your password (PBKDF2-HMAC-SHA256, 600,000 rounds).
  Keep it anywhere (Google Drive works). Without the password nobody can open it. A restore adds what's missing and
  replaces nothing. **If the app is uninstalled, the key goes with it: the backup is the only way back.**
- **Forever Home and Golden Nest** can read a short summary (pack readiness, what's missing, next expiries, jobs due),
  never a document, through `LinkProvider` (`app.safekeeping.link`), which checks each caller's package and signing key.

## The bridge

The page reaches the phone through `window.SafeApp`, which answers only Safe Keeping's own page (its artifact on
claude.ai or the offline copy; `PageRules`), and vault calls only while unlocked. Messages to the page wait in a
queue it collects with `SafeApp.poll()`: `incoming`, `pages`, `locked`, `unlocked`, `backup`, `restorePicked`,
`restore`, `update`, `nav`, `back`, `resume`.

## How updates reach the phone

1. **Screen changes**: republish `web/app.html` to the artifact (as `index.html` and `app.html`), with `web/lib/` beside it as `lib/` (pdf.js 6.4.299 legacy build, Apache 2.0, which takes a PDF's own text off its pages so Claude can read long documents). The app shows them the next time it opens.
2. **App changes**: the app reads `updates/latest.json` here about every 12 hours (at most every 3 hours when opened),
   downloads a newer APK, checks its SHA-256 and that it's signed with the same key, and installs it. It never installs
   while you're using it. On Android 12+, after the first update, later ones install without a tap.

## Building and releasing

```
sudo apt install aapt apksigner zipalign android-sdk-platform-23 dalvik-exchange openjdk-17-jdk-headless
# 1. raise android:versionCode and android:versionName in android/AndroidManifest.xml
KEYSTORE=safekeeping.jks KS_PASS=... tools/release.sh "What changed"
git add -A && git commit -m "Safe Keeping 1.0.1" && git push
```

The signing key is **not** in this repository. Every update must be signed with the same key, or phones will refuse it.

Tests:
```
node tests/logic.test.js           # pack, jobs, dates, privacy scrubbing, lender checks, visa rules, trips, decisions, bundles, reading in parts, details shared from documents, identity reuse, links and second checks from the other apps (218)
python3 tests/make_fixtures.py     # (once) a made-up 200-page statement PDF and a 30-page scan for the next check
python3 tests/ui_check.py          # every screen with a pretend phone and Claude (4 pictures a call); 200-page and scanned reads; hostile text never runs; documents sealed by Golden Nest collected with its check
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar; mkdir -p out/stubs out/c && javac -source 8 -target 8 -bootclasspath $AJ -d out/stubs $(find android/stubs -name '*.java') && javac -source 8 -target 8 -bootclasspath $AJ -cp out/stubs:android/test/lib/org-json.jar -d out/c $(find android/src -name '*.java') android/test/*.java
for t in CryptTest UpdateTest PageRulesTest; do java -cp out/c:android/test/lib/org-json.jar:$AJ app.safekeeping.$t; done
```

The visa rules were checked against their sources on 12 December 2026 (`L.VISA_CHECKED` and `L.RULE_SRC` in `web/app.html`). When the rules change, update the checks and that date.

Safe Keeping lists what lenders usually ask for; it isn't financial advice, and a broker or lender has the last word.
