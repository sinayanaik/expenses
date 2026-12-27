# Expense Tracker PWA

Paste a bank SMS and the app fills in the amount, date, merchant, payment method
and category. You check the fields and save. Each device keeps its data in
IndexedDB, so the app works offline. Supabase syncs the data, so your phone and
laptop share one ledger.

It is plain HTML, CSS and ES modules with no build step. Dexie and supabase-js
are pinned from jsDelivr, and the service worker caches them.

## Run it locally

```sh
python3 -m http.server 8000      # any static server works
# open http://localhost:8000
```

## What it does

- **Swipe to review.** Paste several SMS and each shows as one line: swipe right to save, left to skip. Without a category,
  a swipe to the right asks for one first. A possible duplicate opens its card and is never saved by a swipe. In the list,
  right changes the category and left deletes. Every step has **Undo**, and **No category** shows what still needs one.
- **Accounts.** Enter once what each account has. Every entry then moves the balance, and you can correct it at any time. A
  debit card or UPI can *take money from* an account, so that its balance stays right.
- **Credit** shows everything you owe on one tab: your cards with their bills and limits, pay later apps, rent and other fixed
  payments, loans, purchases on EMI, and money you borrowed. One figure for what is due now, one for all of it.
  More about [cards](#credit-cards) and [the others](#rent-loans-and-money-you-borrowed).
- **Every total opens its entries.** Tap *Income*, *Refunds*, a category, a budget or a bar on Stats, and the list shows exactly
  the entries behind it, what counts and how it compares with the month before. Back leads to where you were.
- **Cashback, refunds and card bills** are told apart from income. Paying a card bill is not spending: the purchases on the
  card are. Stats shows what you spent after refunds and cashback, and the cashback of each card.
- **Bills and autopay under *Coming up*.** An SMS about a card bill, another bill, a loan instalment or autopay that is still to
  come is not a payment. It is kept apart with its due date and amount, and never counted as spent. When the payment's own SMS is
  saved, the bill is ticked off or shows what is left. Swipe right if you paid it another way, left to remove it, or to skip
  a month of rent.
- **Money from people is not income.** A transfer from a person goes to *From people*. *Salary* is only guessed when the SMS says
  so, or for a NEFT credit from a company. What you teach it is remembered for money in and money out apart.
- **Balances from the bank.** "Avl bal" in an SMS sets the account's balance, and later entries go on from it. Not for credit cards.
- **Refunds find their purchase** by its UPI number, or the same card and shop. The purchase says what came back, and the refund
  gets its category.
- **A shorter list of categories** is offered once: 8 for spending. Entries move along and keep the old name as a tag, with Undo.
- **Improve saved entries** (in Settings) reads the SMS you saved before with today's rules, and lists what would change: names,
  numbers and guessed categories. What you typed or chose yourself stays. Two accounts that are one can be merged.
- **CSV export** for Excel and Google Sheets: a month, a year or everything, with or without the original messages. Columns:
  `Date, Type, Money out, Money in, Merchant, Category, Account, Account type, Tags, Notes, Reference, Added from, Original message`.
  Text that a spreadsheet would run as a formula gets a `'` in front, since anyone can send you an SMS.

### Credit cards

For each card, enter under **Edit** the day its bill is made, when it is due (a day of the month, or so many days after the bill)
and its limit. Cards that share one limit are counted once. After that:

- **Bills come from the bank's SMS.** Without one, tap **Enter bill**. If the app knows what you owed, it works the bill out from
  your entries and marks it *Estimated*. It never makes up an amount.
- **What you owe** is the newest bill, or what you entered since, with every purchase, refund and payment after it.
  As long as the day of a bill is not known, only the bill itself counts, and the app says so.
- **Record payment**, or the bank's SMS about one, lowers the bill and what you owe. A payment that your bank and the card both
  tell of counts once. When you pay only the minimum, the app says that interest runs on the rest.
- **Every bill** is kept: paid on time or late, by month as a chart, and what you spent it on.
- **Not accounted for** is what a bill has and your entries do not. The app compares each bill with the one before, plus purchases,
  less refunds and payments, and shows what is left on the Credit tab, for all cards together and under each card. It is never
  counted as spent. Tap it for every bill of the last 12 months that is off, and a bill for what it may be:
  - a payment that still waits to be saved, an entry you deleted, or one that is on another card or on none,
  - a purchase that no SMS told of: when the bank writes the limit that is left in its SMS, the app sees that it fell by more than
    your entries say, by how much and between which days,
  - interest and fees, when the bill before was paid late or in part,
  - when the bill is *less* than your entries: a purchase that is here twice, a refund, or a payment that was for this card.

  Each of these has a button that puts it right. You can also add what is missing, save it as fees and interest, or **leave it**.
  Then it no longer counts, until the sum changes. Nothing is changed until you tap, and what one tap changes has **Undo**.
  When the difference is exactly the purchases or payments of a bill's last days, the app takes them to be in the next bill.
- **The first bill** has nothing before it. Tap it and choose **Enter the bill before** to compare it too.

The app does not work out interest or reward points, and it does not read statements. What a missing purchase was, only you or the
statement can say. The web app shows what is due when you open it; the Android app also
[reminds you](#reminders).

### Rent, loans and money you borrowed

Tap **+ Add what you owe** on the **Credit** tab, or **Add to Credit…** on an entry that is saved. You name each one yourself; the
app never makes one up.

| What | Counts in *You owe in all* |
|---|---|
| **Fixed payment:** rent, school fees, insurance. Every 1, 2, 3, 4, 6 or 12 months | Always at least one: when this month's is paid, the next one counts. A missed month stays, so two can count |
| **Loan or EMI** | All instalments that are left. Without their number, the next one, or the unpaid months |
| **Pay later app:** LazyPay, Simpl, Amazon Pay Later | As a credit card |
| **Card purchase on EMI** | The instalments that are not in a bill yet. Those in a bill are part of that bill |
| **Money you borrowed** | What you have not paid back |
| **Money you lent** | Never. It has a total of its own, *Others owe you* |

- **Due now** and *Coming up* have rent, instalments and what you borrowed from 10 days before the due date, or from when the bank's
  SMS told of it.
- **Paid** is worked out from your entries. The payment's SMS ticks off the oldest unpaid month when the name fits what you entered
  under *Paid to*, or when the amount fits and it comes within a week of the due date.
- **No SMS?** Swipe right under *Coming up*, or tap **Record payment** for another amount or a part. That saves an entry.
- **Part of** on an entry says what it was for. For rent and loans the app then also knows the name for the next month. Money to or
  from a friend is never guessed: it counts when you say so there.
- **One month is different?** Tap it to change its amount or day, to skip it, or to say that it is paid without an entry. A new
  amount under **Edit** counts from the next unpaid month on.
- **Spending stays right.** Rent and instalments are spent when you pay them. Borrowing, lending and paying back are neither spent
  nor received. A purchase on EMI is spent once, on the day you bought it. Its price comes off what you owe on the card, and each
  bill then has one instalment. Until then it takes up the limit.

Interest, the cost of paying a loan off early and reminders to ask for money that you lent are not included.

The app runs **local-only** until you connect it to Supabase in **Settings → Connect sync**.
Parsing, saving, the List and Stats screens and export all work without an account.

Parser tests: open `http://localhost:8000/tests/parser.html`, or run
`node tests/run.mjs`.

## Set up sync (Supabase)

1. Create a Supabase project. Mumbai is the closest region to Delhi.
2. Open **SQL Editor**, paste [`supabase/schema.sql`](supabase/schema.sql) and run it once.
3. In **Authentication → Email Templates → Magic Link**, put `{{ .Token }}` in the
   body so the email carries a 6-digit code. A code avoids a magic link opening
   in the browser instead of the installed app.
4. Deploy the app. On each device, open **Settings → Connect sync** and paste the
   **Project URL** and the **anon / publishable key** from Supabase → Project Settings → API.
   The app checks them against your project before saving, and refuses a
   `service_role` / secret key.
5. Sign in with your email on each device.
6. After you have created your account, turn off **Allow new users to sign up**
   in Supabase Auth settings.

**Already have a project?** After an update of the app, run [`supabase/update.sql`](supabase/update.sql) once more in the SQL Editor,
also if you ran it or `accounts.sql` before. It only adds the columns and tables that are missing, and changes nothing else.
Until then everything your project knows keeps syncing, the rest stays on each device, and both apps say what that is.

You can check Row Level Security by signing in with a second email: its list should be empty.

**Where the keys live:** the URL and key are kept only in that browser's
`localStorage` on that device. They are not in the repo, the app's files,
IndexedDB, the JSON/CSV export or the sync. To change them, sign out, then use
**Change** in the *Sync connection* card. **Remove from this device** deletes
them; if you were signed in, it also signs out and clears that device's copy
of your data. The anon key is still a public key that the browser sends with
every request, so anyone using that device's browser could read it. Row Level
Security is what protects your data.

## Deploy

**GitHub Pages:** in **Settings → Pages**, set *Source* to **GitHub Actions** (once).
After that, every push to `main` runs [`.github/workflows/static.yml`](.github/workflows/static.yml):
it runs the parser tests, then publishes only the app files (not `tests/`, `supabase/`
or this README) to `https://<you>.github.io/<repo>/`. You can also start it by hand from
the **Actions** tab. Pull requests run the tests but do not deploy.

Netlify or Cloudflare Pages also work if you drag the folder in (bump `VERSION` in
`sw.js` yourself there). A PWA needs HTTPS to install, and all three hosts provide it.

- **Android:** open the site in Chrome → *Install app* (the Add screen also offers an
  *Install app* button). The installed app then shows up in the share sheet: in
  Messages, long-press an SMS → Share → *Expenses*, and it opens as a draft ready
  to save. If the app is already open, the share is added to the screen without
  reloading it, so unsaved drafts stay. Sharing works offline too, because the
  service worker serves the app shell.
- **iPhone:** Safari → Share → *Add to Home Screen*. iOS has no web share target,
  so you copy the SMS and tap *Paste from clipboard*.

**Updates:** the service worker serves the app shell from its cache, and a new
`VERSION` is what makes phones fetch the new files. The Pages workflow sets it to
the commit hash on every deploy, so installed apps update by themselves the next
time they open. The `'v1'` in the repo is only a placeholder.

## Android app

The app in [`android/`](android) is a native Android app that sees bank SMS as they arrive and asks you to check them.
It does everything the web app does, and more. Use it alone, or let both share one list of entries.

- **When a payment SMS arrives**, a banner drops down a few seconds later, after the Messages app's own. If the category
  is known, tap **Save**. If the shop is new, tap one of your two most-used categories, or **Choose…**. It remembers your
  choice for next time, and saves a new card too.
- **Tap the banner** to check or change everything first: amount, date, merchant, category, payment method, tags, notes.
- **Missed one?** It waits under **To review** in the app. Swipe right to save it, left to skip it, and tap **Undo** if that
  was a mistake. Without a category, a swipe to the right asks for one first. A payment that looks like one you already have is never saved
  in one move.
- **Scan old SMS** finds payments in the SMS already on your phone: the last 7, 30 or 90 days, or from a date. **Check
  payments** then lists them, to swipe one by one, or with ticks to save or skip many at once. Ticked already are those it is sure about: a known
  category, and nothing that looks like another payment. **Left out** shows the messages that name an amount but did not
  look like a payment. Tap one to add it, as a payment or as a bill to pay later.
- **No SMS? Share the receipt.** Banks no longer have to send one for payments up to ₹500. In PhonePe or Google Pay, open the payment, then
  **Share → Expenses**. A screenshot of the payment works too. The phone reads the image and opens the card with the amount, date, shop, card, UPI number and your
  message as a note. Several images at once go to **To review**.
  - The receipt shows only the end of your card or account number. It is filled in when one of yours, and only one, ends like that.
  - When the bank does write about the same payment, its number gives it away and it is not added twice.
  - When something is hard to read, above all the amount, the card says so. Failed and pending payments are not added.
- **Bills and autopay** are listed under **Coming up**, without a banner, as in the web app. Of card bills, rent and
  loans it also [reminds you](#reminders).
- **Credit** shows what is due and what you owe: every bill of each [credit card](#credit-cards), and
  [rent, loans and the others](#rent-loans-and-money-you-borrowed), as in the web app.
- **The same payment is not added twice:**
  - Scanning again leaves out what you saved, skipped or have waiting. A switch brings back what you skipped or deleted.
  - When the bank and the UPI app both write about one payment, the UPI reference number gives it away and it is asked
    about once. A refund with the same number is kept.
  - Without a number it cannot be sure, for example with two equal metro fares, or an entry you made by hand. It then
    says what the payment looks like and leaves it unticked: you decide.
- **Entries** shows every month by day, with what you spent and received. Filter by debit or credit, category and payment
  method, or search all months for a shop, note, tag or amount. Tap an entry to change it, swipe right to choose another
  category, left to delete it. **No category** shows what still needs one.
- **Accounts** shows what you have, what you owe and what came in and went out of each account, as in the web app.
- **Stats** shows a month or a year: spent and received against the time before, a chart of the months, and spend by
  category, payment method, merchant and tag. Tap a bar to see its entries. It also tells income, refunds and cashback apart. **Every month** lists payments that keep coming
  back, such as rent and subscriptions, and when the next one is due.
- **Budgets** for a month, in all or per category. Home and Stats show what is left. When a payment you save brings you to
  80% or over, the banner says so.
- **Settings**, the gear at the top of the first screen, has the lists of payment methods, categories and learned rules, the export, the sync, and a page to test what
  the app reads from an SMS.
- **Other ways in:** *Paste SMS*, *+ Add manually*, or Messages → long-press an SMS → Share → *Expenses*.
- **Private:** the text of an SMS that is not a payment is never stored, and skipping a payment erases its text. Receipts are read
  on the phone and the images are not kept. The reader is Google's ML Kit. The part of it that sends Google statistics about its
  use is left out of the app.

### Reminders

Three days before a card bill, rent, an instalment or money you borrowed is due and on the day itself, at 9:00 am and 7:00 pm, an
alert says what is to be paid. After the due date it comes on every day until it is paid. The bell on the **Credit** tab changes
this, for all of them or for one:

- how many days before (0 to 10, as many as you like) and up to four times a day,
- whether it goes on after the due date, for up to 45 days,
- whether it also tells you when the SMS of a new card bill comes. This is off at first.

**Paid** on the alert saves the payment, and **In 3 hours** brings it back later. A bill that is paid is not announced, and its
alert goes away. The bank's SMS about the payment is enough for that.

**If they come late or not at all,** open *App info → Battery* and allow background use. Xiaomi, Oppo, Vivo and Realme phones also
have an *Autostart* switch: turn it on. **Show a sample** on the same page shows what an alert looks like. What was missed while
the phone was off comes when it is on again.

### Sync it with the web app

[Set up Supabase](#set-up-sync-supabase) once. Then open **Settings → Sync with your other devices** on the phone, enter the
same project URL and public key as in the web app, and sign in with the same email.

- What is on the phone and what is in your account are brought together. The same SMS, card or category is not added twice.
  Where both have the same entry, the one in your account stays as it is.
- After that it syncs after each change and when you open the app, also after a time without a connection.
- Signing out clears the phone. What was synced stays in your account.
- Budgets, the times of reminders and payments that wait under **To review** stay on the phone.

### Back up

Without sync, entries are only on the phone, and uninstalling the app deletes them. **Settings → Back up** writes them to a
file, with the times of your reminders, and **Restore** reads it again. It never deletes anything and adds nothing twice. The web app's **Export JSON** makes
the same kind of file, so each app can read the other's. **Export CSV** makes a file for a spreadsheet: a month, a year or
everything, with or without the original messages.

### Download

GitHub compiles the app on every commit ([`android.yml`](.github/workflows/android.yml)). Nothing is published unless
the tests pass, including one that sends real SMS to an emulated phone.

| Where | Which version |
|---|---|
| **[Download `expenses.apk`](https://github.com/sinayanaik/expenses/releases/latest/download/expenses.apk)** | The newest version on `main`. This link never changes. |
| The comment on a pull request | The newest commit of that pull request |
| [Releases](../../releases) → *Preview: branch* | The newest commit of that branch, until it is merged |

### Install

1. Open the link on your phone and open the downloaded file. Allow your browser to install apps if Android asks.
2. Open the app, tap **Allow notifications**, then **Allow SMS**.
3. Android locks SMS access for apps from outside the Play Store. When it says *App was denied access to SMS*:
   1. Tap **Close** (or **OK**), then **Open App info** in the app.
   2. Tap **⋮** at the top right, then **Allow restricted settings**. The page must be titled *App info*: from
      *App permissions*, go back one page. The option only appears after Android has refused once.
   3. Go back to the app and tap **Allow SMS** again.

   If the option is missing (Android's *Advanced Protection* hides it), a computer with
   [adb](https://developer.android.com/tools/releases/platform-tools) can unlock it:

   ```sh
   adb shell appops set io.github.sinayanaik.expenses.trial ACCESS_RESTRICTED_SETTINGS allow
   adb shell pm grant io.github.sinayanaik.expenses.trial android.permission.RECEIVE_SMS
   adb shell pm grant io.github.sinayanaik.expenses.trial android.permission.READ_SMS
   ```
4. If Play Protect blocks the install (it can do this in India for apps that read SMS), install from a computer instead:
   `adb install expenses.apk`.

### Updates

Download the newest version and open it: it installs over the old one, and your entries and SMS access stay. Versions up to
0.1.16 had a different key each time, so uninstall those first.

Android installs an update only when it is signed with the same key as the app it replaces. That key is in this public
repository ([`trial-key.p12`](android/app/trial-key.p12)), so nothing has to be set up. The price: anyone could sign a fake
update with it. **Install the app only from this repository.**

### Your own private key (optional)

With a key only you have, nobody else can make an update your phone accepts, and you can register the app with Google. To
Android that is another app, without `.trial` at the end of its hidden name: it starts empty and needs SMS access again.

1. Make the key. On a computer with Java, run `bash android/make-key.sh`. On a phone, open
   [Google Cloud Shell](https://shell.cloud.google.com) in the browser and run:

   ```sh
   curl -sSLO https://raw.githubusercontent.com/sinayanaik/expenses/main/android/make-key.sh && bash make-key.sh
   ```
2. It names two files. Add the text of each as a secret with the name of the file, without `.txt`, under
   [**Settings → Secrets and variables → Actions**](https://github.com/sinayanaik/expenses/settings/secrets/actions).
   With the [GitHub CLI](https://cli.github.com) there is nothing to copy: `gh auth login`, then for both names
   `gh secret set ANDROID_KEYSTORE_BASE64 -R sinayanaik/expenses < expenses-key/ANDROID_KEYSTORE_BASE64.txt`.
3. Keep a private copy of the folder it made. If the key is lost, the app can never be updated again.

Pull requests from other people's forks are tested, but never get your private key and never publish anything.

### Register with Google (later)

Google is making Android refuse apps whose developer it does not know, country by country from January 2027. A free
[limited distribution account](https://developer.android.com/developer-verification/guides/limited-distribution)
covers up to 50 of your own devices and needs no government ID. Set your own private key first.

1. Sign up at the [Android Developer Console](https://developer.android.com/developer-verification/guides/android-developer-console)
   with a Google account that has 2-Step Verification, and choose *limited distribution*.
2. Register the package name `io.github.sinayanaik.expenses` with your key's SHA-256 fingerprint. `make-key.sh` prints
   it, and every release shows it.
3. If the console asks for proof, copy the text it gives you. In this repository, open **Actions → Android app → Run
   workflow**, paste it and run. Unzip the `ownership-proof` file from that run and upload the APK to the console.
4. Authorise your phone with the QR code or link from the console.

Without registration you can still install with `adb`, or turn on Android's *advanced flow* once, which takes 24 hours.

### Build it yourself

```sh
cd android
./gradlew :core:test :app:testTrialUnitTest :app:assembleTrial     # needs Java 21 and the Android SDK
```

`android/core` holds the parser, a port of `js/parser` that must give the same answers: the row ids depend on them. The
rules for accounts, cards, commitments, totals, reminders, tidying up and the CSV are ported from `js/accounts.js`, `js/cards.js`,
`js/gaps.js`, `js/commitments.js`, `js/filter.js`, `js/stats.js`, `js/reminders.js`, `js/tidy.js` and `js/csv.js` in the same way. After changing any of them, run `node tests/export-golden.mjs`, which writes the web app's answers for the
Android tests to compare against. `android/app` holds the screens and the database, with the same tables as the web app.
The tests sync it with a pretend server in memory (`FakeSupabase.kt`), which refuses what `supabase/schema.sql` refuses.
`android/phone_test.py` sends real SMS to an emulator and taps through the app.

## How it works

```
index.html, css/app.css      app shell + bottom tabs (Add, List, Credit, Accounts, Stats), Settings at the top
manifest.webmanifest         install + Android share target (opens ./?text=…)
sw.js                        offline cache
js/app.js                    boot, tab routing, share / Ctrl+V paste handling
js/supabase.js               sync connection (kept in this device's localStorage) + email-code login
js/db.js                     IndexedDB tables (Dexie), saveRow, stableId
js/seed.js                   starter categories + first card; re-keys signed-out rows on first sign-in
js/sync.js                   push dirty rows, then pull rows newer than the last pull
js/parser/parse.js           SMS text -> fields
js/parser/resolve.js         fields -> payment method, category, fingerprint
js/parser/brands.js          one name for each known shop, however the bank writes it
js/parser/first.js           how the first version read an SMS. The ids of saved entries depend on it, so it never changes
js/accounts.js               spent, income, refund, cashback or card bill; balances and bill days (pure functions)
js/cards.js                  card bills, what is paid of them, and what you owe on each card and in all (pure functions)
js/gaps.js                   what a card bill has and the entries do not, and what it may be (pure functions)
js/commitments.js            rent, loans, purchases on EMI, money borrowed or lent: which months are paid and what counts (pure functions)
js/reminders.js              bills and autopay: reading them, and which are still to be paid (pure functions)
js/filter.js, js/stats.js    which entries a total is made of, and the totals (pure functions)
js/tidy.js                   the shorter list of categories, merging accounts, reading saved SMS again (pure functions)
js/csv.js                    the spreadsheet export (pure function)
js/history.js                most-used categories and tags, last entry per merchant (pure functions)
js/ui/                       add.js, list.js, cards.js, gaps.js, commitments.js, accounts.js, reminders.js, tidy.js, stats.js, nav.js, settings.js, dom.js, pickers.js, swipe.js, install.js
tests/fixtures.js            SMS samples + expected fields
tests/*-cases.js, *-check.js samples and checks for the other rules
tests/parser.html, run.mjs   test runners (browser / Node)
tests/export-golden.mjs      writes the web parser's answers for the Android tests
android/                     the native Android app
supabase/schema.sql          tables, triggers, RLS, report view
supabase/update.sql          brings an older project up to date; safe to run again
```

- **Parsing:** `parseSms()` reads the amount, debit or credit, date, bank, the card or
  account's last 4 digits, UPI, merchant and reference number. OTPs and requests
  show a warning card instead of a draft, and bills and autopay a reminder.
- **Matching:** each saved payment method is scored against the SMS
  (last 4 = 4, keyword = 3, bank = 2, type = 1). A score of 4 or more is a match.
  An unknown card shows a one-tap *New: … · Save* chip.
- **Categories:** your learned rule for that merchant comes first, then the built-in
  keyword map (ZEPTO → Groceries), then a guess for credits: a person, a company or a lender. Cashback, refunds and
  card bill payments are recognised before all of these. When you save
  an entry, its merchant's category is remembered for the next SMS.
- **Picking a category:** tap the Category field to open a search sheet. Your most-used
  categories come first, typing filters the list, and *+ Add "name"* creates a new
  category on the spot.
- **Payment method on the card:** the dropdown has *+ New* and *Edit* buttons (the same
  form as in Settings), and an *Other… (type a name)* option for a method that is not
  in the list. A name you type is saved as a new method when you save the entry.
- **Tags:** type a tag and press Enter or comma, or tap one of your most-used tags.
  Earlier tags autocomplete.
- **Last time:** when the merchant was saved before, a strip under it shows that
  entry's category, payment method and tags with an *Apply* button. Nothing is
  filled until you tap it.
- **Duplicates:** the fingerprint is `date | amount | last4 | ref or merchant`. Pasting
  the same SMS again shows *Possible duplicate*, with Skip or Save anyway.
- **Sync rules:** ids are made on the device (`crypto.randomUUID()`). Nothing is
  hard-deleted; a delete sets `deleted_at`. The server stamps `updated_at`, and each
  device pulls rows newer than its last pull. Sync is last-write-wins per row.
  Starter rows and learned rules use `stableId()`, so two devices create the
  same row instead of duplicates. A starter row nobody has edited is pushed
  "insert if missing", so it never overwrites an edit made on another device.

## When an SMS parses wrong

Bank SMS formats change and differ by bank. When one parses wrong:

1. Add it to `tests/fixtures.js` with the fields you expected.
2. Fix the regex in `js/parser/parse.js` (or the keyword map in `js/parser/resolve.js`).
3. Rerun `tests/parser.html` or `node tests/run.mjs`.
4. Make the same change in `android/core` (`Parser.kt` or `Resolver.kt`), then run `node tests/export-golden.mjs`.

**Settings → Parser tester** shows what the parser reads from any SMS you paste.

## Limits

- The web app cannot read your SMS. Paste and share are as close as the web gets; the [Android app](#android-app) can.
- Sync is last-write-wins per row. That is fine for one person on two devices.
  If two people edit the same row at the same moment, one edit is lost.
- Supabase pauses free projects after a week of low activity. Daily use keeps
  yours awake, and you can resume a paused project from the dashboard with its
  data intact.
- Signing out deletes the data stored on that device, which suits shared
  laptops. The data stays in your account.
