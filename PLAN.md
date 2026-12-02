# Finance Tracker — Project Plan

A private, fully offline Android app that automatically captures every spend made via UPI, cards and
wallets, and turns it into bank-wise / category-wise summaries, budgets and insights.

Status: **Phase 3a built — awaiting phone testing** (2026-12-01). Phase 2a built; phone testing pending (needs real message samples). Next: 3b.

---

## 1. Goals & hard constraints

| Constraint | How it is guaranteed |
|---|---|
| **No data leaves the phone** | App manifest does **not** declare the `INTERNET` permission → Android blocks all network I/O. No analytics, no crash reporting, no remote libraries at runtime. |
| **Battery friendly** | Event-driven only. No foreground service, no polling, no wake-locks, no location, no network radio. Works with battery optimisation left **on ("Optimized")**. Target: < 1% battery/day. |
| **Complete capture** | Multiple overlapping sources (SMS, notifications, Gmail previews, statements, manual) + de-duplication + monthly reconciliation. |
| **Data safety** | Encrypted local DB, app lock, encrypted backup/restore, raw messages retained for re-parsing. |
| **Distribution** | Sideloaded APK (no Play Store). |

## 2. User profile (drives parsers & defaults)

- **Phone:** OnePlus 15R (OxygenOS)
- **Banks:** SBI, HDFC, slice (savings account + UPI)
- **Credit:** HDFC Pixel Play credit card (used **only via PayZapp**, not linked to UPI); slice credit line
- **UPI / payment apps:** Google Pay, BHIM, PayZapp, slice
- **Email:** Gmail on the same phone (HDFC sends email + SMS alerts; SBI email unreliable)
- **Money flow:** HDFC is the salary account and is used for all day-to-day spending. After salary, a fixed amount
  (e.g. ₹8,000) is moved to **SBI, which holds only pot money**: term insurance ₹2,000/month (debited mid-month),
  health insurance ₹2,000/month towards ₹20,000/year, cover policy ₹1,000/month towards ₹10,000/year.
  The user defines the pots.
- **Splits:** pays for groups (e.g. movie for 5) and uses **Google Pay's split feature** to collect shares.

## 3. Tech stack

- **Kotlin + Jetpack Compose** (Material 3), single-activity
- **Room** + **SQLCipher** (encrypted DB); key stored in Android Keystore
- **WorkManager** for deferred jobs (constrained to *charging*)
- **BiometricPrompt** for app lock (fallback: device PIN)
- **Charts:** custom Compose Canvas (no third-party chart libs)
- **QR scanning (v3):** offline decoder (ZXing / bundled ML Kit model) — no model downloads
- **Statement import (v4):** CSV/XLS parsing + on-device PDF text extraction (password-protected PDFs supported)
- **Build:** Gradle 8.11 (command line), JDK 21, Android SDK 35; minSdk 30 (Android 11+), targetSdk 35
- **Architecture:** MVVM, repository layer, `capture/` (sources) → `pipeline/` (filter/parse/dedupe/classify) → `data/`

## 4. Data model (core entities)

| Entity | Key fields |
|---|---|
| **Account** | id, name, type (`BANK` / `CREDIT_CARD` / `CREDIT_LINE` / `WALLET` / `UPI_LITE` / `CASH`), institution, last4, statement day, due day, credit limit, opening balance, last known balance (+ timestamp) |
| **Transaction** | id, amount (paise, Long), kind (`SPEND` / `INCOME` / `TRANSFER` / `REFUND` / `LENT` / `BORROWED`; ATM withdrawals and card bill payments are `TRANSFER`s to the Cash / card account), account, counter-account (for transfers), timestamp, payee name, payee VPA, UPI ref, UPI app, category, tags, note, receipt path, status (`CONFIRMED` / `NEEDS_REVIEW`), verified-by-statement flag, linked txn (refund ↔ original) |
| **RawMessage** | id, source (`SMS` / `NOTIFICATION` / `EMAIL_PREVIEW` / `STATEMENT` / `MANUAL` / `QR`), sender / package, body, received at, parse status, parser id + version, linked transaction(s) |
| **Category** | id, name, icon, colour, parent (optional), excluded-from-spend flag |
| **MerchantRule** | match pattern (payee name / VPA), category, learned-from-user flag |
| **Budget** | month, category (null = overall), limit |
| **Recurring** | payee, amount, cadence, next due, source (AutoPay mandate / detected / manual) |
| **Goal** | name, target amount, target date, saved amount |
| **Person / Debt** | name, balance owed (+/-), linked transactions |
| **PendingTag** | from QR scan: payee VPA, amount, category, note, created at — matched to incoming txn |

Amounts are stored as integer paise to avoid floating-point errors.

## 5. Transaction capture

### 5.1 Sources

| # | Source | Mechanism | Battery |
|---|---|---|---|
| 1 | **SMS live** | Manifest `SMS_RECEIVED` receiver (works while app is closed) | ~0 |
| 2 | **SMS inbox sweep** | Query inbox since last cursor — on app open + daily WorkManager job **only while charging**. Also used for first-run history import (6–12 months, preview before save). | ~0 |
| 3 | **Notifications** | `NotificationListenerService`, allow-listed packages only: Google Pay, BHIM, PayZapp, slice, HDFC/SBI apps, Gmail. On (re)connect, reads currently active notifications. | ~0 |
| 4 | **Gmail previews** | Same listener; only Gmail notifications from bank senders (HDFC alerts). No Gmail login, no internet. | ~0 |
| 5 | **Statement import** | User-picked PDF/CSV/XLS file → parse → match → reconcile report | on demand |
| 6 | **Manual / quick-add / QR scan & tag** | Form, Quick Settings tile, home-screen widget, QR scanner | on demand |

### 5.2 Coverage map (for this user)

| Payment | Primary | Backup |
|---|---|---|
| UPI from SBI (GPay / BHIM) | SBI SMS | GPay / BHIM notification, statement |
| UPI from HDFC ≥ ₹100 | HDFC SMS | HDFC email preview, app notification, statement |
| UPI from HDFC < ₹100 (no SMS) | App notification / HDFC email preview | statement |
| HDFC Pixel Play card (via PayZapp) | HDFC card SMS / email | PayZapp notification, card statement |
| slice savings / UPI | slice notification (+ SMS if sent) | slice statement |
| slice credit line | slice notification (+ SMS if sent) | slice statement |
| AutoPay / mandates | Bank SMS | notification |
| ATM withdrawal | Bank SMS → transfer to *Cash* | — |
| Cash spends | Quick-add | — |

### 5.3 Pipeline

```
Source → ① Raw store (immutable) → ② Filter → ③ Parse → ④ De-duplicate → ⑤ Classify
       → confident ? Transactions : Review inbox (user fixes → rule learned)
```

1. **Raw store** — every captured message saved verbatim; enables re-parsing when parsers improve.
2. **Filter** — drop OTPs, promos, *failed/declined*, *collect requests*, *mandate created* (→ creates Recurring, not a spend). *Reversed* → refund.
3. **Parse** — per-sender rule sets (sender IDs like `XX-HDFCBK-S`, `XX-SBIUPI-T` matched on the bank token; notifications matched on package name). Extract amount, direction, account last4, payee, VPA, UPI ref, available balance, timestamp. Generic fallback rule → review inbox. Parser rule sets are versioned.
4. **De-duplicate** — (a) same UPI ref ⇒ merge; (b) same amount + compatible account + within ±10 min ⇒ merge (ask if ambiguous); (c) statement row match ⇒ mark *verified ✓*. Merge keeps best field from each source (bank SMS → account/balance; app notification → clean merchant name).
5. **Classify** — kind (spend / income / own-account transfer / refund / cash withdrawal / CC bill payment / lent / borrowed) and category via MerchantRules; pending QR tags applied here.
6. **Confidence** — amount + account + direction found ⇒ auto-confirm; otherwise *Needs review*.

### 5.4 Onboarding / permissions (one-time guided screen)
1. SMS permission (`RECEIVE_SMS`, `READ_SMS`)
2. Notification access (user picks apps)
3. Android 13+ **"Allow restricted settings"** for sideloaded apps (App info → ⋮)
4. OnePlus-specific steps to keep the listener alive **without** disabling battery optimisation
5. First-run SMS history import with preview
6. Capture health indicator on dashboard (✅ SMS / ✅ Notifications / ⚠️ with one-tap fix)

### 5.5 Monthly reconciliation
Import bank/card statement → "142 matched ✓, 3 missing (→ review), 1 not in statement (check)".

## 6. Features

### Dashboard
- Period switcher: week / month / custom
- Total spent, income, net cash flow, **safe-to-spend today** (remaining budget ÷ days left)
- **Bank / account-wise** summary (totals, counts, last known balance)
- **Category-wise** donut / bars
- Split by UPI app
- Month-over-month change
- Capture health indicator; Review-inbox badge

### Transactions
- List with filters (account, category, app, kind, date, tag), search, edit/delete, bulk re-categorise
- Detail view shows source messages and verification status

### Accounts & money flows
- Bank accounts (SBI, HDFC, slice), credit card (Pixel Play), credit line (slice), Cash wallet, UPI Lite / wallets
- Balances from SMS "Avl Bal"
- Credit cards: billing cycle, current bill, due date; bill payment = transfer, not spend
- Own-account transfers excluded from spend
- Refund ↔ original linking
- Lent / borrowed with per-person balances

### Splits & people (Phase 1.1)
- Split a spend equally or by custom amounts with people. **Only your share counts as spending**; the rest is
  "owed to you".
- Repayments ("got paid back" / "paid back") are neither income nor spending; they settle a person's balance.
- Lent / borrowed money between people.
- People screen: who owes you, who you owe, history, **write off** (unpaid share becomes your spend).
- Person's UPI ID stored so Phase 2 can auto-match Google Pay split repayments ("Rahul paid you ₹300").

### Pots — money reserved for known future payments (Phase 1.1)
- An account can be marked **reserved (pot account)**. SBI is one: all its money belongs to pots.
- Each pot: name, emoji, category, cadence (monthly / yearly / one-time), monthly set-aside, target, due day/date,
  amount already saved.
- A transfer into a pot account is split across pots (pre-filled with each pot's monthly amount).
- A debit from a pot account is linked to a pot and reduces it.
- **Spend timing (user's choice, option A):** a pot-funded payment counts as spending when it is actually debited.
  Month-over-month comparisons exclude pot-funded payments, so an annual premium doesn't look like overspending.
- **Reserved money is never shown as available balance, "you have", or safe-to-spend** (explicit user requirement:
  seeing it would encourage spending). It is shown separately as "Reserved in pots".
- Status per pot: ready / on track / short by ₹X / add ₹X more per month.
- Phase 2 automation: recognise the HDFC → SBI transfer from both banks' SMS and premium debits (insurer name /
  auto-debit mandate) and link them to pots.

### Planning
- Overall + per-category monthly budgets with local alerts at 80% / 100%
- Savings goals
- Recurring & subscriptions (AutoPay mandates, detected repeats, EMIs, rent) with upcoming list
- Bill reminders (card dues, EMIs, rent)
- Net worth (balances + manual investments − loans)

### Insights & alerts
- Top merchants (by spend and frequency), day-of-week / calendar heatmap
- Large-spend alert (threshold set by user)
- **Unknown-debit alert** — debit SMS with no matching app notification (possible fraud)
- Weekly summary notification (generated locally)

### Convenience
- Home-screen widget (today / month / safe-to-spend)
- Quick Settings tile for cash quick-add
- Tags (e.g. `#goa-trip`), notes, receipt photos (stored locally)
- **QR Scan & tag (& pay)** — scan UPI QR offline → pick category/note → hand off to UPI app via `upi://pay` intent; if the UPI app blocks it, user pays normally and the pending tag auto-matches the incoming transaction (payee VPA + amount + time)

### Data & privacy
- Encrypted DB (SQLCipher), biometric/PIN app lock
- Privacy mode (mask amounts)
- Encrypted backup/restore to a user-chosen folder; scheduled automatic backup (while charging)
- CSV / Excel export; tax tags (80C, 80D, HRA)
- Demo-data mode for previews

## 7. Battery policy
- No foreground service, no polling, no wake-locks, no network, no location
- SMS receiver + notification listener are system-driven
- Background jobs only via WorkManager with `requiresCharging`
- Aggregates updated incrementally on insert (dashboard opens instantly)
- Dark theme default (AMOLED)
- Verified in Phase 2 with Android battery stats (`dumpsys batterystats`)

## 8. Phases & deliverables

| Phase | Scope | Preview |
|---|---|---|
| **1 — Core** ✅ | Project setup, encrypted DB & data model, accounts (banks, cards, credit line, cash), categories, manual entry, transactions list, dashboard (account/category/app totals, income, cash flow), app lock, backup/restore, demo data | APK + emulator screenshots |
| **1.1 — Fixes, splits, pots** | Opening-balance-not-set state, overpaid-card display, clearer labels, realistic demo; splits & people (incl. write-off); pots & reserved accounts | APK |
| **2 — Auto-capture** | SMS receiver + inbox sweep + history import, parsers (SBI, HDFC bank, HDFC card, slice), notification listener (GPay, BHIM, PayZapp, slice, Gmail), de-dup, review inbox, balances from SMS, onboarding & health check, battery verification | APK on phone |
| **3 — Planning** | See §11. 3a: salary→next month, category limits, monthly plan, safe-to-spend, new home layout, Plan tab, 3 pot kinds · 3b: recurring, reminders, alerts, month-end review · 3c: QR scan & tag | APK per step |
| **4 — Polish** | Widget, QS tile, insights screens, goals, tags, receipts, statement import & reconciliation, CSV/Excel export, privacy mode, net worth, weekly summary | APK |

## 9. Message samples (anonymised copies live in `ParsersTest.kt`; originals in git-ignored `photos/`)
- [x] HDFC bank SMS: UPI sent (`AD-HDFCBK-T`), UPI credit (`JX-HDFCBK-S`) — no "Avl Bal" in HDFC SMS
- [x] HDFC InstaAlerts emails (Gmail): UPI debit / credit — same UPI ref as the SMS
- [x] HDFC Pixel Play card: SMS (`VM-HDFCBK-S`, has time), email, PayZapp notification — no UPI ref, merged by amount+card+time
- [x] Google Pay "X paid you ₹…" notification (no ref, no account)
- [x] BHIM — uses HDFC; covered by HDFC SMS/email (shown as "UPI (app unknown)" without a BHIM notification)
- [x] slice "₹… withdrawn from Emergency fund" — user: not a transaction, ignored
- [ ] slice UPI payment (notification/SMS) — generic parser → review inbox until then
- [ ] SBI debit SMS (pot premium) — generic parser → review inbox until then
- [ ] (Phase 4) statements: SBI, HDFC, Pixel Play, slice

## 10. Build environment (Fedora dev machine)
- JDK 21 (system has JDK 25 — install 21 alongside for Gradle/AGP compatibility)
- Android SDK command-line tools, platform, build-tools, platform-tools (`adb`)
- ~8–10 GB free disk for SDK + Gradle caches (+ ~5 GB if using the emulator)
- Install on phone via `adb install` (USB debugging) or by copying the APK

## 11. Phase 3 — Planning (agreed 2026-12-01)

Hard rule throughout: money in pot accounts (SBI, slice Savings) is **never** spendable, and pot-funded
spends never use up budgets.

### 11.1 How a month works
- **Salary → next month.** An INCOME txn categorised *Salary* that arrives in the **last 5 days** of a month
  counts as the **next** month's income (salary lands on the last working day). Earlier → same month
  (covers a late salary on the 1st/2nd). Stored per txn as `incomeMonth`; shown as "Counts for: January",
  user-editable.
- **Budget month = calendar month.**
- **Monthly plan:** Income (salary for the month) − pot set-aside − bills/subscriptions = available to spend;
  compared against the sum of category limits → unplanned/savings (red if over-planned).
- **Pot set-aside:** planned = sum of pots' monthly amounts; actual = transfers into SBI + slice since that
  month's salary arrived. Mismatch → "₹X moved but not assigned to a pot" prompt. (Exact transfer amount
  not fixed yet — the app shows actuals so it can be settled.)

### 11.2 Spendable money & safe-to-spend
| Money | Treatment |
|---|---|
| HDFC + cash | spendable |
| SBI, slice Savings | pot accounts — excluded (both marked reserved by the user) |
| Pixel Play, slice Credit | outstanding is subtracted immediately (it must be repaid) |

```
  HDFC + cash
− outstanding on credit cards / credit line
− next month's salary already received (minus pot transfers already made from it)
− bills still due this month
= Safe to spend (₹/day for the rest of the month)
```
Missing inputs (balance not set) → "Set balance to see this", never a guess. Tap → breakdown.

### 11.3 Budgets
- Limit **per category**, set by the user; the monthly limit is their **sum** (no separate overall number).
- Counts my share of splits, minus refunds; excludes transfers, pot-funded spends, excluded categories.
- Spend in categories without a limit shown separately.
- Per category: spent/limit bar, pace warning ("on track to overspend by ₹X").
- Month-end review suggests limit changes from actuals; user accepts/ignores each.

### 11.4 Home screen (top → bottom)
1. Month hero: **Spent** (large) beside **Left to spend**, bar (green / amber ≥80% / red over "₹X over"),
   ₹/day for remaining days, Safe-to-spend line (amber if lower than Left to spend), "Plan ›".
2. Needs attention (only when non-empty): review count, card repayment due, over-limit categories,
   capture permissions off.
3. Category limits (spent/limit bars).
4. Recent transactions.
5. Coming up (next 7 days).
6. Week | Month | Year chips → by account, by payment app.
7. Pots (last).

New bottom tab **Plan**: Home · Transactions · Plan · Money · Settings — monthly plan, category limits,
recurring payments, month-end review.

### 11.5 Pot kinds
| Kind | Example | Fields |
|---|---|---|
| Due every month | Term insurance | monthly amount, debit day |
| Due on a date (yearly / one-time) | Health, cover policy | target, **optional** date, monthly amount |
| Save up to a target (no date) | Emergency, phone | target, optional monthly amount |

Save-up pots show progress + "about N months to go"; "🎯 Reached" when full; never Short/Overdue.
Existing pots migrate unchanged.

### 11.6 Recurring, reminders, alerts (3b)
- Recurring: auto-detected (same payee, ±10% amount, weekly/monthly/yearly gap, ≥2 occurrences) → user
  confirms; manual add; captured payment marks paid & rolls next date; price change flagged.
- Reminders at **10:00** via one inexact alarm for the next reminder only (rescheduled on boot):
  - card: repay full statement amount **the day after statement date**; second reminder 2 days before
    due date only if unpaid;
  - recurring: 1 day before; pots: Short near due date; 1st of month "plan ready"; after salary
    "move ₹P to pots".
- Alerts at capture time: large spend **> ₹2,000**, unrecognised debit, category 80% / 100%, pot-account
  debit not matching a pot. Each toggleable.
- New permission: POST_NOTIFICATIONS.

### 11.7 QR scan & tag (3c)
ZXing (offline, no ML Kit/telemetry) + CameraX; CAMERA permission used only while scanning. Scan →
amount + category → hand off via `upi://pay` → captured payment matched by payee VPA / amount / time,
category applied and learned.
