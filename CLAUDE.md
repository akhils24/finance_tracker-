# FinTrack — working notes for Claude

Private, fully offline Android spend tracker (UPI, cards, cash) for one user. **Read this first; open only the
files it points to.** Full design and phase plans: [PLAN.md](PLAN.md) (§11 = Phase 3). Keep this file current:
update it at the end of every build step (status, file map, new rules).

## Status (update every step)
- Done & committed: Phase 1 (core), Phase 1.1 (splits, people, pots).
- Built, **uncommitted**, not yet phone-tested: Phase 2a (auto-capture). Awaits real slice/SBI message samples.
- Built, **uncommitted**, not yet phone-tested: **Phase 3a** (PLAN.md §11) — salary→next month, category
  limits, monthly plan, safe-to-spend, new home layout + Plan tab, save-up pots / optional due dates.
- Next: **3b** (recurring, card/bill reminders at 10:00, alerts > ₹2,000, month-end review), then 3c (QR).
  3b plugs bills into `Planning.monthPlan(billsPaise)` / `safeToSpend(billsDuePaise)` (currently 0).
- App version: `0.4.0` / versionCode 4 (`app/build.gradle.kts`) + version text in `SettingsScreen`. Bump for every APK.
- DB version: **4** (`data/db/AppDatabase.kt`).

## Hard rules (never break)
1. **No internet.** Manifest removes `INTERNET` + `ACCESS_NETWORK_STATE` (`tools:node="remove"`). Never add a
   library that needs network/telemetry (no WorkManager — pulls ACCESS_NETWORK_STATE; no ML Kit). Verify after
   every build with aapt2 (below).
2. **Pot money is never spendable.** Accounts with `isReserved` (SBI, slice Savings) and pot balances never count
   in "you have", safe-to-spend, or "left to spend". Pot-funded spends don't use budgets.
3. **Battery:** event-driven only. No polling, no foreground service, no exact alarms. Periodic work = one
   JobScheduler job with `setRequiresCharging(true)`. Reminders = one inexact alarm for the next reminder only.
4. **Privacy:** never commit `html-app/`, `photos/` (real bank screenshots), `keystore.properties`, `*.jks`,
   `local.properties`. Test fixtures use anonymised names/digits/refs. Never put the user's details in code.
5. **Plan before build:** get explicit approval for a plan before coding. Commit only when the user asks.
6. Money is `Long` **paise** everywhere. Format with `util/Money.kt`.

## User's money setup (drives defaults & logic)
- HDFC = salary account, used for everything (+ BHIM on HDFC). Spendable: **HDFC + cash** only.
- After salary, a fixed amount goes to **SBI** and **slice Savings** = pot accounts (reserved; user created pots).
  Pots: term insurance ₹2k/month (debited mid-month), health ₹2k/month → ₹20k/yr, cover ₹1k/month → ₹10k/yr.
- Credit: **HDFC Pixel Play** card (used only via PayZapp, not UPI) and **slice Credit** line. Card spend reduces
  spendable immediately. User repays the **full statement amount the day after the statement date**.
- Salary arrives on the last working day of the month → counts as **next month's** income (last-5-days rule).
- UPI apps: Google Pay (uses split feature; only user's share counts), BHIM, PayZapp, slice.
- Phone: OnePlus 15R. Play Protect blocks file-installs of this app (SMS permission) → install with `adb`.
- Prefs: large-spend alert ₹2,000; reminders at 10:00; budget month = calendar month; limits per category.

## Build / test / install
```sh
. ~/Projects/.toolchains/env.sh                      # JDK 21, Android SDK, Gradle (all under ~/Projects/.toolchains)
cd ~/Projects/personal/finance_tracker
./gradlew testReleaseUnitTest assembleRelease         # unit tests + signed APK
# APK: app/build/outputs/apk/release/app-release.apk
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump permissions app/build/outputs/apk/release/app-release.apk  # no INTERNET!
adb install -r app/build/outputs/apk/release/app-release.apk   # keeps data (same signing key)
```
No emulator. Signing: `keystore.properties` → `~/Projects/.toolchains/keys/fintrack-release.jks`.
Stack: Kotlin 2.1, AGP 8.7.3, Compose (BOM 2024.12.01, Material 3), Room 2.6.1 + KSP, SQLCipher, kotlinx
serialization, navigation-compose, biometric. min 30 / target 35, arm64 only, R8 off.

## Code map (`app/src/main/java/com/personal/fintrack/`)
| File | What's there |
|---|---|
| `FinanceApp.kt` | `AppContainer` (settings, db, repo, backup, capture, smsSweeper); `Context.container`; schedules sweep job |
| `data/model/Entities.kt` | Enums (AccountType, TxnKind, PotCadence, TxnStatus, TxnSource, PayApp…) + Room entities: Account, Category, Txn, Person, SplitShare, Pot, PotAllocation, RawMessage, MerchantRule; query rows TxnRow, AccountWithBalance, PotWithBalance, PersonWithBalance |
| `data/db/Daos.kt` | All DAOs. Balances computed in SQL constants `ACCOUNTS_WITH_BALANCE`, `POTS_WITH_BALANCE`, `PEOPLE_WITH_BALANCE`; `TXN_ROW_SELECT` (split/person/pot subqueries) |
| `data/db/AppDatabase.kt` | Room DB (version, entities, autoMigrations, `Migration1To2` spec), `DbKeyManager` (Keystore-wrapped SQLCipher key) |
| `data/Repository.kt` | Everything UI calls: flows (accounts, rows, pots, people, review), `saveTxn` (learns rules/last4), `confirmTxn`, `deleteTxn`, pots/people CRUD, demo data, `clearAllData` |
| `data/Defaults.kt` | First-run accounts & categories |
| `data/DemoData.kt` | Reversible demo data |
| `data/BackupManager.kt` | Encrypted backup file (PBKDF2 + AES-GCM). **Add new tables to its payload.** |
| `data/AppSettings.kt` | SharedPreferences settings as StateFlows (app lock, theme). Add new settings here |
| `domain/Summaries.kt` | `spendDelta` (my share, refunds negative, CONFIRMED only, excluded categories), `DashboardData`, `Summaries.build` |
| `domain/PotStatus.kt` | Pot next due date + state (Ready/OnTrack/Behind/Short/Overdue; Saving/Reached for no-date pots); `hasNoDueDate` |
| `domain/Planning.kt` | Salary→next-month rule (`autoIncomeMonth`, `incomeMonth`), `monthPlan` (income − pots − bills, category budgets, pace), `safeToSpend`, `averageByCategory`, `isPotFunded`, `isPotTransfer` |
| `util/Money.kt`, `util/Periods.kt` | Paise format/parse; Period (week/month/year/custom), `Dates` |
| `capture/Parsed.kt` | Channel, RawInput, Direction, Instrument, ParsedTxn, ParseResult |
| `capture/Parsers.kt` | Message → ParsedTxn. App package ids, `isCandidate`, ignore rules, HDFC SMS/email, card, GPay, PayZapp, generic |
| `capture/Matching.kt` | Pure logic: `resolveAccount`, `isSamePayment`, `isTransferPair`, `findPerson`, AccountHint |
| `capture/CapturePipeline.kt` | `ingest()`: dedupe → store raw → parse → resolve → merge / transfer / new txn → CONFIRMED or NEEDS_REVIEW; balance update |
| `capture/CaptureComponents.kt` | SmsReceiver, TxnNotificationListener, SmsSweeper (inbox sweep + history import), SweepJobService, CaptureStatus |
| `ui/MainActivity.kt` | Biometric lock, sweep on start |
| `ui/AppRoot.kt` | Bottom tabs + all nav routes |
| `ui/dashboard/DashboardScreen.kt` | Home, top→bottom: HeroCard (spent / left / safe-to-spend), NeedsAttention, LimitsCard, Recent, period breakdown (Summary, Category, Accounts, Apps), Pots |
| `ui/plan/PlanUi.kt` | `PlanState` + `planState(repo, month)` flow (shared by Home and Plan), budget bar colours, `CategoryBudgetRow`, `LimitDialog` |
| `ui/plan/PlanScreen.kt` | Plan tab: month switcher, plan card, safe-to-spend breakdown, category limits |
| `ui/transactions/` | `TransactionsScreen` (list), `EditTransactionScreen` (kinds, splits, pot allocation, income "Counts for" month, source messages) |
| `ui/accounts/AccountsScreens.kt` | Money tab (Accounts/Pots/People), EditAccount (statement/due day, pot-account switch) |
| `ui/pots/EditPotScreen.kt`, `ui/people/PeopleScreens.kt` | Pot editor; person screen (repay, write-off) |
| `ui/review/ReviewScreen.kt`, `ui/capture/CaptureSetupScreen.kt` | Review inbox; capture permission setup + history import |
| `ui/settings/SettingsScreen.kt`, `ui/categories/CategoriesScreen.kt` | Settings (version text lives here); categories |
| `ui/components/` | `Common.kt` (SectionCard, TxnListItem, txnTitle, balanceDisplay, Dropdown, EmptyState), `Charts.kt` (Donut, ShareBar), `PotUi.kt` |

Tests (`app/src/test/.../`): SummariesTest, PotStatusTest, ParsersTest, MatchingTest — pure JVM, no Room.
Keep business logic in `domain/` or `capture/Matching.kt` as pure functions so it can be unit-tested.

## Patterns / how to change things
- **Screen pattern:** each screen file has its own `XxxViewModel(repo)` created with `viewModel { … }` and reads
  `LocalContext.current.container.repo`. Add a route in `ui/AppRoot.kt`.
- **New DB column/table:** edit entity (new non-null columns need `@ColumnInfo(defaultValue = …)`) → bump
  `version` in AppDatabase → add `AutoMigration(from = n, to = n+1)` (+ spec class for renames/data fixes) →
  build exports `app/schemas/…/n+1.json` (commit it) → add to BackupManager payload → update DemoData if useful.
- **New parser:** add pattern in `capture/Parsers.kt`, add an anonymised sample test in `ParsersTest.kt`. Bump
  `Parsers.VERSION` if old raws should be re-parsed.
- **Which account a message belongs to:** `Matching.resolveAccount`; unsure → NEEDS_REVIEW with `accountHint`.
- **What counts as spending:** only `Summaries.spendDelta` — change it there, nowhere else. Against limits /
  "left to spend": `spendDelta` minus pot-funded rows (`Planning.isPotFunded`).
- **Salary category** is recognised by name containing "salary" (`Planning.isSalary`).
- **Spendable vs pot money:** `Planning.safeToSpend` — non-reserved, non-credit accounts; credit owed subtracted.
- **Balances:** SQL in `Daos.kt` (`ACCOUNTS_WITH_BALANCE` inflow kinds list must match `TxnKind.isInflow`).
- **New setting:** `AppSettings` + a row in `SettingsScreen`.
- **New permission:** manifest + a check/request in `CaptureSetupScreen` or the feature screen; re-run aapt2.

## Gotchas
- Sideloaded app on Android 13+: SMS + notification access need App info → ⋮ → "Allow restricted settings".
- Avoid naming local vals the same as helper functions in `Parsers.kt` (shadowing bit us before).
- A pot transfer auto-allocates only if the amount equals the sum of pots' monthly amounts; otherwise review.
