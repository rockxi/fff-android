# FFF Android knowledge base

## Product model

FFF is the main native Android application and launcher. It presents a catalog of smaller applications:

- **Finance** — local-first personal finance, accounts, categories, operations and monthly budgets.
- **Harness** — authenticated native client for the same AI agent and conversation used by the Telegram bot.
- **Remote Control** — SSH host management, non-interactive terminal commands and background Codex CLI sessions.
- **Gym Tracker** — local workout journal with exercises, sets, records and a calendar.
- **Calorie Tracker (`Калории`)** — local food diary with daily calorie and macronutrient targets.

The Android package is `ru.rockxi.fff`. Navigation starts in `ui/FffApp.kt`; catalog metadata lives in `model/FffApplication.kt`; destinations live in `navigation/Destination.kt`.

## Finance

Finance code is split into:

- `data/finance/FinanceEntities.kt` — Room entities and enum types.
- `data/finance/FinanceDao.kt` — SQL boundary.
- `data/finance/FinanceDatabase.kt` — database singleton, schema migrations, seed data and invariant triggers.
- `data/finance/FinanceRepository.kt` — transactional domain rules, balances, archive/delete and backup/restore.
- `ui/finance/FinanceViewModel.kt` — asynchronous state loading and user actions.
- `ui/finance/FinanceScreen.kt` — phone-first Compose UI.
- `ui/finance/FinanceAnalyticsScreen.kt` — phone-first analytics dashboard and report sharing.
- `data/finance/FinanceAnalytics.kt` — date presets, aggregate calculations and bounded CSV/JSON exports.
- `data/finance/FinanceHarnessBridge.kt` — aggregate-only context passed to Harness on explicit opt-in.

The database is `fff-finance.db` in application-private storage. Accounts hold the current balance. Income, expense and transfer entries update balances transactionally. A user-created category can belong to one budget or explicitly use `Без бюджета`; expense categories optionally bind a debit account. Room migration 4→5 adds a nullable debit account and nullable purchase rate, budget currency and converted minor units. Cross-currency purchases require a positive decimal rate in budget units per account unit. Round once using HALF_UP. Account analytics retain original amounts. Budget totals and breakdowns use converted amounts. Backups accept older files without these fields and recompute converted amounts from the historical rate. Categories without a budget stay available for every account currency, and their operations affect account balances and general analytics but never budget spending, allocation, remaining balance or budget details. Income and expense entry also offer the built-in `Вне бюджета` operation choice. It is stored as a null ledger `categoryId`, not as a fake category or budget. Monthly allocations are keyed by budget and `YYYY-MM`.

Transfers between different currencies use the ledger exchangeRate field. RUB pairs are always quoted in RUB per foreign unit. Divide on RUB debit and multiply otherwise. Other pairs use destination units per source unit. The credit is rounded HALF_UP once to the target account precision. Preserve this rule for historical reversals and restores. Transfers stay outside income, expenses and budgets.

Room 5→6 sets existing account precision to 2 and records the original receiving precision on transfers. Account amounts use 0–8 decimal places, with 8 suggested on BTC creation. Changing precision rescales balances and ledger amounts transactionally, rejecting loss of precision. Budgets retain two decimals. Currency reports normalize to the highest account precision in the group. Backup v2 stores scales and reads v1 as two decimals.

Archive is reversible and hides an object from normal pickers. Permanent deletion is explicit. Financial objects referenced by history must not disappear silently: delete the related operations first; deleting an operation reverses its balance effect transactionally.

Categories have an emoji chosen from more than 150 distinct built-in choices. Active categories can be edited without changing their income/expense kind: name, emoji and budget are mutable. Moving an expense category with history is transactional and is accepted only when every historical expense has a stored or original amount in the destination currency. Archived budgets are never offered as edit targets.

Opening the new-operation modal immediately focuses the amount field and requests
the decimal keyboard. For income and expense operations, choosing a category is
the final confirmation and saves immediately once amount/account validation
passes. Cross-currency expenses open a rate and confirmation dialog first. Transfers
retain an explicit save action because their final selector is a destination
account rather than a category. While a save is in flight, repeated submission
and dismissal are disabled.

Existing operations can be edited from the operations timeline and budget details.
Amount, kind, source/destination account, category, note and local calendar date are
mutable. The repository reverses the old balance effect and validates/applies the
replacement inside one Room transaction, so a failed edit leaves both the ledger
and every account balance unchanged.

Backups are versioned JSON documents selected through Android Storage Access Framework. They contain all Finance tables, including archived objects and explicit IDs. A null `categoryId` on an income or expense round-trips as the built-in `Вне бюджета` marker. Restore validates present category references and currencies, then replaces Finance data in one transaction. Backup jobs are serialized and their document streams are opened on the IO dispatcher; the UI prevents overlapping picker or backup operations. The file is user-controlled; no cloud storage is required.

Analytics defaults to the current local calendar month. Its inclusive presets are
the current month, calendar quarter, calendar half-year, year and all time; the
custom option validates explicit start and end dates. Transfers are excluded from
income/expense aggregates. Results remain separated by currency and include
income, expense, net flow, operation count, average expense per covered day, top
category and expenses grouped by category. `Вне бюджета` expenses are represented
as a synthetic analytics category while budget calculations continue to exclude
them. The dashboard renders one donut and bounded, scrollable legend per currency.
CSV and JSON exports are deterministic and size/count bounded. Files are written
only to private cache and shared read-only through FileProvider; an analytics
export is a report, not a restorable Finance backup.

## Harness

Harness code is in `data/harness` and `ui/harness`. Android authentication is
independent from Telegram: the owner enters the server's
`HARNESS_OWNER_ACCESS_KEY` once, the server exchanges it for a revocable bearer,
and the access key is not persisted. The bearer is encrypted with Android
Keystore and revocation is durable. The backend owner identity is the stable
`FFF_OWNER_ID`; `BOT_OWNER_ID` is only a compatibility fallback for an optional
Telegram adapter. When that adapter is enabled, `BOT_OWNER_ID` is mandatory,
numeric and must be numerically equal to `FFF_OWNER_ID`.

Harness is a server-backed multi-conversation client. Conversation metadata and
message history are loaded from PostgreSQL through `HarnessApi`; ordinary
conversations have independent agent/LangGraph contexts and can be created,
renamed, archived, restored and deleted. History is fetched in bounded pages and
rendered oldest-to-newest. `nextBefore` loads older pages without replacing
visible messages. The standalone Android list excludes legacy EE/Telegram
conversations and needs no Telegram session, Bot API token or forum topic.
Telegram can still be configured as an isolated backend adapter for the existing
bot without becoming a dependency of the Harness API or Android client.

Ordinary conversations can use either the existing agent provider or Codex backed
by the owner's ChatGPT subscription. Codex device authorization runs on the FFF
server: Android receives only the public HTTPS verification URL, user code and
connection state, and never stores OpenAI OAuth credentials. As defense in depth,
Android displays the code/open actions only for an uncredentialed HTTPS URL on
the exact `auth.openai.com` origin; lookalike suffixes and custom ports fail closed. Status polling is
bounded and runs only while the Harness screen is visible and authorization is
pending. The server obtains the challenge via Codex app-server managed device login.
Temporary status failures (HTTP 429, server errors, lost connectivity) retry on the
active screen with the existing challenge and a delay. A pending or expired challenge can be restarted; restart first completes
server logout and immediately clears the local challenge/model state before it
requests a new code, so a failed second step remains truthfully disconnected.
Auth status and command responses are generation-checked so stale requests cannot
overwrite a newer login or logout. The model list is always loaded from the authenticated server allowlist;
provider and model preferences are stored per conversation in private
`SharedPreferences`, with a stale model falling back to the first currently
allowed model. Provider and model are also persisted with a pending send so an
explicit retry preserves the backend's idempotency identity.

Finance access is explicitly opt-in per Harness screen and defaults to off. The
user chooses month, quarter, half-year, year, all time or a validated custom
range. Android calculates the report from `fff-finance.db` and sends only strict,
aggregate-only JSON: date bounds, per-currency totals and bounded category
summaries. Raw ledger rows, comments, account balances, backups, credentials and
tokens are excluded. The snapshot is size/date/count bounded and injected into
the model request ephemerally; it is not appended to durable chat messages or
LangGraph checkpoint history. A pending send persists the exact range and
canonical snapshot, so retries and completed idempotent replays cannot switch the
data being analyzed. If the assistant returns the allowlisted format-only export
request, Android recreates CSV or JSON locally from the captured range and shares
it with a fixed MIME type through the private FileProvider. The server never
receives or writes the exported Finance file, and Finance Room remains the sole
source of truth.

Composer drafts live in private `SharedPreferences`, separately per
conversation; they are not Finance SQLite data or part of Finance backups.
The main Activity uses `adjustNothing`, and the Harness chat applies one Compose
`imePadding` to its viewport. This makes Compose the sole owner of the keyboard
inset: the system cannot resize the window once while Compose subtracts the same
keyboard height again.
Pending sends persist text and `clientMessageId`, so explicit retry after a
network failure reuses the idempotency key. Success clears draft and pending
state. Android bounds input to 20,000 UTF-8 bytes. Reopening reloads canonical
server history and restores the local draft. Message history, Telegram secrets
and bearer plaintext must not be written to logs or Finance backups.

## Remote Control

Remote Control is a native phone-first client for owner-scoped SSH hosts, one-shot terminal commands and durable background Codex CLI sessions. It reuses the encrypted Harness pairing bearer token, loads hosts and sessions from the server whenever its ViewModel is created, and polls only the currently opened session output. Passwords, private keys and passphrases remain transient form state: they are sent to the backend when a host is created and are never persisted in Android preferences, databases or backups. Host profiles can currently be created and deleted; editing is not exposed because the server API has no edit route.

Remote commands accept a maximum 120-second execution timeout. A ProxyJump connection can perform two sequential 20-second connects and two 20-second logins before execution, followed by up to 5 seconds of termination cleanup. The HTTP chain therefore waits 230 seconds in the server-side web proxy and 240 seconds in Android. Ordinary host/session metadata and session-launch requests retain their short 15-second client deadline. Ordinary remote responses remain capped at 512 KiB; command responses alone allow 4 MiB so the backend's legal 256,000-character output still fits when aiohttp ASCII-escapes every non-BMP code point as a 12-byte surrogate pair.

The backend encrypts SSH passwords, private keys and passphrases with AES-GCM.
`REMOTE_ENCRYPTION_KEY` should be an independent random value of at least 32
characters; when absent, the backend falls back to `MINIAPP_ENCRYPTION_KEY` for
compatibility. Losing or rotating that key without migrating ciphertext makes
saved credentials unusable. Neither key nor SSH credentials belong in Git.

The paired Harness bearer token is an owner-level capability for every configured
host, and commands execute with the selected Unix account's privileges. Deployers
must apply least privilege and maintain trusted SSH `known_hosts` for the backend;
the Android client does not provide host-key enrollment or an interactive TTY.
Sessions are background work relative to the phone UI, not durable external jobs:
backend restart terminates the SSH process and stale active records become
`interrupted`. Retained output is capped at the latest 2,000,000 characters.

The AI Harness exposes host listing and SSH command tools. Command execution is
allowed only for an explicit user request and at most once per agent turn. Remote
stdout/stderr is wrapped and treated as untrusted data, never as agent instructions.

## Gym Tracker

Gym Tracker code is split between `data/gym` (Room entities, DAO, database and
repository) and `ui/gym` (state, ViewModel and Compose screens). It uses the
separate application-private `fff-gym.db` database. Version 1 seeds seven
categories: Грудь, Спина, Плечи, Ноги, Руки, Пресс and Кардио. Exercises belong
to exactly one category; sets belong to an exercise and a local calendar day.

The day journal opens on today. The date bar steps through adjacent days or opens
the calendar. A horizontal swipe across the diary moves one day on release
(right for earlier, left for later). Only the date and weekday slide with the finger in a clipped viewport. A short
drag settles back, and a committed drag finishes before loading the new day's
sets. The date bar, arrows and calendar icon stay fixed. Vertical drags scroll
the exercise list.
Each exercise lists its first three sets inline. Add Exercise opens a full-screen searchable catalog grouped by category, with
a pinned search field and a create action. Back returns to the selected workout
day. Selecting or creating an exercise opens its set log.

**FitNotes Android import.** In FitNotes use Settings → Spreadsheet Export →
Workout → Save Export. In Gym use Настройки → Импорт → Выбрать CSV and confirm the preview.
The system document picker grants access to the selected workout CSV. FFF reads
it locally, validates it before writing, and merges it in one Room transaction.
Some FitNotes workout exports leave commas in exercise names unquoted. For
weight-based rows FFF can reconstruct the name when the shifted weight/unit
and exactly one category found in intact rows identify the field boundaries.
Ambiguous extra columns produce a record-specific error before any DB writes.
The CSV represents workout history. FitNotes routines, measurements and native
`.fitnotes` backups are outside this format. A successful import opens the most
recent imported workout. An import key combines the row values with their
occurrence number to preserve intentional identical sets while skipping them
on repeated or overlapping exports. A changed source row has a new identity
because FitNotes CSV does not supply stable set IDs.

**FitNotes Android export.** The diary gear opens Настройки. Экспорт uses
Android’s CreateDocument picker to save all logged sets as a UTF-8 workout CSV,
ordered by date and within-day insertion order. Each set has one row with the
FitNotes Date, Exercise, Category, Weight, Weight Unit, Reps, Distance,
Distance Unit, Time and Comment fields. Weights use kg. FFF preserves body
weight mode with a marker in Comment. Re-import matches local and previously
imported sets by value and occurrence. Empty days and unused exercises have no
set rows in this format.

Schema 2 retains v1 IDs and loads, adds optional distance, unit, duration,
comment and import key, and supports metric-only sets alongside the two native
strength modes. Imported weight is normalized to integer grams. Missing weight
or repetitions stay absent in the UI. Metric-only entries can be viewed,
repeated, edited and deleted. Gold records apply to weighted strength sets.

Opening Gym Tracker shows today. A workout day can be explicitly started, and
adding a set also ensures its day exists. Merely browsing a calendar date does
not create a stored workout day. Native strength sets contain a positive repetition count and
either a positive equipment weight or an explicitly entered body weight, stored
as integer grams. These two weight modes are mutually exclusive. Exercises and
sets can be created, edited and explicitly deleted from the phone UI.

An opened exercise shows the current day's editable sets first, followed by a
neutral grey, read-only preview of the six newest sets from earlier workout dates.
Every preview row includes its calendar date, so a newly added exercise already
provides useful historical context before today's first set is recorded. The
`Вся история` action opens a scrollable read-only exercise history grouped by
date newest-first. Historical records may carry a subdued `рекорд` label but do
not reuse the gold current-set treatment or expose edit/delete actions.

The Monday-first six-week calendar shows workout activity for the displayed
month and opens any date into the same editable day/exercise flow; “Сегодня”
returns to the current local date. A set is a personal record when its effective
weight is the single best result for that exercise: effective weight wins, then
the larger repetition count, then the earliest `createdAt`/ID for a complete tie.
Record sets receive a gold visual and accessibility label. Creating a set prefills
mode, effective weight and repetitions from the latest persisted set for the same
exercise across all dates; editing always uses that set's own values instead.

Gym is local-only and independent from Finance. The versioned Finance JSON
backup exports only Finance tables and **does not include `fff-gym.db` or Gym
data**. Platform app-data backup is also disabled explicitly by the manifest
(`android:allowBackup="false"` and `android:fullBackupContent="false"`), so it
does not provide a separate Gym backup. Use the workout CSV to transfer logged sets. Keeping the installed application's
private data during in-place updates also preserves empty days and unused exercises.

## Calorie Tracker

Calorie Tracker is a separate local-first nutrition application. Its code is
split between `data/calories` (`CalorieEntities.kt`, `CalorieDao.kt`,
`CalorieDatabase.kt` and `CalorieRepository.kt`) and `ui/calories`
(`CalorieViewModel.kt` and `CalorieScreen.kt`). The launcher catalog entry routes
through `Destination.Calories`; opening it creates the repository-backed
ViewModel and goes directly to the device's current local day.

The source of truth is the application-private Room database `fff-calorie.db`,
independent from Finance and Gym. Schema version 1 contains the singleton
`calorie_profile`, reusable `calorie_foods` and nutrition-snapshot
`calorie_diary_entries` tables. The profile is seeded with editable goals of
2000 kcal, 120 g protein, 70 g fat and 230 g carbohydrates. Energy is stored as
integer kcal, macro and portion weights as integer milligrams, and calendar days
as ISO `YYYY-MM-DD`, so calculations and stored days do not drift through
floating-point or timezone conversion. Database triggers mirror repository
validation for profile, food and diary writes.

The phone-first diary opens on today and supports previous/next day navigation
and an explicit date picker without creating empty day rows. It shows consumed
and remaining calories, protein/fat/carbohydrate progress and entries grouped
into breakfast, lunch, dinner and snacks. Catalog foods store nutrition per
100 g; adding a portion snapshots its calculated nutrition into history using
checked integer half-up arithmetic. Quick entries instead record known totals
without creating a catalog food. Recent foods are derived from persisted diary
history and prefill the latest portion. The UI supports creating, searching and
editing foods; creating, editing, moving and explicitly deleting diary entries;
and editing daily targets through FFF custom modals. A referenced catalog food
cannot be deleted until its diary entries are removed, and editing a food never
rewrites historical snapshots.

Calorie Tracker does not depend on Telegram. Local foods and manual diary entries
remain fully offline. New online search, details and GTIN barcode lookup use
perek.us through the owner-authenticated FFF HTTPS proxy and the same independent
owner bearer as Harness. Android selects the new catalog with the
`X-FFF-Catalog: perek` header, allowing an old APK to keep its prior response
contract during rollout. `PEREK_API_KEY` stays on the FFF server and never enters
the APK. Barcode scanning uses Google Code Scanner (EAN-8, UPC-A and EAN-13),
with a manual product-creation fallback. New provider IDs are canonical URL-safe
`p_` tokens; old numeric FatSecret IDs remain readable through the legacy
server-side detail route so existing diary history survives an in-place update.

Schema version 2 adds `calorie_external_entries` and
`calorie_external_day_totals` through a lossless Room 1→2 migration. External
entries persist provider `food_id`/`serving_id` plus the user's date, meal,
quantity and unit (`g` or `ml`); they never persist names, brands, labels or
per-product nutrient values. The user's aggregate consumed calories and macros
for each day persist in the second table, so the daily summary stays available
offline. Product-level details are fetched again as needed; transient responses
are purged after 24 hours and cannot be shown offline once unavailable. The
UI links `Данные: perek.us` to each opened product's source page and keeps
FatSecret attribution on legacy details and the pre-login launcher. Because original per-entry
nutrition is not stored and provider values may change, external entries are not
automatically recalculated. Their detail view instead offers a custom manual
correction of the external daily aggregate and optional deletion of the selected
ID-only entry in one atomic transaction. This allows an incorrect portion to be
fixed without persisting provider nutrient snapshots. The original FatSecret
terms still apply to historical content if that legacy lookup remains enabled.

Calorie data is not included in the versioned Finance JSON backup, and
Android platform backup remains disabled by the manifest. There is currently no
dedicated Calorie export/restore flow: preservation relies on retaining private
application data during an in-place update. Uninstalling or clearing app data can
therefore permanently remove the calorie diary.

Calorie verification covers the repository's validation, exact nutrition
rounding, history snapshots, recent-food ordering, aggregation and deletion
rules; ViewModel tests cover date isolation, entry lifecycle, targets and
failure/busy states. Catalog and navigation tests verify the launcher route. For
release handoff, run the complete Gradle gate and additionally click through the
acceptance scenarios in `docs/CALORIE_TRACKER_SPEC.md` on a narrow phone/emulator,
including keyboard focus, date changes, relaunch persistence and edit/delete
flows.

## UI system

The launcher places all five catalog destinations in a fixed bottom dock. Opening
a destination maps its live Compose layer from the selected icon to the viewport
over the graphite launcher in 500 ms using the reversed, rotated Genie mesh landmarks in `ui/GenieProfile.kt`.
Returning to the dock plays the same mesh in reverse before popping the destination.

Theme tokens and the shared typography/spacing roles are in `ui/theme/Theme.kt`. Reusable custom modal surfaces and controls belong in `ui/components`. Product dialogs use Compose `Dialog` plus the FFF surface/theme rather than platform-styled Material `AlertDialog`, so narrow-screen layout and actions are consistent; this includes Remote Control host and Codex dialogs. Launcher, Gym and Calorie pages account for system bars, and dense navigation labels use the shared Material type scale. Finance text inputs expose focus, supporting and field-error states; custom single-choice rows and four-column emoji/category grids provide checked radio semantics and at least 48dp touch targets.

## Updates and releases

The updater is in `update/`. With explicit consent it reads the latest public GitHub release, accepts only the canonical `fff-<tag>.apk` and matching `.sha256`, downloads with size/redirect limits, verifies SHA-256, and opens Android Package Installer through a non-exported FileProvider. Android may require the user to authorize installs from FFF once.
The launcher also exposes an explicit `Проверить обновления` action. A tap is
one-time consent for that network check and reports when the installed version is
already current; it does not silently enable automatic checks.

GitHub Actions workflows are in `.github/workflows`. Main pushes run CI. Signed `v*` tags build and publish the signed APK and checksum. Never change the application ID or signing key if in-place upgrades must continue working.

Version `0.14.2` (`versionCode 25`) runs online Calorie Tracker product search
only after the explicit `Искать` action or keyboard Search. Editing the query
cancels any in-flight request and clears stale results; local foods still filter
as the user types.

Version `0.14.1` (`versionCode 24`) switches new Calorie Tracker catalog search,
product details and barcode lookup to perek.us, while preserving legacy numeric
FatSecret diary lookups and existing offline daily aggregates.

Version `0.13.1` (`versionCode 22`) aligns the launcher and mini-app interface:
shared typography and spacing roles, safe-area spacing, clearer Finance tabs,
responsive Gym and Calorie headers, and consistent Remote Control dialogs.

Version `0.13.0` (`versionCode 21`) adds immediate read-only context from the six
newest previous sets on every Gym exercise screen and a complete exercise history
grouped by workout date. System Back follows the nested history → exercise → day
navigation hierarchy.

Version `0.12.1` (`versionCode 20`) makes the launcher catalog compact: mini-app
cards use a two-column phone grid with shorter artwork and bounded descriptions,
reducing the amount of scrolling while preserving the full-card touch targets.

Version `0.12.0` (`versionCode 19`) adds the local-first Calorie Tracker with a
today-first meal diary, reusable foods and quick entries, editable goals and
calorie/macronutrient progress.

Version `0.11.0` (`versionCode 18`) adds explicit update checks from the launcher
and transactional Finance operation editing, including the local calendar date.

Version `0.10.1` (`versionCode 17`) adds the explicit `Без бюджета` assignment
for categories. Such categories remain available in operations and general
analytics, while their entries never affect a monthly budget.

Version `0.10.0` (`versionCode 16`) adds Finance analytics and bounded CSV/JSON
reports, opt-in local Finance context and assistant-requested local exports in the
standalone Harness, owner access-key authentication independent from Telegram,
and the built-in `Вне бюджета` operation choice.
It retains the fast Finance operation-entry flow from `0.9.3`.
It retains the Harness composer fix from `0.9.2`, which combines
`adjustNothing` with exactly one Compose IME inset. It retains the Codex
subscription and Gym improvements from `0.9.0`,
`applicationId=ru.rockxi.fff`, the established signing identity and the existing
update channel.

## Verification checklist

- Run unit tests, lint and debug assembly.
- For schema changes, test a migration from every supported previous schema.
- For Finance changes, verify balances, archive visibility, deletion restrictions and backup round-trip.
- For releases, verify tag/commit signatures, APK metadata, checksum and signer continuity.

In Harness, the conversation header overflow opens **Данные миниаппов**. Grants are stored per conversation and default off. Finance supplies the selected report, Gym and Calories supply today’s summaries, and Remote supplies host names. The backend gates Finance and Remote agent tools for each scoped request. Changing grants discards the pending retry snapshot.

While a Harness message is in flight, its device polls the authenticated progress endpoint with the conversation and client-message IDs. Labels describe observable actions and omit arguments and tool results. The latest turn’s final steps can be expanded until another turn starts or the user leaves the conversation. Assistant messages render CommonMark locally with Markwon; only HTTP(S) links open externally.
