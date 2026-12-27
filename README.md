# Streaming History

A personal application for keeping movie viewing history and ratings in one place and recommending unwatched candidates from local preference signals. Recommendations support a personal Ridge model with local automatic learning and an optional, on-demand where-to-watch lookup for Brazil. Built by Mayezer Santana de Souza as a learning and Software Engineering portfolio project.

**Current status: FE-10 / M7.9 final Angular review completed and approved for publication.** FE-09 and earlier deliveries are completed and published. Each new part is published only after the author approves its tests.

A new visual direction based on the supplied Google Stitch “Arquivo Óptico / Liquid Glass” exports is being planned. The initial review covers the existing Angular screens, reusable components, design tokens, floating desktop/mobile navigation and a five-second film-reel presentation. A generic local clapperboard image will temporarily represent every movie; only existing application data and behavior will be used, ignoring invented demonstration metrics or features. The author approved the visual plan and scheduled its incremental implementation after FE-10 / M7.9 is completed. Each visual stage retains its own review and approval; the existing validation does not certify the planned redesign.

## Final Angular review — M7.9

The Angular interface now includes **Filmes locais** at `/app/movies/search`, including registered or rated works with no viewing activity. Title and optional year filters, 25-film pages, exact local identities and ordering delegate to the same Java search as the classical screen. Homonyms remain separate, unknown years stay explicit and searching never records consumption. Applied filters and pagination live in the URL; drafts, reload, back/forward, cancellation, empty pages and recoverable errors retain their own behavior. `/api/frontend/movies/search` exposes only the screen’s explicit read-only, repeatable-read JSON contract. Existing local request protections and private response headers remain in place.

All feature screens beyond the start page load on demand. The initial production bundle is **341.44 kB**, down from **483.73 kB** (29.4%), within the existing budget. This changes when code is downloaded; it does not claim that the sum of all feature code is smaller. Screen navigation focuses the new heading, while filter and pagination updates retain their screen-specific focus. The mobile navigation closes on current-page selection, Escape, backdrop click, keyboard exit and a switch to desktop; short desktop viewports can scroll the navigation. The start screen waits for its local read before presenting the import panel, and the footer keeps its place on short pages, reducing measured layout movement.

The volume review also exposed a pre-existing memory failure when ranking thousands of rewatch candidates. The baseline now shares immutable profile terms and provides the complete contribution list on demand, preserving every signed value, the summation order, scores, ordering and explanations. A 5,000-candidate regression passes with the same 512 MiB heap; a deterministic comparison with the previous implementation matched score bits, order, mode and contribution/reason signatures across 100 scenarios and 1,500 suggestions.

**Entry decision for this delivery:** keep `/` and all classical routes/templates as the default and as recovery without JavaScript. The complete Angular interface remains at `/app/`. The planned Stitch redesign follows this review with its own approval stages. Changing the default or deleting the recovery screens requires a separate explicit decision.

Validation: `./scripts/test-local.sh --offline --console=plain` passed **839 tests** in **2m14s**: **427 Java unit/MVC, 212 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 170 Playwright browser tests**, with zero failures, errors or skips. The review covers flow parity, safe errors, exact identities, unviewed works, URL state, keyboard focus, reduced motion, forced colors, scrolling and 320–1920 px layouts. Recovery was checked across all 28 concrete routes plus the unknown-route screen; successful screens retain their dedicated flow tests. This is an engineering accessibility review, not a WCAG certification or a test with real screen-reader software. The 286 compiled classes/resources and all 16 frontend assets in the JAR match the current build byte for byte, without stale assets. Existing personal data and the pre-existing `training/automatic.py` change are preserved.

The isolated headless browser measurement is reproducible after a frontend build with `cd frontend && npm run --silent measure`. It serves only fictional fixtures on loopback, rejects an occupied fixture port, uses seven cold contexts at each of 390 and 1440 px, a 4× CPU slowdown, reduced motion and no network throttling. Locally computed gzip/Brotli sizes describe potential compression; the fixture server sends uncompressed assets. Readiness timings include browser automation scheduling; observed paint/layout values are lab samples, not field Core Web Vitals, INP or a statistically established P95. The final lab medians were:

| Width | Overview ready | First navigation to history | Observed LCP | Observed CLS |
|---|---:|---:|---:|---:|
| 390 px | 346.2 ms | 168.4 ms | 256 ms | 0.1000 |
| 1440 px | 356.4 ms | 174.1 ms | 280 ms | 0.0815 |

The baseline CLS medians were 0.1599 and 0.1022. The first history navigation now includes its deferred feature download; the corresponding previous medians were 135.5 and 144.0 ms. These small runs do not establish a general speed improvement. The initial assets total 102.13 kB with local gzip or 89.87 kB with local Brotli; downloading every feature totals 538.11 kB uncompressed.

A separate packaged-JAR HTTP run used 10,000 fictional movies, 50,000 sessions, 6,667 ratings, 5,100 metadata records and 100 independent candidates. Each route received 100 warmups and 1,000 complete-response measurements from one sequential loopback client, with no discarded samples or HTTP errors. Native checks of the disabled automatic-learning consent remained active. P95 uses rank `ceil(0.95*n)`:

| Local JSON query | P95 |
|---|---:|
| History | 48.198 ms |
| Movie detail | 7.812 ms |
| Combined history filters | 4.786 ms |
| Local movie search | 37.422 ms |

All four satisfy the existing 200 ms local-query target in this warm synthetic scenario. The host used an i7-9700, about 32 GiB RAM, JDK 25.0.5.1, Boot 4.1.2 and a 256–512 MiB Java heap. PostgreSQL 18.3 used disposable tmpfs, 128 MB shared buffers and 4 MB work memory; Docker had eight CPUs/about 8 GB RAM. These results do not cover cold caches or guarantee another installation’s latency.

An additional real Chromium run exercised the packaged Angular interface against that isolated database, including rewatch after the memory fix, local search/detail, history, statistics, model/training/comparison, feedback, imports, data controls, catalog and registration. All loaded frontend assets returned 200, with no browser errors, CSP violations, external requests or mutation requests. Recovery without JavaScript also passed. Desktop/mobile captures were reviewed and disposable resources were removed. No existing test browser tab was found, so none was opened or created. The author approved this delivery’s tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit.

## Progressive model, comparison and data controls — M7.8

Open **Estado e ativação do modelo** from Angular discovery or visit `/app/recommendations/model`. The screen reads the actual local model and learning states, version, activation time, training count and available offline validation/test metrics. Absent, stale, invalid, active and updating models retain the existing Java fallback behavior. Automatic models use all usable ratings and have no independent validation/test metric. Enabling automatic learning requires its own confirmation to use personal ratings locally. Updating runs through the existing background worker; this screen never polls. Deactivation requires a separate confirmation, removes the stored model and disables automatic learning while preserving ratings, viewings and original files.

Manual activation accepts the private `model.json` (up to 10 MB) and its matching `model.json.sha256` manifest (up to 128 bytes). Explicit review is required. The existing Java model service validates checksum, format, personal data kind and correspondence with current inputs; fictional or stale artifacts cannot silently replace a valid model. An activation failure preserves the previous strategy.

`/app/recommendations/training` shows local data coverage, valid zero ratings, absent labels/identity/metadata/features, stale metadata, pending imports, rating distribution and train/validation/test counts. Structural blockers remain explicit and an unblocked split still requires review of size and representativeness. **Baixar snapshot privado** explicitly reads a fresh `recommender-dataset/v1` snapshot. Downloading neither trains nor activates a model. Keep the file outside Git: its identifier does not anonymize personal data.

`/app/recommendations/comparison` delegates to the same Java comparison over the same eligible candidates. It preserves strategy order, up to ten entries per list, exact identities/source revisions, scores, source dates, missing features, overlap and distinct genre/director counts. Offline MAE values refer to the original experiment. Scores across strategies have different scales; overlap and diversity do not establish relevance, and no Precision@K, Recall@K or discovery-quality improvement is claimed. Tables retain textual captions/headers and keyboard-accessible horizontal scrolling on small screens.

Choose **Controle de dados** or visit `/app/data`. **Baixar exportação pessoal** downloads the existing UTF-8 portable JSON with its consistent database snapshot and 50 MB / 100,000-record-per-collection limits. Portable export excludes models, learning consent, discovery pools, availability and original files; it remains separate from a complete PostgreSQL backup.

Uploading an export validates it without writing database records and opens `/app/data/restore`. The current session preview shows exact collection counts, export time and a ten-minute expiry. Classic and Angular interfaces share one preview; validating another file replaces it, including rejected validation. Each Angular preview receives a new opaque token, even for identical file bytes. Confirmation requires the current token and an explicit empty-destination acknowledgement. Only the validated bytes reach the existing restore transaction. It rechecks every domain table, caches, model and learning consent under its existing native locks, refuses occupied/nonempty destinations, and rolls back failures without merging or clearing existing data. UUIDs, valid zero ratings, temporal precision and suppressed provenance remain preserved; processing batches resume as interrupted. A successful restore consumes the preview and leaves automatic learning disabled.

Explicit `/api/frontend` contracts expose screen data separately from private downloads and uploaded files. Local control reads use read-only, repeatable-read snapshots. Mutations, model uploads, dataset downloads and restore validation/confirmation use same-origin session CSRF. Pending submissions prevent duplicate sends; correctable validation retains drafts/files, while conflicts, expired CSRF and uncertain outcomes require an explicit local reread. Downloads use temporary browser object URLs which are revoked; navigation cancels obsolete callbacks without replaying actions. Strict CSP and local request protections remain enabled. No dependency, migration, external lookup or browser storage is added. The new screens load on demand to respect the existing initial-bundle budget. Local CSS follows the [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass) references with the established palette, one short heading entrance, translucent navigation, reduced motion and visible keyboard focus.

Validation: `./scripts/test-local.sh --offline --console=plain` recorded **818 tests passed** and **BUILD SUCCESSFUL in 2m09s**: **421 Java unit/MVC, 209 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 158 Playwright browser tests**, with zero failures, errors or skips. After the final numeric rating-order and accessible pending-feedback adjustments, `./gradlew frontendTest bootJar --offline --console=plain` passed all 158 browser tests again and rebuilt the JAR in 1m06s. The 58 added cases cover real model upload/consent/deactivation and stale replacement, comparison parity and consistent concurrent reads, fresh private downloads, precise portable round trips with zero ratings/suppressed receipts, current/expired/replaced/single-use previews, occupied destination protection, real session CSRF, safe upload errors, draft preservation, cancellation, URL/reload/back/forward, keyboard, strict CSP and 320–1440 px layouts. All 272 compiled classes/resources in the JAR match the current build byte for byte, with no stale frontend assets. The initial frontend bundle is 483.73 kB, within its existing 500 kB budget. Desktop/mobile captures were reviewed using fictional fixtures; disposable database resources were removed. No test browser tab existed, so none was opened or created. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No personal training/activation, live-source lookup, separate performance benchmark or operational backup/volume exercise was performed. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit.

## Progressive imports and reconciliation — M7.7

Open **Importações** in the Angular navigation or visit `/app/imports`. Preparing a Netflix CSV requires an explicit immutable local profile code; creating a new code requires confirmation. The existing parser validates UTF-8, the `Title,Date` layout, a 10 MiB file limit and 50,000 records. Dates use month/day/two-digit-year with years 2000–2099. Preparing the same file in the same profile returns the existing batch. Upload and processing prepare durable review records without creating movies, ratings or viewing sessions.

`/app/imports/{batch}` shows the real batch state, source profile, format/parser versions, receipt time and all seven record-state counts. Counts represent record decisions, including suppressed origins, rather than currently existing viewing sessions. **Processar / retomar pendências** requests the existing worker and preserves confirmed items. Acceptance of that request does not mean completion. **Reler dados locais** reads progress explicitly; there is no polling or estimated completion. Failed/interrupted processing and rejected or ignored records remain visible.

**Revisar registro** opens `/app/imports/{batch}/items/{id}`. Original titles and date text remain separate from corrected search titles and interpreted dates. Local movie candidates, same-date sessions and matching provenance receipts retain their distinct identities, pagination and complete existing temporal/completion/platform details. No work, session or decision is preselected from title similarity. A selected local work is explicit in the URL, alongside search and independent movie/receipt/session pages. Report return context, reload and browser back/forward are preserved.

The nine existing Java decisions remain available in their applicable states: create a distinct session, link to an existing session, confirm a duplicate receipt, correct an entry, ignore with a reason, move the entire session to another movie, reassign only its receipt, explicitly recreate a suppressed origin, or forget provenance. Each decision explains its effect and requires confirmation. Creating an imported session preserves DATE precision and UNKNOWN completion without inventing a time or timezone. Linking preserves the existing session, including exact known seconds, offset, zone and completion. Moving a session never transfers personal ratings. Reassignment updates every item sharing the receipt; remaining origins stay on the previous session. If an imported session loses its last evidence, keeping it as a manual confirmation or deleting it remains an explicit choice, with atomic rollback when that choice is missing. Suppressed duplicates preserve deletion. Recreating and forgetting are separate decisions; forgetting warns that reimports lose recognition of that provenance.

Explicit `/api/frontend/imports` contracts delegate to the existing import, worker and reconciliation services. Read forms use one read-only, repeatable-read snapshot. Item, receipt and event revisions travel as exact decimal strings; stale/concurrent forms cannot silently overwrite decisions. Multipart uploads and URL-encoded decisions use same-origin session CSRF headers. Pending submissions prevent duplicate sends. Correctable errors preserve the draft and selected file; conflicts, expired CSRF and uncertain results require an explicit local reread. Navigation cancels obsolete reads and callbacks without replaying mutations. Strict CSP, local request protections and private headers remain enabled. No dependency, database migration, external lookup, training or browser storage is added. Local CSS follows the [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass) references with one short heading entrance, existing translucent navigation, visible keyboard focus, reduced motion and responsive record lists.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **760 tests passed** and **BUILD SUCCESSFUL in 1m50s**: **402 Java unit/MVC, 202 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 126 Playwright browser tests**, with zero failures, errors or skips. The 48 added cases cover multipart profile/format validation, atomic and scoped staging/replay, manual progress/resumption, every reconciliation action, read-only snapshots, exact revisions above JavaScript’s safe-integer range, concurrent/stale decisions, orphan rollback, zero ratings and precise-session preservation, shared/suppressed receipts, real session CSRF, safe errors, pending-request cancellation, URL/reload/back/forward, strict CSP, keyboard and 320–1440 px layouts. A rapid action-change confirmation defect was corrected and its regression passed in the final suite. All 251 compiled classes/resources in the JAR match the current build byte for byte; the initial frontend bundle is 468.28 kB, within its existing budget. Desktop/mobile captures were reviewed with fictional fixtures. Disposable test resources were removed. No existing test browser tab was found, so none was opened or created. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No live-source lookup, separate performance benchmark or operational backup/volume exercise was run for this delivery.

## Progressive catalog and availability — M7.6

Open **Catálogo Wikidata** in the Angular navigation or visit `/app/catalog/search`. Search by title with an optional year; Java keeps the existing page limits, cache and year filter over each page. Results retain distinct Wikidata identities, including homonyms, and show their source revision and cache dates. Applied search parameters and the target local movie live in the URL. Opening a screen, reloading, browser back/forward and **Reler dados locais** read only local cache, even when missing or expired. The search cache retains the existing in-memory lifetime; an uncached search requires an explicit action again.

**Buscar no Wikidata**, **Consultar página anterior/próxima** and **Consultar metadados no Wikidata** explicitly request the existing catalog service. Detail at `/app/catalog/{id}` shows structured CC0 description, source title, year, duration, genre/direction identities, exact source revision and UTC fetch/expiry dates. Unknown and stale metadata remain explicit. **Identidade e metadados** in the movie detail opens `/app/movies/{id}/catalog`; an unassociated movie links to search with its local identity preserved. A failed refresh preserves prior metadata and shows its warning.

Adding or associating a catalog work requires **Confirmo que esta é a obra correta**. The submitted revision is an exact decimal string and is checked under the same database lock as association; changed or missing metadata return HTTP 409 before creating a movie. Refreshing metadata clears prior confirmation. Existing identity conflicts never merge movies. Successful association preserves personal title/year, current rating and every session, and never records consumption or an assessment. Identical confirmed replays reuse the existing identity.

**Abrir controles de descoberta** opens `/app/catalog/update` with the current pool, source dates and failure/running states. Only **Atualizar candidatos no Wikidata** invokes the existing refresh action, preserving its 100-film limit, retry interval and old pool on failure. Opening or rereading this screen does not update the pool or poll.

**Onde assistir no Brasil** opens `/app/recommendations/{id}/availability`. Opening the screen reads cached information; only **Consultar disponibilidade BR** requests the existing source service, with its valid-cache reuse and retry interval. The screen shows Brazil (BR), provider, Java modality, add-on, source attribution, safe offer links and available offer/fetch/expiry/last-attempt dates. Unknown availability, absent or ambiguous IMDb identity, successful lookup without offers and failed refresh with old offers remain distinct. Coverage is partial; a subscription offer does not confirm inclusion in the user's plan. Rewatch links retain their originating page.

Explicit `/api/frontend` contracts use same-origin session CSRF for external actions and identity confirmation. Local reads use read-only, repeatable-read snapshots; provider calls run outside those transactions. Controls prevent duplicate pending submissions. Correctable validation keeps the form; conflicts, expired CSRF and uncertain results require an explicit local reread. Navigation cancels obsolete reads and callbacks without automatically replaying a request. The strict CSP, local request protections and private headers remain enabled. No dependency, schema migration, training, polling or browser storage is added. Local CSS follows the [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass) references with a short heading entrance, existing translucent navigation, keyboard focus, reduced motion and responsive source lists.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **712 tests passed** and **BUILD SUCCESSFUL in 1m36s**: **394 Java unit/MVC, 190 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 98 Playwright browser tests**, with zero failures, errors or skips. The 39 added cases cover local-only reads, explicit source actions, exact revisions above JavaScript's integer range, stale/replayed/concurrent identity selection, personal fields/zero ratings/session preservation, source failure and previous caches, candidate refresh/cooldown, availability states, real session CSRF, safe errors and links, pending submission/cancellation, URL/reload/back/forward, strict CSP, keyboard and 320–1440 px layouts. After the final heading copy adjustment, `./gradlew frontendTest bootJar --offline --console=plain` passed all 98 browser tests again and rebuilt the JAR in 38 seconds. All 236 compiled classes/resources in the JAR match the current build byte for byte; the initial frontend bundle is 434.44 kB, within its existing budget. Desktop/mobile captures were reviewed with fictional fixtures. Disposable test resources were removed. No existing test browser tab was found, so none was opened or created. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No live-source lookup, separate performance benchmark or operational backup/volume exercise was run for this delivery.

## Progressive assessment and preferences — M7.5

Choose **Avaliar filme** in a movie's Angular detail to open `/app/movies/{id}/rating`. **Deslike**, **Uma vez só**, **Like** and **Amei** use the existing Java reaction choices. The current reaction remains selected, including a legacy zero; an absent rating has no selected reaction. **Remover avaliação** leaves the movie unrated and preserves its identity and every viewing. Local assessment changes only the current opinion and never creates consumption.

Discovery and rewatch now link to Angular assessment and **Interesse e desinteresse** screens, retaining the originating list and page. Opening either screen reads local data. Explicitly submitting a reaction from **Já assisti — dar nota** retains the existing behavior: it confirms the first viewing only when none exists, with unknown completion and an optional known date. An empty date stays unknown. For a movie with existing sessions, assessment preserves those sessions and creates no additional one. The form describes the actual effect before submission.

**Tenho interesse** records the current recommendation strategy and score, without creating a local movie, rating or viewing. **Desfazer interesse** targets the original interest identity. **Sem interesse** removes the identified movie from both recommendation lists, preserving its current rating and sessions. Visit `/app/recommendations/feedback` through **Filmes sem interesse — desfazer** to undo it. The list keeps distinct movie identities and 25 entries per page, with URL/reload/back/forward support. Undo preserves the movie and makes it eligible for a future recommendation only when the existing rules allow it.

Explicit `/api/frontend` assessment forms use one read-only, repeatable-read snapshot and a session CSRF token. Mutations delegate to the existing Java rating/recommendation services and retain their atomic transactions. Shared movie versions travel as exact decimal strings, survive rating/feedback removal and reject stale forms. Interest undo keeps its original UUID and strategy. Pending submissions disable controls. Correctable validation preserves the draft; conflicts, expired CSRF and uncertain results block further submissions until an explicit reread. Confirmed success triggers only a local reread, with no optimistic mutation or automatic replay.

The existing strict CSP, local Host/Origin protections and private headers remain enabled. This part adds no dependency, migration, external lookup, training, polling or browser storage. Forms use local CSS with the existing [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass) references: a short heading entrance, restrained translucent navigation, visible keyboard focus, reduced motion and responsive reaction controls. Catalog, availability and imports now use the Angular workflows described above; model controls retain their separate scope.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **673 tests passed** and **BUILD SUCCESSFUL in 1m24s**: **386 Java unit/MVC, 180 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 77 Playwright browser tests**, with zero failures, errors or skips. The 33 added cases cover all four Java reactions, zero versus absence, exact large versions, rating removal, atomic first-viewing confirmation and rollback, unchanged existing sessions, strategy-specific interest and stale undo IDs, shared-version conflicts, dismissal pagination and homonyms, real session CSRF, safe errors, uncertain outcomes, pending-request cancellation, keyboard submission, URL/back/forward and 320–1440 px layouts under strict CSP. All 227 compiled classes/resources in the JAR match the current build byte for byte; the initial frontend bundle is 405.35 kB, within its existing budget. Desktop/mobile captures were reviewed with fictional fixtures. Disposable database/container/network resources were removed. No existing test browser tab was found, so none was opened or created. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No live-source lookup, separate performance benchmark or operational backup/volume exercise was run for this delivery.

## Progressive movie details and viewing forms — M7.4

Use **Cadastrar filme** in the new interface or visit [Angular registration](http://127.0.0.1:8080/app/movies/new). Titles in the start page, history and local discovery links open `/app/movies/{id}`. Details show the actual session count, latest known date, current reaction and individually identified sessions, with 25 per page and reload/back/forward support. Unknown dates, platforms and years remain explicit. Known seconds, UTC offsets, zones, UTC instants, completion and imported/manual origin retain their meaning; the order of same-day sessions does not imply a missing time. Registration and a rating alone do not create consumption.

**Registrar visualização**, **Editar visualização** and **Excluir esta visualização** use Angular forms. All four temporal precisions and completion choices come from Java. The computer's timezone does not fill in session data. Java validates the submitted fields, including unknown dates, exact seconds and coherent offsets/zones. A repeat session on the same day, including another session with an unknown date, requires the existing explicit confirmation. Deletion has its own confirmation screen and required checkbox. Edits and deletions preserve the film, current rating and other sessions; deletion retains the existing suppression of imported origins to prevent silent recreation.

Forms obtain a session CSRF token from the same origin and send URL-encoded POSTs with the token in its header. Command IDs survive validation failures and explicit retries. Registration uses its form UUID as the new movie identity: identical replays return the same film, changed data return HTTP 409 and a new form can create a distinct homonym. Viewing creation reuses the existing durable command ledger, including refusal to recreate a deleted session. Edit/delete versions are transmitted as decimal strings to preserve all Java `long` values. A 409 or 403 keeps the visible draft and blocks resubmission until an explicit reload discards the draft and reads the current form. No automatic retry or silent version replacement occurs; an uncertain network result instructs the user to check the film before retrying.

The explicit `/api/frontend/movies` and `/api/frontend/viewings` contracts delegate to the existing Java history/rating services. Detail reads use one read-only, repeatable-read snapshot and expose no mutation command IDs or versions. Existing CSP, Host/Origin, CSRF and private response headers remain enabled. No database migration, dependency, external lookup, training, polling or browser storage is introduced. Assessment controls are described above; catalog metadata/source actions now use the Angular workflows described above; imports now use the Angular workflows described above. CSS follows the existing [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass) references, with short entrances, visible focus, reduced motion and responsive forms.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **640 tests passed** and **BUILD SUCCESSFUL in 1m32s**: **379 Java unit/MVC, 172 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 59 Playwright browser tests**, with zero failures, errors or skips. The 27 added cases cover concurrent registration replay and homonyms, real session CSRF, Java validation, all temporal precisions, exact large versions, repeated sessions, stale edits/deletes, imported-origin suppression, rating/session preservation, consistent read snapshots, safe failures, uncertain network results, URL/back/forward, keyboard navigation, strict CSP and 320–1440 px forms. An initial select-option binding defect was corrected and its regression passed in the final suite. All 218 compiled classes/resources in the JAR, including current Angular assets, match the build byte for byte. Desktop/mobile captures were reviewed with fictional fixtures; disposable test resources were removed. No existing test browser tab was found, so none was opened or created. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No live-source lookup, separate performance benchmark or operational volume/backup exercise was run for this delivery. FE-06 assessment controls and later migrations retain their own scope.

## Progressive discovery and rewatch — M7.3

Open **Descobrir filmes** in the new navigation or visit [Angular discovery](http://127.0.0.1:8080/app/recommendations). **Rever filmes** opens [the separate rewatch list](http://127.0.0.1:8080/app/recommendations/rewatch). Discovery retains the full eligible ranking. Rewatch shows 25 movies per page, ordered by current personal rating, then recommendation score and external ID, exactly as the Java service does. A valid zero stays distinct from no rating. Rewatch includes rated movies without viewing activity; a rating alone does not prove consumption. Identical titles retain separate identities.

Each list shows the actual strategy, general/personalized/insufficient/empty/trained state, model state/version and automatic-learning status. Visible reasons come from the existing Java ranking, including source movies, current reaction labels, viewing counts and contributions. Unrated consumption remains a weak signal without assuming the user liked it. Trained models show their intercept and signed learned contributions; scores can fall outside 0–10 and are neither personal ratings nor calibrated probabilities. Missing, invalid or stale manual models use the existing baseline; an automatic model can keep serving its previous valid version while updating. The interface makes these states explicit.

Native expandable details show locally cached Wikidata metadata, feature identities, source revision, fetch/expiry dates and stale warnings. Brazil availability has its own source, provider, access modality, add-on, lookup/expiry/last-attempt dates and warnings. Unknown data, missing/ambiguous IMDb identity, a successful lookup with no offers, old offers and a failed refresh with preserved data remain distinct. Coverage is partial; an offer does not confirm inclusion in the user's subscription plan. Catalog refresh dates, failures, external-source configuration and unresolved imports remain visible separately from the ranking.

Opening the page, expanding details or choosing **Atualizar lista local** reads only local data. Page URLs survive reload and browser back/forward. Prior requests are cancelled, loading removes previous results, and invalid pages, recoverable failures, empty lists and pages past the end have recovery paths. Movie details, assessment, interest and dismissal now link to the Angular workflows described above. Availability lookup and catalog metadata now link to the Angular workflows described above; catalog refresh uses the Angular controls described above; model controls, comparison and training remain in the classical screens. Only an explicit recommendation assessment submission can confirm the first viewing; interest, dismissal and navigation never do.

`GET /api/frontend/recommendations` and `GET /api/frontend/recommendations/rewatch?page=…` delegate to `CandidateService` and read `AvailabilityService.cached` inside one read-only, repeatable-read transaction. An explicit DTO exposes display data, page totals, strategy-specific interest indicators and cache states, without mutation revisions, interest command IDs, model artifacts or training datasets. Java owns ranking, exclusions, positive reasons, labels, pagination and stale flags. No dependency, schema migration, provider call, model activation, training, polling, browser storage or personal-data write is added. The existing CSP and local request protections remain in force. Local CSS preserves the visual direction inspired by [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass), with keyboard focus, reduced motion and responsive layouts.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **613 tests passed** and **BUILD SUCCESSFUL in 76 seconds**: **372 Java unit/MVC, 164 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 47 Playwright browser tests**, with zero failures, errors or skips. The 26 added cases cover exact Java ordering/exclusions/reasons, trained scores and stale fallback, valid zero/missing ratings, cache dates/failures/unknown identity/empty offers, read-only snapshots during concurrent changes, safe JSON, page URLs/back/forward, late-request cancellation, strict CSP, keyboard navigation and 320–1440 px layouts. The JAR's 208 compiled classes/resources, including current frontend assets and licenses, match the build byte for byte. Final desktop/mobile screenshots were reviewed with fictional fixtures; disposable database/container/network resources were removed. No existing test browser tab was found, so none was opened or created. The personal application/database and the pre-existing `training/automatic.py` change are preserved. No live-source lookup, performance benchmark or separate operational volume/backup exercise was run for this presentation change. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. M7.4 forms are described above; later migrations remain separate tasks.

## Progressive consumption statistics — M7.2

Open **Estatísticas** in the new navigation or visit [the Angular statistics page](http://127.0.0.1:8080/app/statistics). Optional **De** and **Até** dates include both boundaries; either can be left empty. Applied dates live in the URL and survive reload and browser back/forward. Draft fields do not change the current report until **Aplicar período**. Reapplying the same dates or using manual refresh reads the current local data without polling. Previous requests are cancelled when the query changes. Links to [classical statistics](http://127.0.0.1:8080/statistics) and the Angular history carry the applied query.

The summary shows distinct viewed films, sessions, rated films and the current mean formatted by Java. Each activity counts, including incomplete or unknown completion. Each viewed film contributes its current rating once; valid zero is distinct from no rating. Movies only registered or rated are not consumption. The mean does not reconstruct past opinions. Unknown-date sessions are counted across the full history and explicitly included without a period or excluded with either date boundary.

Annual and genre distributions combine quiet session bars with always-visible tables of exact counts. Captions, column/row headers and explanatory text provide the textual alternative; decorative bars are hidden from assistive technology and scale from zero to the largest session count within each table. Unknown dates never become invented years. A film can count in several years or genres, so the distinct-film and genre totals need not add up to the summary. Genre IDs remain visible and separate even when names match; missing labels use their IDs and missing genres stay explicit. All rows and their backend ordering are preserved. Metadata come from the local cache, including older entries.

Loading, invalid dates/ranges, recoverable read errors, an empty period and an empty library provide distinct guidance. The interface supports keyboard focus, route-preserving skip navigation, reduced motion, high-contrast text alternatives and mobile layouts. It keeps the existing visual tokens and local CSS references to [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass).

`GET /api/frontend/statistics` accepts the existing `StatisticsData.Filter` and delegates to `StatisticsService` inside a read-only, repeatable-read transaction. Its explicit DTO exposes only `summary` (counts, formatted mean and full-history unknown-date count), `periods` (year/counts), `genres` (ID/label/counts) and `generatedAt`. Binding and domain validation return safe JSON with HTTP 400. Existing CSP, Host/Origin, CSRF and private response headers remain in force. This part adds no dependency, database migration, provider call, training, browser storage or personal-data write. The personal application/database are not restarted or used for tests.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **587 tests passed** and **BUILD SUCCESSFUL in 67 seconds**: **366 Java unit/MVC, 157 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 34 Playwright browser tests**, with zero failures, errors or skips. The 21 added cases cover JSON/date validation, read-only protections, Java parity, inclusive/one-sided periods, valid zero/missing ratings, unknown dates, local genre identities and overlapping groups, refresh/edit/delete behavior, a consistent snapshot during concurrent edits, URL/back/forward, stale-request cancellation, safe errors and accessible tables/bars at 320–1440 px. Production frontend assets and all 194 compiled classes/resources were checked byte for byte inside the JAR. Desktop/mobile screenshots were reviewed with fictional fixtures and disposable database/network resources were removed. No existing test browser tab was found, so none was opened or created. The pre-existing formatting change in `training/automatic.py` is preserved separately. No new performance benchmark, live-source or operational volume/backup test was run for this read-only presentation change. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. M7.3 discovery and the remaining migration tasks have their own scope and approval.

## Progressive viewing history — M7.1

Open **Meu histórico** in the new interface or visit [the Angular history page](http://127.0.0.1:8080/app/history). The existing [classical history](http://127.0.0.1:8080/history) remains available, including a link that carries the applied query. Film and session links keep using the existing detail and editing screens.

All existing filters are supported: title, inclusive date period, exact platform name, Wikidata genre/director identities, minimum/maximum viewing counts, minimum/maximum current reaction and unrated films. Ordering by latest known date, title or count stays in Java. Four reaction options and their numerical bounds come from the existing Java enum; exact numerical rating bounds already present in a URL stay unchanged. Missing ratings remain distinct from valid zero. Unrated cannot be combined with a rating range.

Results contain at most 25 distinct films per page and an exact total of matching films. Session counts and last dates use only activities that meet the active filters, including incomplete and unknown-completion activities. Unknown dates count without a period and are excluded when a date boundary is set. Repeated sessions stay together under the same UUID; identical titles do not merge identities. Missing titles, years, dates and ratings stay explicit. Genre/director filters use local cached metadata without contacting a provider.

Filters and pagination use the existing query parameter names in `/app/history`. Applying filters returns to the first page; pagination, reload and browser back/forward preserve the applied query. A native form keeps unapplied edits separate from the URL. Manual refresh or submitting the same filters reads the current local data, with no polling. Older requests are cancelled when the query changes. Loading, invalid-filter errors, recoverable server errors, no matches, an empty library and a page beyond the end have distinct recovery paths. The layout supports desktop/mobile, keyboard focus, a skip link that preserves the current route and reduced motion.

`GET /api/frontend/history` accepts the existing Java `HistoryData.Filter` and delegates to `HistoryService` inside one read-only, repeatable-read transaction. Its explicit JSON contains only `items` (UUID, title, year, filtered viewing count, last date and current reaction label), `number`, `total`, `hasNext` and `reactions`. Invalid bindings and domain filters return HTTP 400 with safe JSON and the same four reaction choices, so the form can be corrected; unavailable data returns a recoverable error. Existing same-origin, Host/Origin, CSRF, CSP and private response headers remain in force. This part adds no dependency, database migration, provider call, personal-data write, training, browser storage or change to the portable export format. The personal application and database are not restarted or used for tests.

Validation: `./scripts/test-local.sh --offline --console=plain` completed with **566 tests passed** and **BUILD SUCCESSFUL in 66 seconds**: **362 Java unit/MVC, 152 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 22 Playwright browser tests**, with zero failures, errors or skips. The 23 added cases cover filter binding, private JSON/errors, read-only protections, parity with the existing Java history service, exact counts/dates/reactions, combined metadata filters, pagination, concurrent edits, URL/back/forward behavior and responsive keyboard navigation. Production assets and all 190 compiled classes/resources were checked byte for byte inside the JAR. Desktop/mobile screenshots were reviewed with fictional fixtures; disposable database/network resources were removed. No existing test browser tab was found, so none was opened or created. The pre-existing formatting change in `training/automatic.py` is preserved separately. Performance benchmarks, live external sources and operational volume/backup tests were not repeated in this read-only interface delivery. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. M7.2 statistics and the remaining migration tasks have their own scope and approval.

## Progressive interface — M7.0

Open **Nova interface** from the existing navigation or visit [the new local start page](http://127.0.0.1:8080/app/). This first small delivery adds an Angular start page with responsive navigation, actual consumption totals, the current rating mean and up to six distinct movies with viewing activity, ordered by their latest known viewing date. Multiple sessions remain grouped under their movie; unknown dates and missing ratings remain explicit. Counts include incomplete and unknown-completion activities. A movie that only has a rating or catalog entry is not consumption. The mean uses each viewed movie's current rating once, including valid zero, and is not a reconstruction of past opinions.

The start page has loading, empty-library and recoverable error states, manual refresh, keyboard navigation, a skip link and reduced-motion support. It uses local fonts and CSS inspired by [Animate.css](https://github.com/animate-css/animate.css) and [Liquid Glass](https://github.com/bilalgursen/liquid-glass). These are design references; their libraries and React/WebGL components are not installed. No posters, example viewing history or invented preference data are added to the personal installation.

The existing history, statistics, discovery, registration, rating, import, model and data-control workflows remain reachable through normal links. The initial M7.0 part migrated the start page. M7.1 adds history, M7.2 statistics and M7.3 discovery/rewatch as described above; M7.4 adds the movie/viewing forms described above; M7.5 adds assessment, M7.6 catalog/availability, M7.7 imports/reconciliation and M7.8 model/comparison/data controls as described above; M7.9 completes the final review and retains the classical default/recovery entry as described above. The detailed local task plan is `docs/FRONTEND.md`; planning documents remain outside the public repository. Series support stays a separate future feature.

`GET /api/frontend/overview` returns an explicit, bounded read contract. Existing Java history/statistics services provide the values inside one read-only, repeatable-read PostgreSQL transaction. Opening the page performs no external provider request, training, model activation or personal-data write. The frontend stores no history in browser storage and installs no service worker or analytics. The JAR serves its AOT JavaScript/CSS under `/ui/` on the same origin as Spring; it needs no Node process at runtime. CSP remains unchanged, without `unsafe-inline` or `unsafe-eval`; existing Host/Origin, CSRF and private response headers remain enforced. JavaScript-disabled browsers retain a link to the classical interface.

Build and validation instructions below now include Node/npm and isolated Chromium tests. `./scripts/test-local.sh --offline --console=plain` passed **543 tests in 57 seconds**: **358 Java unit/MVC, 146 real PostgreSQL/HTTP integration, 18 Python training, 12 catalog collector and 9 Playwright browser tests**, with zero failures, errors or skips. The JAR contains the compiled frontend assets and licenses. Desktop/mobile screenshots were reviewed with fictional fixtures. Test resources were removed. The author approved these tests and explicitly authorized GitHub publication and local synchronization. Hosted CI will validate the published commit. No existing test browser tab was found, so none was opened or created. The personal application/database have not been restarted or modified. The pre-existing formatting change in `training/automatic.py` is preserved separately.

## Compare recommendation strategies — M6.0

Open **Comparar estratégias e avaliar o modelo** from recommendations or model status, or visit [the local comparison page](http://127.0.0.1:8080/recommendations/comparison). It compares the model currently serving discovery, `content-v1`, and `general-id-v1` (unpersonalized textual ID order) over the same eligible local candidates and one consistent, read-only PostgreSQL snapshot. Rated, viewed and not-interested movies share the existing discovery exclusions. An absent, invalid or stale manual model leaves the two baselines visible without presenting a fallback as a trained model. Automatic learning may keep serving its previous valid model while updating; this state remains explicit.

Each list shows at most ten movies, its strategy version, scores where meaningful, metadata dates and stale metadata warnings. The summary counts movies shared with the first ten of `content-v1`, distinct known genre/director IDs and movies missing those fields. Shared movies count regardless of position. Identical labels do not merge distinct identities; repeated IDs count once. Short or empty pools are shown honestly. Scores have different scales across strategies and must not be subtracted or treated as personal ratings or probabilities. Variety and overlap describe list composition, not proven recommendation quality.

For an offline model, the page displays the artifact's original validation/test MAE against the training-mean predictor on those same held-out partitions. Validation selected the hyperparameter; test labels did not fit the model. These stored metrics are not a new evaluation of today's data, including when the artifact is stale. Automatic models use all usable ratings and have no independent validation/test metrics; the page links to the existing offline experiment for that purpose. `content-v1` and ID order do not estimate ratings and receive no invented MAE. Unwatched candidates have unknown relevance, so this comparison reports no Precision@K, Recall@K or discovery-quality improvement.

The page makes no provider call, starts no training, changes no model or personal data, and stores no report. The same inputs, strategy version and reference date yield the same ordering; the baseline's recency can change on a later date. For a frozen, reproducible training experiment, keep using the private snapshot and offline procedure below. No dependency, migration, Python pipeline or portable-export format was changed.

Validation: `./scripts/test-local.sh --offline --console=plain` passed **525 tests** in **51 seconds**: **354 Java unit/MVC, 141 real PostgreSQL integration, 18 Python training and 12 catalog collector tests**, with zero failures, errors or skips. The 12 added cases cover exact top-ten composition and identity counts, missing/duplicate metadata, short/empty pools, fallback/updating states, honest offline metrics, escaped/private HTML, shared exclusions, read-only snapshot consistency during a concurrent rating edit and preservation of model/personal data. The executable JAR contains the new class and template; disposable database/network resources were removed.

No existing test browser tab was found, so none was opened or created. Visual browser, performance and external live-source checks were not repeated. The personal installation and database were not restarted or modified. The pre-existing local formatting change in `training/automatic.py` is preserved separately from this delivery.

## Local consumption statistics — M5.0

Open **Estatísticas** in the main navigation or visit [the local statistics page](http://127.0.0.1:8080/statistics). Optional **De** and **Até** filters include both boundary dates. The page shows distinct viewed movies, viewing events, rated movies, the mean current personal rating, yearly consumption and consumption by genre. The page reads one consistent PostgreSQL snapshot, without contacting providers, training a model or modifying personal data.

Every recorded activity counts as a viewing, including incomplete or unknown completion. A movie with several events counts once in the distinct-movie total and once in the rating mean. Zero is a valid rating; missing ratings are omitted from the mean and an empty rated set shows **Sem avaliações**. Movies that only have a rating, interest registration or catalog entry are not consumption. Current ratings represent personal reactions and may have changed after the selected period; this is not a reconstruction of historical opinions.

Without date filters, unknown-date events are included in the summary and counted separately. With either boundary, those events are excluded from the selected totals and their full-history count remains explicit. Yearly distribution uses observed viewing dates, omits unknown dates and lists only years with events. A film viewed in several years can count in each year, so yearly distinct-movie counts need not sum to the overall distinct count.

Genre distribution uses cached Wikidata identities and labels, including old metadata, without refreshing them. Genres with the same label and different IDs remain distinct. Duplicate genre IDs within a film count once; a film with multiple genres contributes to each, so genre totals can exceed summary totals. Movies without a known genre use **Sem gênero informado**. All periods, genres and ratings are derived on the next request after edits or deletions; no statistics table or cache is stored.

No dependency, migration or export-format change was added in M5.0. Subscription management/BR subscription filtering, additional history sources and incremental synchronization remain later M5 parts. Existing rewatch and recommendation-interest features are preserved. M6.0 comparison and the separate M7 visual migration are described above; episodic content has not started.

Validation: `./scripts/test-local.sh --offline --console=plain` passed **513 tests** in **50 seconds**: **345 Java unit/MVC, 138 real PostgreSQL integration, 18 Python training and 12 catalog collector tests**, with zero failures, errors or skips. The 13 added cases cover period validation, empty/rated-only histories, repeated sessions and homonyms, valid zero/missing ratings, inclusive/one-sided dates, unknown dates, genre identities/duplicates/missing/old metadata, edits/deletions, safe HTML and database errors, and the real MVC flow. The executable JAR was generated and its statistics classes/templates were checked against the current build. Disposable database/network resources were removed.

No existing test browser tab was found, so none was opened or created. Visual browser, performance and external live-source checks were not repeated for this delivery; no schema, provider adapter or write path changed. The personal installation and database were not restarted or modified. The author approved this part’s tests and authorized GitHub publication and local synchronization on 23 December 2026.

## Final MVP review — M4.1

History now combines genre and director filters with title, dates, platform, rating and viewing count. Follow a genre or director link in a film's local metadata, or enter its Wikidata ID in the history form. Matching uses IDs rather than labels, preserves filters in pagination, and never duplicates viewing counts when a film has multiple genres or directors. Films without matching metadata are omitted only when that filter is active. Cached data remain usable offline and no filter request contacts a provider.

Every application page includes a keyboard-visible **Pular para o conteúdo** link and a focusable main area. The home page links to the current history, recommendation, model and data-control workflows. Long text wraps within the layout, tables retain their own horizontal scrolling, and unhandled HTML errors use Portuguese guidance without stack traces or server paths. Existing session cookies, CSRF, same-origin/Host checks, private/no-store responses, CSP, frame denial, nosniff and loopback defaults remain enforced.

`./scripts/test-local.sh --offline --console=plain` completed in **50 seconds**: **338 Java unit/MVC, 132 real PostgreSQL/Flyway/HTTP integration, 18 Python training and 12 catalog collector tests**, all passing with zero failures, errors or skips. The executable JAR was generated. New regressions cover metadata identity, combined filters and exact counts, missing metadata, invalid IDs, filter retention, keyboard navigation, private response headers and real HTTP error rendering. Existing critical import/reconciliation, recommendation, training and export/recovery scenarios remain covered.

The release review maps all MUST requirements and applicable acceptance criteria to the test suites. CA-16/CA-17 remain inapplicable because personal subscription management/filtering is outside this MVP. Source availability is optional at runtime: provider coverage, source limits, missing metadata and model insufficiency remain explicit. No universal catalog coverage or general recommendation-quality improvement is claimed.

The packaged JAR also started in a clean temporary directory against an empty PostgreSQL database in **5.5 seconds**, with no application source files, `.env`, provider key or working Python executable. Twelve main routes, default-disabled automatic learning, cookies, CSRF rejection and Portuguese HTML errors were checked over real HTTP. Browser verification covered keyboard focus/skip navigation, combined filters, pagination, metadata links, local recommendations, model/import/data pages and error recovery at desktop and **390 px** widths. Mobile tables scroll within their container and keep dates/years readable.

The FSD performance protocol used **10,000 synthetic movies, 50,000 viewing events, 6,667 ratings, 5,100 metadata records and 100 independent candidates**. Each common route received **100 warmups and 1,000 measured complete HTTP responses**, including SQL and server rendering. P95 uses rank `ceil(0.95*n)`; no slow samples were removed. The history query aggregates events before metadata joins and includes only active filter clauses, with all values bound as JDBC parameters.

| Query | P50 | P95 | Maximum | Errors |
|---|---|---|---|---|
| History | 40.384 ms | **44.903 ms** | 62.989 ms | 0 |
| Movie detail | 7.391 ms | **10.740 ms** | 34.048 ms | 0 |
| Combined history filters | 4.102 ms | **6.002 ms** | 13.409 ms | 0 |

All three P95 values satisfy the **200 ms local-history target**. The host used an i7-9700, about 32 GiB RAM, Linux, JDK 25.0.5.1, Boot 4.1.2 and a 256–512 MiB Java heap. Docker had eight CPUs/about 8 GB RAM; PostgreSQL 18.3 used disposable tmpfs, 128 MB shared buffers and 4 MB work memory. These are warm-cache synthetic measurements, not a guarantee on another installation. Statement statistics recorded two domain SELECTs per history/filter request and nine per detail request, independent of session count; transaction/control statements are separate.

Separate one-shot checks measured **0.781 seconds** for ranking 100 candidates and **4.763 seconds** for staging a 50,000-row fictional Netflix CSV. Reupload returned the same batch and created no viewings. These operations do not share the 200 ms history target. The normal movie/viewing/rating form flow also completed over HTTP. All test databases, temporary application processes and browser tabs were removed after verification; the personal installation was preserved.

No new dependency, migration or application cache was added. External live-source and volume/dump-recovery checks were not repeated: adapters, schema and write paths are unchanged and their prior approved evidence remains applicable. The current suite does repeat portable recovery and safe reimport tests. The final change after the 500-test run was one CSS width rule, checked in the browser and repackaged into the verified JAR.


## Personal data export and recovery — M4.0

Open **Controle de dados** at [the local data page](http://127.0.0.1:8080/data). **Baixar exportação pessoal** downloads UTF-8 JSON with format `streaming-history-export/v1`, application/schema versions, export time, explicit collections and counts. The read-only `REPEATABLE READ` transaction captures one consistent snapshot, without provider requests or Python. Downloads and preview pages use private/no-store responses.

The portable file preserves local movie UUIDs and personal fields, platforms, manual command receipts (including deleted sessions), all viewing dates/times/offsets/precision, integer `score_tenths` ratings (zero is valid), revisions, dismissed and interested movies, external identities, Netflix scopes/batches/items and active/suppressed provenance. Only structured Wikidata metadata associated with those movies or interests is included, under [Wikidata’s CC0 policy](https://www.wikidata.org/wiki/Wikidata:Licensing), checked again on 23 December 2026. Original source fields needed for reconciliation remain private in the file. No uploaded source file, filename, secret, absolute server path, availability offer/cache, discovery pool, model artifact, training dataset or automatic-learning consent is exported. Metadata keeps its original fetch/expiry dates; missing metadata remains missing. The limit is **50,000,000 bytes and 100,000 records per collection**; use the full database backup for larger installations.

To recover into a separate empty installation:

1. Start the same application/schema version against a new PostgreSQL database. Keep automatic learning disabled. A populated catalog/cache also makes the destination occupied.
2. Choose the export on **Controle de dados**, then **Validar e ver prévia**. The application checks the version, strict JSON/UTF-8, types, fields, UUIDs, dates, rating ranges, states, counts, unique keys and references without writing. One preview is held in the current server session for ten minutes; its SHA-256 binds confirmation to the exact uploaded bytes. The filename is never used as a server path.
3. Review the collection counts and explicitly confirm. Confirmation requires the same session, current preview/hash, checkbox and CSRF token. The server revalidates the retained bytes, obtains exclusive native write locks on every domain/cache table, checks emptiness again, and inserts everything in one transaction with constraints enabled. Busy or occupied destinations return **409**; invalid data returns **422**. Existing records are never deleted or merged. Failure rolls the whole restore back.
4. Open the local history and import reports. `PROCESSING` batches become `INTERRUPTED`; confirmed items stay confirmed, and remaining work can be resumed explicitly. Reuploading known bytes finds the restored batch; reordered/changed files still require the existing overlap review, with suppressed receipts preserved.

No catalog account or Python is needed to recover personal data. The content baseline can use the restored CC0 metadata; the discovery pool must be refreshed explicitly. Automatic learning stays disabled and the model is absent until a separate reviewed action. Export/restore does not modify the installation currently used for personal viewing history.

### Full PostgreSQL backup

A portable export and a complete database backup serve different purposes. The full backup includes schema, caches, learning settings and the private active-model copy. Keep both outside Git, restrict file permissions, and copy the backup to another device you control. Make a manual backup before migrations and after important imports; no schedule, retention policy or recovery-time guarantee is configured. PostgreSQL roles and external configuration such as `.env` need separate private handling.

The commands below use the configured local Compose service, PostgreSQL **18.3** tools from its container, and the role/database inside that container. They follow the [PostgreSQL dump/recovery procedure](https://www.postgresql.org/docs/18/backup-dump.html). Run them from the project root; the dump name is deliberately new and `noclobber` prevents replacing an existing copy.

```bash
umask 077
mkdir -p backups
backup_file="backups/streaming-history-$(date -u +%Y%m%dT%H%M%SZ).dump"
(set -o noclobber; docker compose exec -T db sh -c \
  'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=custom' > "$backup_file")
```

Check that the dump command succeeded before retaining the copy. A failed command can leave a partial file: a file existing by itself does not prove a valid backup. For a recovery rehearsal, create a **new database name** (the command fails if it already exists), then restore there. Keep the application connected to its original database during this rehearsal:

```bash
recovery_database="streaming_history_recovery_$(date -u +%Y%m%dT%H%M%SZ)"
docker compose exec -T db sh -c \
  'exec createdb -U "$POSTGRES_USER" --template=template0 "$1"' sh "$recovery_database"
docker compose exec -T db sh -c \
  'exec pg_restore -U "$POSTGRES_USER" -d "$1" --single-transaction --exit-on-error --no-owner --no-privileges' \
  sh "$recovery_database" < "$backup_file"
docker compose exec -T db sh -c \
  'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$1" -c "SELECT count(*) AS viewings FROM viewing_event; SELECT count(*) AS ratings FROM personal_rating; SELECT count(*) AS receipts FROM source_record;"' \
  sh "$recovery_database"
```

Compare personal collection counts, UUIDs, temporal fields, ratings, feedback and provenance with the source before considering recovery verified. Do not redirect the application to a recovery database until its contents and private configuration have been reviewed. `--no-owner --no-privileges` restores objects under the selected local role; it does not restore the original role/grant configuration. The existing `scripts/test-persistence.sh` now also performs a custom dump/restore into a separate disposable database, compares all eighteen collections byte for byte, confirms the source is unchanged, and removes only its test resources. A Docker volume alone is not a backup.

### M4.0 validation

`./scripts/test-local.sh --offline --console=plain` passed **492 tests** in 49 seconds: 332 Java unit/MVC, 130 real PostgreSQL integration, 18 Python training and 12 catalog collector tests, with zero failures, errors or skipped tests. M4 checks cover strict validation, zero ratings and every temporal precision, exact personal collection round trips, retained commands/feedback/interests/pending imports/suppression, safe reimport, interrupted-batch resumption, occupied/cache/model/consent refusal, rollback after writes, concurrent write exclusion, a consistent read snapshot and real HTTP/CSRF preview/confirmation. Sub-microsecond input is refused rather than silently rounded by PostgreSQL.

`./scripts/test-persistence.sh` passed container `force-recreate`, `down`/`up`, and a PostgreSQL 18.3 custom dump/restore into a separate disposable database. All eighteen collection snapshots matched byte for byte; the source remained unchanged and test resources were removed. The JAR’s 161 compiled classes/resources match the build. Only fictional fixtures and disposable databases were used. Provider adapters did not change, so live-provider checks were not repeated. No test browser tab existed at completion, and no personal application/database restart was performed. The author approved these tests and authorized GitHub publication and local synchronization on 23 December 2026.

## Technology stack

| Component | Pinned version or configuration |
|---|---|
| Java | Toolchain 25 |
| Spring Boot | 4.1.2; BOM-managed Spring, JPA, Flyway, and test dependencies |
| Gradle | Wrapper 9.8.2, BIN distribution, official SHA-256 checksums |
| Database | PostgreSQL 18.3 in Docker Compose; persistent local database and isolated disposable test database |
| User interface | Progressive Angular 22.3.4 / TypeScript 6.0.3 start page; existing Spring MVC/Thymeleaf workflows |
| Frontend build | Angular CLI/build 22.3.2; Node 22.23.4, npm 10+; committed npm lockfile |
| Database migrations | Flyway with PostgreSQL support; Hibernate set to `validate` |
| Testing | JUnit Jupiter, Spring MVC Test, Spring Security Test, real PostgreSQL and Playwright 1.58.2 / isolated Chromium |
| Offline model training | Python 3.12+ (verified with 3.12.16), scikit-learn 1.10.0; exact numerical dependencies in `training/requirements.txt` |

The application uses one local personal profile. It listens on `127.0.0.1:8080`, validates Host and Origin, keeps CSRF protection enabled, and applies security headers. Local access does not require login. Network access requires a separate authentication and transport security milestone.

Dependencies use the pinned Spring Boot BOM. Version upgrades will be evaluated in subsequent milestones with the relevant tests.

## Prerequisites

- JDK 25 available through `java` and `javac`, or configured through `JAVA_HOME`.
- Docker with Docker Compose and a running, accessible daemon.
- For source builds: Node 22.23.4 (compatible range: 22.22.3 or newer within Node 22) and npm 10+. The version is also in `frontend/.nvmrc`. Running an already built JAR needs neither Node nor npm.
- Internet access for the first Wrapper run, missing dependencies, and the PostgreSQL image.
- Bash and Python 3 for the disposable local test workflow.
- For offline model training and the full `check`: an isolated Python environment installed as described below. Running the Java application does not require it.
- For `check`/browser tests: Playwright's isolated Chromium, installed with `npm run test:install` from `frontend/` after `npm ci`; Linux may also need the browser's system dependencies (`npx playwright install --with-deps chromium` on supported hosts).

A global Gradle installation and a native PostgreSQL installation are not required. The Java application runs on the host; only the database runs in Docker.

## Run locally

From the project root:

```bash
cp .env.example .env
```

Set a private `DB_PASSWORD` in `.env`. Leave `DB_USERNAME=streaming_history` for a new installation. The Compose database name is `streaming_history`. If port 5432 is already occupied, change `DB_PORT` and the port in `DB_URL` together. Keep `.env` out of Git. Use values compatible with both shell and Compose dotenv syntax, quoting the password when needed.

Start the database, then load the same variables for Spring Boot (which does not automatically read `.env`):

```bash
docker compose up -d --wait
set -a
source .env
set +a
./gradlew bootRun
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). PostgreSQL and the application listen only on loopback. Flyway applies V1 (movie identities), V2 (viewing history), V3 (personal ratings), V4 (Wikidata metadata, external identities, and a display view), V5 (Netflix profile scopes, batches, and staged items), V6 (reconciliation states, provenance, and deletion suppression), V7 (candidate membership, refresh state, and the feedback exclusion table), V8 (separate BR availability cache), V9 (a single explicitly activated model with its exact bytes, checksum and activation time), V10 (interest in recommendations by model version), V11 (explicitly unknown viewing dates), and V12 (persistent authorization for automatic learning). V1–V11 remain unchanged. The additive upgrades preserve personal/catalog data and the active artifact. Startup resumes automatic learning when its saved authorization is enabled; it does not fetch external data. Use a dedicated database.

The named `postgres_data` volume preserves data across `docker compose down` and subsequent startup. It is not a backup. Changing initialization credentials does not change passwords in an existing volume; use the current database credentials. Existing native PostgreSQL data is not automatically moved into Docker. Do not delete an existing database or volume to switch runtimes.

Stop the local database while keeping its data:

```bash
docker compose down
```

To package and run the application with the same environment variables loaded:

```bash
./gradlew bootJar
java -jar build/libs/streaming-history.jar
```

Packaging alone does not run the test suite. Gradle runs `npm ci` and the production Angular build as needed, then packages generated assets inside the JAR. Bundles and `node_modules` are ignored; they are never copied into `src/`. Dependency installation may require network access even when Gradle itself is invoked with `--offline`.

## Tests

Prepare the isolated Python environment below, then run tests that do not require a real database or HTTP server. Java tests also generate fictional Python Ridge predictions to verify cross-language parity:

```bash
./gradlew test
```

For the full check with a disposable PostgreSQL database:

```bash
python3 -m venv .venv-training
.venv-training/bin/python -m pip install -r training/requirements.txt
cd frontend
npm ci
npm run test:install
cd ..
./scripts/test-local.sh
```

`test` and `integrationTest` depend on `modelParityFixture`, which generates a fictional model and predictions in ignored `build/model-parity.json`. No generated model is checked into Git. `check` also runs the offline Python training tests and `frontendTest` with fictional fixtures. The browser suite serves the actual production bundle from a disposable local fixture server with the same strict CSP; separate Spring/PostgreSQL tests verify the real HTTP shell, assets, JSON and transaction behavior. CI installs the same pinned dependencies and Chromium in its isolated environment. To use another prepared Python environment, pass `-PtrainingPython=/absolute/path/to/python` to Gradle. Missing dependencies fail the check rather than skipping it. Run only the Python training checks with `./gradlew trainingTest`; run only the frontend build/browser tests with `./gradlew frontendTest`. Java application runtime does not require Python or Node.

The script uses `compose.test.yaml`, a unique Compose project, a random private password, a loopback port assigned by Docker, and temporary database storage. It runs `clean check bootJar`, then removes only that test project. It does not load your personal `.env` or attach the application data volume. Docker daemon access is required; a failure exits before Gradle runs. The `check` task requires integration test variables and never silently skips database tests.

Alternatively, use an **exclusive test PostgreSQL database**, empty on the first run, and set `TEST_DB_URL`, `TEST_DB_USERNAME`, and `TEST_DB_PASSWORD` before running `./gradlew check`. Never point this workflow at your personal application database.

Gradle reports after a complete run:

- `build/reports/tests/test/index.html`
- `build/reports/tests/integrationTest/index.html`
- `frontend/playwright-report/index.html` (does not open a browser tab automatically)

### M3A.3 validation — 22 December 2026

`./scripts/test-local.sh --offline --console=plain` completed with **BUILD SUCCESSFUL** in 34 seconds: **444 tests passed** (310 Java unit/MVC, 110 real PostgreSQL integration, 12 Python training and 12 catalog collector tests), with zero failures, errors or skipped tests. The executable JAR was generated and checked against the current classes/resources. Disposable database/container/network resources were removed.

New checks verify predictions against actual Python Ridge with absolute tolerance `1e-9`, known/unknown/duplicate/missing features, deterministic ties, exact contributions, schema/checksum/numerical limits, explicit review, fixture refusal, durable activation, invalid/stale replacement preservation, rollback after a real write, current-input fallback, immediate exclusions, consistent concurrent reads, V8→V9 upgrades, CSRF/Origin protection, escaped output and real HTTP multipart activation. `./scripts/test-persistence.sh` also passed container recreation and `down/up`, preserving exact model bytes, checksum and activation time alongside the earlier fixtures; its disposable volume/container/network were removed.

Only fictional fixtures and isolated databases were used for this validation. Personal labels were not inspected, and no personal model was trained or activated at that stage. The personal application was subsequently started with this version and its additive V9 migration on 23 December, after a verified backup, for the experiment below. External adapters were unchanged, so live-provider checks were not repeated. The author approved these tests and authorized GitHub publication and local Git synchronization on 22 December 2026.

### Personal experiment — 23 December 2026

The first personal offline experiment completed using the existing snapshot export, Java baseline preparation and Python Ridge CLI. Its private artifact and checksum were verified; it remains inactive. Validation selected the regularization parameter, and the held-out test compared rating error against the training-mean predictor. The same frozen experiment was repeated after creating the required private `models/` parent directory; no data or parameters were changed in response to test results. Exact personal counts and metrics remain local. The empty candidate pool prevents any claim about improved discovery, and ratings without usable metadata were excluded from supervised training.

The requested catalog cleanup was also completed using verified [country of origin (P495)](https://www.wikidata.org/wiki/Property:P495) for India, including confirmed co-productions. Unknown countries were retained. Before applying the transaction, the current backup was restored into an isolated database, the removal and rollback were verified, and a changed-rating check proved that concurrent personal changes cancel the operation. All personal ratings and other movies were preserved. Evidence and removal IDs remain private for future imports; this operation does not add an automatic country filter. The requested temporary resume note was removed after reading it. No additional calls were made to the exhausted streaming source, and no personal data or generated artifacts belong in Git.

### M3A.2 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL** in 32 seconds: **375 tests passed** (267 Java unit/MVC, 96 real PostgreSQL integration, and 12 Python training tests), with zero failures, errors or skipped tests. The executable JAR contains the current offline exporter; the disposable database/container/network were removed. New checks cover the real Java baseline, shared fictional fixture, training-only labels/vocabulary, zero and invalid labels, deterministic selection/ties, normalized known features, unknown/missing features, actual Ridge fits, finite JSON, input tampering/duplicate keys, private permissions, failed-write cleanup, checksum, empty candidate pools and refusal to overwrite an experiment.

The documented Gradle export and Python CLI also completed on the frozen **fictional** fixture: six training works, two validation and two test works. Validation MAE was approximately **2.7248** for Ridge versus **5.0000** for the training mean; test MAE was **5.1138** versus **6.6667**. These are fixture measurements only, not evidence about personal taste or discovery quality. The private artifact checksum passed and its status remains inactive. The inspected local installation had zero movies/ratings at that stage, so personal training was not run. Java inference/activation was deferred to M3A.3 at that point; its current implementation is described below. No external client, migration or application database-write path changed; separate volume-persistence and live-provider checks were not repeated. The author approved these tests and authorized GitHub publication and local Git synchronization on 22 December 2026.

### M3A.1 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL** in 26 seconds: **358 tests passed** (262 unit/MVC and 96 real PostgreSQL integration tests), with zero failures, errors, or skipped tests. Thirteen new unit/MVC cases and four integration cases verify zero/null labels, missing identity/metadata/features, disjoint deterministic partitions, canonical input fingerprints, held-out-label isolation from training checks, private JSON fields, structural blockers, CSRF/origin protection, safe database failures, real session-based HTTP downloads, unchanged database records, next-request input changes, and a consistent read-only snapshot during concurrent commits. The executable JAR includes the new classes and byte-identical current templates; the isolated test container/network were removed.

Only fictional fixtures were used. Personal labels and their statistical sufficiency have not been inspected; this result proves data preparation, not personal training or recommendation quality. No external client, schema, or write path changed, so live source checks and the separate volume-recreation test were not repeated. No model was trained, activated, or published. The author approved these tests and authorized publication and local Git synchronization on 21 December 2026.

### M3A.0 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL** in 33 seconds: **341 tests passed** (249 unit/MVC and 92 real PostgreSQL integration tests), with zero failures, errors, or skipped tests. The run built the executable JAR and removed the isolated test container/network. New coverage includes exact Wikidata/IMDb identity, BR-only modalities, missing regions, invalid/oversized responses, credential-safe errors, unsafe links, source pauses and `Retry-After`, configuration absence, cache TTL/offer expiry, preserved snapshots after failure, HTML and fragment responses, CSRF/origin checks, real session-based HTTP, and V7→V8 upgrades that preserve personal records. Earlier migration tests remain covered.

`./scripts/test-persistence.sh` passed `--force-recreate` and `down`/`up`, preserving the same named volume and byte-identical snapshots, including normalized BR availability, source, timestamps, and a failed refresh alongside the earlier fixtures. Its disposable container/network/volume were removed. The JAR includes V8, both availability templates, and the local JavaScript. A separate JavaScript syntax check and six assert-based UI self-checks passed (success, HTTP error, network error, invalid fragment, disabled button, and unrelated form); these do not constitute a visual browser test. Only fictional fixtures and isolated databases were used.

A separate public identity smoke test passed in 3 seconds, verifying Wikidata Q47703 → IMDb tt0068646. After the author configured the private direct API key locally, `./gradlew --offline availabilitySmokeTest` passed in **4 seconds**, verifying the public film’s Wikidata/IMDb identity and at least one real BR offer through the production adapter. This authenticated test is excluded from the deterministic suite and CI; normal tests need no credentials. No personal history was sent, and the key was not printed or committed. This confirms a real regional response, without claiming universal coverage. The author approved these results and authorized publication and local Git synchronization on 21 December 2026.

### M3.2 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL** in 23 seconds: **294 tests passed** (208 unit/MVC and 86 real PostgreSQL integration tests), with zero failures, errors, or skipped tests. The run built the executable JAR and removed its disposable PostgreSQL container/network. New cases cover marking and undo, immediate eligibility changes, preserved zero ratings and viewings, unchanged profile evidence, version validation, stale/replayed forms, concurrent marking and undo, a failure after writing feedback that rolls back the new identity and feedback, unknown IDs, pagination beyond the current pool, escaped titles, CSRF/origin checks, and real HTTP forms. Feedback operations also pass with the external source disabled.

`./scripts/test-persistence.sh` passed both `--force-recreate` and `down`/`up`, preserving the same named volume and byte-identical snapshots, including feedback, movie revisions, and earlier fixtures. Its disposable container, network, and volume were removed. Only fictional fixtures and isolated databases were used. The JAR contains both current recommendation templates. The external client was unchanged, so the live Wikidata smoke tests were not repeated. The author approved these results and authorized publication and local Git synchronization on 21 December 2026.

### M3.1 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL** in 24 seconds: **281 tests passed** (202 unit/MVC and 79 real PostgreSQL integration tests), with zero failures, errors, or skipped tests. The run built the executable JAR and removed its disposable PostgreSQL container/network. Fixtures cover the general baseline and `u=0` comparison on the same candidates, signed/zero/missing ratings, saturated repetition, per-event recency, feature normalization and missing metadata, exact explanation contributions, deterministic ties, and honest general/insufficient/empty states. MVC checks cover escaped evidence, real reasons, and existing CSRF protection. Database tests verify rating-only evidence, no writes or HTTP during ranking, next-request rating/event/metadata/feedback changes, and a read-only `REPEATABLE READ` snapshot that stays consistent while another transaction commits a rating and viewing.

Only fictional fixtures and the isolated test database were used. Schema, persistence writes, and the external client were unchanged, so the separate persistence and live-source smoke checks were not repeated. The author approved these results and authorized publication and local Git synchronization on 21 December 2026.

### M3.0 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL**: **263 tests passed** (189 unit/MVC and 74 PostgreSQL integration tests), with zero failures, errors, or skipped tests. The final run built the JAR with V7 and removed its disposable PostgreSQL container/network. Tests cover independent candidates without creating personal data, identity-based exclusions for all viewing completions/imported events, rating-only and homonym eligibility, feedback exclusion, next-read deletion/correction, unresolved imports, local-only reads, bounded discovery and duplicate IDs, atomic replacement/rollback, partial source failure, genuine empty success, cooldown/concurrent refresh, real HTTP/CSRF, escaped metadata, and V6→V7 upgrades preserving personal records and provenance.

The separate `./gradlew --offline test catalogSmokeTest` run also passed all **189 unit/MVC tests and two real Wikidata smoke tests**, including public discovery. The real source exposed two issues that are now covered by passing regressions: full details for twenty movies could exceed the existing 2 MB limit, so entity reads use batches of five; some source films lack titles in the supported languages and are omitted from collective results. Source limits, strict individual details, timeouts, and `Retry-After` remain enforced. This external verification is separate from the deterministic suite and does not use personal history.

`./scripts/test-persistence.sh` passed both `--force-recreate` and `down`/`up`, preserving the named volume and byte-identical snapshots, including an independent candidate, refresh success/failure state, feedback exclusion, and the earlier personal/import fixtures. Disposable resources were removed. No personal database or real CSV was used. The author approved these tests and authorized publication and local Git synchronization on 21 December 2026.

### M2.2 validation — 21 December 2026

`./scripts/test-local.sh --offline` completed with **BUILD SUCCESSFUL**: **235 tests passed** (171 unit/MVC and 64 PostgreSQL integration tests), with zero failures, errors, or skipped tests. The run built the JAR and removed its disposable database/container/network. Tests cover human selection between homonyms, duplicate groups and reordered files, legitimate same-day sessions, manual overlaps, exact temporal precision, preserved ratings, corrected/reassigned shared evidence, orphan decisions, suppression and explicit recreation, provenance deletion, stale/concurrent forms, rollback immediately before commit, recovery after commit, exclusive worker locking, asynchronous processing, sanitized failure/resume, pagination, and V5→V6 upgrades.

`./scripts/test-persistence.sh` also passed: both `--force-recreate` and `down`/`up` preserved the same named volume and byte-identical snapshots, including active and suppressed provenance and all earlier personal/staging fixtures. Its disposable container, network, and volume were removed. No personal database or real viewing-history CSV was used. The executable JAR contains V6, the worker, and the current review templates. The author approved these tests and authorized publication and local Git synchronization on 21 December 2026.

### M2.1 validation — 18 December 2026

`./scripts/test-local.sh` completed with **BUILD SUCCESSFUL**: **209 tests passed** (164 unit/MVC and 45 PostgreSQL integration tests), with zero failures, errors, or skipped tests. The run built the JAR and removed its disposable database/container/network. Tests cover mixed CSV records, byte/record/title limits, UTF-8 and strict quoting, date precision, escaped output, CSRF, real HTTP multipart upload and localized HTTP 413, atomic rollback across JDBC chunks, concurrent reuploads, pagination, and V4→V5 upgrades preserving existing personal data.

`./scripts/test-persistence.sh` also passed: container recreation and `down`/`up` preserved the same named volume and byte-identical snapshots, including profile scope, batch, waiting/rejected items, original values, date precision, unknown completion, history, ratings, and catalog identity. Only disposable test resources were removed. No personal database or original viewing-history CSV was used. The author approved these tests and authorized publication.

### M1.3 validation — 18 December 2026

The author reported **BUILD SUCCESSFUL** after the final `./gradlew test catalogSmokeTest`. Fresh XML reports from 21:46 (America/Sao_Paulo) confirm **119 unit/MVC tests and one real Wikidata smoke test passed**, with zero failures, errors, or skipped tests. The smoke test retrieves Metropolis (Q151599), verifies its 1927 publication year and direction, and executes a public title search using the current Java client.

The earlier complete local workflow passed all **36 PostgreSQL integration tests**, including migration upgrades, concurrent association, independent history/ratings, cache revision protection, and outage behavior. The separate persistence script passed both `--force-recreate` and `down`/`up`, preserving the same named volume and identical snapshots of the movie, three viewings, zero rating, metadata, and external identity. Its disposable container, network, and volume were removed. These results cover **156 passing tests across the recorded runs**, plus the separate persistence scenarios; they are not presented as one combined Gradle execution.

Interactive search/detail calls omit `maxlag`, as permitted by MediaWiki's [maxlag guidance](https://www.mediawiki.org/wiki/Manual:Maxlag_parameter). Future noninteractive jobs must use `maxlag=5`. Serial calls, timeouts, body limits, HTTP 429 handling, and every provider `Retry-After` remain enforced and tested. The prior live failure identified `maxlag`; the corrected client then passed the real source check. Known error codes have sanitized Portuguese messages, without exposing the raw response body.

To reproduce verification:

```bash
./scripts/test-local.sh
./scripts/test-persistence.sh
./gradlew catalogSmokeTest
```

`catalogSmokeTest` uses public metadata without credentials or personal history. It is separate from routine `test`/`check` and CI, keeping those checks independent of Wikidata availability. Its report is `build/reports/tests/catalogSmokeTest/index.html`. That M1.3 CI ran 155 unit/integration cases and the persistence scenarios. Current M2.1 verification is recorded separately above.

### M1.2 validation — 18 December 2026

The author ran the complete local workflow and reported **BUILD SUCCESSFUL**. Fresh Gradle XML reports from 20:41–20:42 (America/Sao_Paulo) were inspected: **112 tests passed**, with zero failures, errors, or skipped tests.

| Test suite | Passed |
|---|---:|
| Local Host/Origin filter | 23 |
| History domain validation | 17 |
| History/rating MVC pages, forms, security, and escaping | 7 |
| Landing page, security headers, and CSRF | 6 |
| Exact personal rating parsing, display, and validation | 31 |
| Foundation: PostgreSQL, Flyway, and real HTTP startup | 4 |
| History: persistence, filters, concurrency, versions, pagination, and migrations | 11 |
| Personal ratings: lifecycle, rejection, concurrency, independent events, filters, MVC, constraints, and migration | 13 |
| **Total** | **112** |

Integration logs confirm PostgreSQL 18.3, V1/V2/V3 on an empty database, upgrades preserving existing data, repeated migration without changes, and loopback HTTP startup. The rating tests exercise four concurrent mutation scenarios, stale forms after removal/recreation, zero versus absence, filtering/pagination, and rejection without losing the previous score. The generated JAR was inspected and contains the rating classes, templates, and V3 migration (Java 25, Spring Boot 4.1.2, version `0.1.0-SNAPSHOT`).

An earlier isolated launcher passed all 84 unit/MVC tests; supplementary PostgreSQL single-user checks also passed. The complete Gradle run above now validates M1.2. The agent's Gradle/Docker restrictions remain environment limitations and do not invalidate the author's execution. The separate container-recreation check with the new zero-rating fixture will also run in hosted CI; its result is reported separately from the 112 Gradle tests.

### Previous milestone validation — M1.1, 18 December 2026

The author ran `./scripts/test-local.sh`: **BUILD SUCCESSFUL in 16s**, nine tasks executed. Fresh Gradle XML reports were inspected: **65 tests passed**, with zero failures, errors, or skipped tests.

| Test suite | Passed |
|---|---:|
| Local Host/Origin filter | 23 |
| History domain validation | 17 |
| History MVC pages/forms, security, and escaping | 4 |
| Landing page, security headers, and CSRF | 6 |
| Foundation: PostgreSQL, Flyway, and real HTTP startup | 4 |
| History: persistence, filters, concurrency, versions, pagination, and migrations | 11 |
| **Total** | **65** |

The run used a disposable PostgreSQL 18.3 container through Compose. Integration logs confirm V1/V2 applied to an empty database, a separate V1-to-V2 upgrade preserving existing movies, repeated migrations without changes, and real loopback HTTP startup. The test Compose container and network were removed after the build.

The generated `build/libs/streaming-history.jar` was inspected: Java 25, Spring Boot 4.1.2, version `0.1.0-SNAPSHOT`, history classes, templates, and V2 migration are present. Both Compose files also passed configuration validation. The isolated JUnit/SQL checks from the restricted implementation environment are supplementary; the full Gradle run above validates M1.1.

A separate persistence check uses the actual `compose.yaml` under a unique project name, private generated credentials, and its own named volume:

```bash
./scripts/test-persistence.sh
```

It seeds one fictional movie, a personal zero rating, three viewings with different temporal precision, fictional catalog metadata/external identity, and a Netflix batch with waiting, rejected, linked and duplicate items plus active and suppressed provenance. M3.0 adds an independent fictional candidate, refresh success/failure state, and feedback exclusion. M3A.0 adds normalized BR availability and a preserved snapshot after a failed refresh. The script recreates the container with `--force-recreate`, then repeats with `down`/`up`. It requires new container IDs, the same named volume, and byte-identical snapshots of all fixture records, including the rating, versions, null times, platform, and command identity. Cleanup removes only the isolated test project's resources. CI runs this check after the Gradle suite. It applies V1–V12 directly with `psql`; Flyway behavior is covered by the integration suite. No personal database is accessed. Hosted CI results are available through [GitHub Actions](https://github.com/Mayezer/streaming_history/actions).

## Netflix CSV source contract — M2.0

The author supplied a viewing-history CSV and confirmed its two-digit years mean **2000–2099**. The inspected layout uses UTF-8 without a BOM, LF record endings, a comma delimiter, and the exact ordered header `Title,Date`. Quoted titles can contain commas; CSV quotes must be parsed correctly. Dates use **month/day/two-digit-year**, with one or two digits for month and day: `1/2/26` means **2 January 2026**. Convert the year explicitly as `2000 + YY`; do not use a library's moving or fixed century cutoff. This is the contract selected for this export, not a guarantee for every Netflix account or locale.

The parser enforces the agreed initial limits: **10 MiB per file**, **50,000 data records**, and **500 characters per source title**. The header is excluded from the record count. A title containing only whitespace, a missing date, or an invalid calendar date remains a visible rejected item. The original title is preserved before trimming it for future matching. A wrong header, malformed CSV, invalid UTF-8, unexpected column count, or exceeded file/record limit fails the whole upload before any batch is published. A header-only or empty file is rejected. LF and CRLF records, quoted line breaks, and a final record without a newline are covered by tests; BOM, bare CR record separators, and NUL characters are rejected. Filenames and Content-Type do not determine validity.

The file has no event ID, account/profile identifier, time, UTC offset, media type, or completion evidence. The upload explicitly selects an immutable local profile scope. Staged records retain date-only precision and unknown completion; the Netflix platform label follows the selected source. A title never proves a film's identity or distinguishes it from an episode. Textual matches and possible overlaps require review; repeated title/date pairs must not be silently merged or counted as separate sessions. Those decisions use the M2.2 review workflow below.

The [fictional contract fixture](src/test/resources/imports/netflix-viewing-history.csv) covers commas, escaped quotes, accents, surrounding whitespace, date ambiguity, the explicit century rule, an episodic title, a repeated title/date pair, and invalid or missing fields. It deliberately includes invalid records and cases absent from the supplied export. M2.0 used Python standard-library CSV/calendar checks for source inspection. M2.1 Java parser and PostgreSQL tests use this same fictional fixture: ten items, seven waiting for reconciliation and three rejected. The original export and its private inspection statistics remain local and excluded from Git. No viewing, rating, or database record was created by the inspection.

Netflix documents CSV downloads under **Account → Profiles → select a profile → Viewing activity → Download all** in its [official viewing-history help](https://help.netflix.com/pt/node/101917). That article does not specify the CSV schema or date convention; the contract above comes from the supplied file and the author's explicit century decision, inspected on 18 December 2026.

## Prepare a Netflix CSV — M2.1

1. Open **Importações**, select **Netflix CSV**, and choose an existing local profile code or enter a new code and confirm its creation. Codes use 1–100 ASCII letters, digits, hyphens, or underscores, starting with a letter or digit. Use the same immutable code for the same Netflix profile; do not use an email address.
2. Select the CSV and click **Preparar lote**. The application validates the complete file before saving the batch and all items in one transaction. Invalid field values remain rejected items; malformed CSV or exceeded limits leave no partial batch.
3. Review the saved report. It preserves original title/date text, record number, interpreted date, item state, and rejection reasons. Reports and batch lists use pages of 25. CSV record numbers include the header; quoted titles can span physical lines.
4. Repeating the same bytes for the same source/profile returns the existing complete batch, including simultaneous submissions. Changed files and other profiles remain separate batches. This file-level identity does not prove that records represent distinct viewing sessions.

Before reconciliation, the summary is derived from stored items: **total = waiting + rejected**, with zero added, linked, confirmed duplicates, ignored, or pending decisions in this stage. Valid-looking films, episodes, and repeated records all await reconciliation. No catalog request receives the CSV, and no original filename or full upload is retained; only the original field text needed for review and the file hash are stored. Servlet upload temporaries are removed by the request lifecycle. The CSV parser still enforces 10 MiB per file. The shared servlet envelope allows 50 MiB per file and 51 MiB per request for the M4 portable recovery flow; each upload service enforces its own smaller limit where applicable.

The multipart form uses Spring Security's [documented CSRF token in the form action](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html#csrf-multipart), so server-rendered uploads work without JavaScript or disabling CSRF. Keep the application on loopback as configured. Continue with reconciliation below to review identities and possible overlaps before recording consumption.

## Reconcile a Netflix batch — M2.2

1. Open its report and choose **Processar / retomar pendências**. One in-process worker analyzes waiting items, with a PostgreSQL session lock excluding another worker and a transaction per item. Refresh the report for progress. A restart marks abandoned processing as interrupted; resume keeps all committed decisions. Errors preserve confirmed items and show a sanitized retry message.
2. Choose **Revisar** on an item. Search local movies, compare years and confirm the work. Add a missing film through the existing Wikidata catalog or manual registration, then return. Text matches only suggest candidates: even one matching title requires your choice. Episodes and unknown media types stay pending until explicitly ignored or identified as a film.
3. Inspect same-day events and provenance with matching original fields in this profile. Lists have pages of 25. Confirm **a distinct new session**, link an existing event, or confirm the same provenance as a duplicate. Reordered or changed files still require overlap review. Platform differences never prove different sessions. Confirming a duplicate of a suppressed provenance keeps its deletion.
4. New events preserve Netflix, date-only precision, unknown completion, and empty time/offset/instant fields. Linking an existing event preserves its date/time precision, platform, completion and ratings. Linking requires the reviewed date to agree; correct the staged entry explicitly when necessary. Every decision requires a confirmation and checked versions; stale or replayed forms return HTTP 409 without another event.
5. Correct rejected or unresolved title/date fields without replacing the originals. Ignoring requires a reason. The report derives disjoint counters from saved items: **total = waiting + pending decisions + added + linked + confirmed duplicates + rejected + ignored**. Pending choices prevent a completed state; rejected or ignored items produce completion with issues. Item counters describe import decisions, while history counts events that still exist.
6. Review confirmed provenance to correct the **whole event's movie**, preserving event identity, date and all its evidence. Ratings stay on their original movies. Alternatively, detach only that provenance to an existing event or an explicitly distinct new session; all items sharing the receipt follow its corrected link. Other evidence remains on the previous event. If an imported event loses its last evidence, explicitly keep it as manual confirmation or remove it; neither choice is implicit.
7. Deleting a viewing suppresses every attached provenance, leaving only scope, original-field fingerprint, IDs, versions and technical timestamps in the receipt. Reuploading the same batch never recreates it. Reordered files offer the suppression for review; fingerprints are clues, not universal event IDs. Recreating a suppressed provenance requires a separate explicit action. You can also delete its receipt after acknowledging that reimports will lose that recognition; shared items are updated and any orphan event needs an explicit keep/remove decision.

No CSV contents are sent to the catalog. Matching uses the local library; external catalog lookup is an explicit existing flow outside write transactions. Netflix has no reliable source event ID in this format. The ledger therefore assigns a stable local provenance ID only after your decision and never enforces fingerprint uniqueness. It stores no copy of the title/date text; original fields needed for review remain in staging. M4.0 exports and restores provenance, suppression receipts and unresolved items; see Personal data export and recovery below.

## Use the local history

1. Open **Filmes locais** to search by title and optional year, or **Cadastrar filme** to create a local identity. Equal titles never automatically merge works; creating a movie does not record consumption.
2. Open a movie and choose **Registrar visualização**. Enter its date, known temporal precision, optional platform, and completion status. Unknown completion stays unknown; date-only events keep all time fields empty.
3. Register a distinct session with a new form. A second session on the same day requires explicit confirmation. Repeating the same submitted form returns the same event; a changed payload or replay after deletion returns a conflict.
4. Use **Histórico** to filter by title, inclusive date range, platform name, and minimum/maximum viewing count. Sort by last date, title, or count. Counts and last dates refer to events matching these filters; the movie detail shows all-time totals. Lists use 25 items per page with stable UUID tie-breaking.
5. Open a movie and choose **Deslike** (👎), **Uma vez só** (🎬), **Like** (👍), or **Amei** (👍👍) under **Minha avaliação**. Each button saves the current opinion immediately and highlights the saved choice; there is no numeric-entry field. **Sem avaliação** means no opinion exists. Use **Remover avaliação** explicitly. Rating a movie never records a viewing.
6. Filter history by minimum/maximum reaction, or select **Somente filmes sem avaliação** with both limits empty. The category limits include their boundaries and any earlier numerical ratings in the range. An earlier zero belongs to **Deslike**, which remains distinct from no evaluation. Filters preserve event counts and pagination.
7. Edit or explicitly confirm deletion of an individual viewing. Stale versions return HTTP 409; removing a viewing preserves the movie, personal rating, and other sessions. Date-only, local-time, and known-offset precision remain distinct. Known offsets are entered in minutes; the computer's timezone is never assumed.

Rating changes and removals also reject stale versions with HTTP 409, including forms opened before a rating was removed and recreated. Reload the movie after a conflict. Removing a rating preserves all viewing events.

POST forms use CSRF protection, escaped user content, and redirect after success. Errors are shown in Portuguese with a reference identifier. Platforms are optional local labels, not verified streaming availability. Genre/director history filters and restoring/exporting data await their respective milestones. Personal ratings are stored as exact integer tenths; public scores and recommendation scores do not populate them.

## Four reaction ratings — 22 December 2026

`./scripts/test-local.sh --offline` passed **419 tests** in 30 seconds: 294 Java unit/MVC, 101 real PostgreSQL integration, 12 Python training and 12 catalog collector tests, with zero failures, errors or skipped tests. The checks include category boundaries, the four saved values, the highlighted choice, editing/removal, existing numerical ratings, unchanged viewing counts and inclusive history filters. Disposable test resources were removed. The validated JAR is running locally on port 8080. The author approved these tests and authorized GitHub publication and local Git synchronization on 22 December 2026.

An embedded-browser submission exposed an `Origin: null` compatibility issue: the local-origin check rejected a valid form before CSRF validation. The fix lets local state-changing requests with opaque origins reach the mandatory CSRF filter. A rendered token and its matching session are still required; missing/invalid tokens, tokens from another session, explicit foreign origins, foreign hosts and opaque requests that would skip CSRF remain rejected. No CORS exception or CSRF exemption was added. A real HTTP/session regression failed with the original 403 and passes after the fix; the native browser submission and persistence after reload were also verified without creating a viewing. Temporary diagnostics were removed, and token/cookie values were never logged.

The author chose four buttons with the following ranges and representative internal values:

| Reaction | Range for earlier scores | New internal score |
|---|---|---:|
| Deslike | 0–2.5 | 2.5 |
| Uma vez só | 2.6–5.0 | 5.0 |
| Like | 5.1–7.5 | 7.5 |
| Amei | 7.6–10.0 | 10.0 |

The movie page, history and recommendation explanations show the reaction text. **Uma vez só** means it was worth watching once but is not a movie you want to rewatch. Each movie still has one optional, editable current evaluation; future series support will use one evaluation for the entire series.

Existing scores are not rewritten or rounded: an earlier 9.5 displays **Amei** and remains 9.5 until explicitly changed. Database constraints, exact integer tenths, existing numerical requests, CSRF protection, version conflicts and explicit removal remain compatible. No migration or catalog reload is needed. The current baseline and offline Ridge pipeline use the representative numbers as ordered labels. They approximate the categories and do not establish decimal precision of personal opinion; no model is trained or activated by choosing a reaction.

## Use the Wikidata catalog

Open **Catálogo Wikidata**, search by title, and inspect a result. Confirm the correct work before adding it to the local library. To enrich a manually created movie, open its detail and choose **Encontrar esta obra no catálogo**. A title match never automatically merges movies. Selecting the same external identity again returns its existing local movie; conflicting associations return HTTP 409. Selection does not record a viewing or rating.

This first adapter covers items explicitly classified as film (`P31=Q11424`). It does not traverse every film subclass and does not ingest series or episodes. Search reads 10 source results per page, at most 100 pages per query; an optional year filter applies to the current page. An empty filtered page can still have a next page. Coverage, translations, and fields are incomplete. Metadata includes available localized labels, a declared source title (P1476, not guaranteed to be the original title), earliest sufficiently precise publication year, exact whole-minute duration, a brief entity description, genres, and directors. A short description is not a plot synopsis. Missing synopsis, keywords, and Brazilian certification remain explicitly unknown. Images and Wikipedia article text are not imported.

Metadata stays separate from personal titles/years, which take precedence. Catalog-created movies use their stable UUID and external identity without copying public metadata into personal fields. Source ID, revision, fetch time, and expiry are retained. Local history/detail reads never call Wikidata. Detail data refresh when opened in the external catalog after 24 hours or on explicit request; searches reuse a bounded in-memory one-hour cache. Refresh failure preserves the previous snapshot and shows a warning. Old CC0 metadata can be displayed with its date/stale state; deleting a viewing or rating does not remove it. Search cache is lost on application restart; associated movie details remain in PostgreSQL.

Calls use a fixed HTTPS endpoint, an identifying User-Agent, gzip decoding, serial interactive requests, two-second connection and five-second read timeouts, a 2 MB response limit, and `Retry-After` pauses. There are no automatic immediate retries. Only title text and source IDs are sent; history and ratings stay local. Use `CATALOG_ENABLED=false` in the application environment to disable new source calls; cached local metadata remains readable. No account, API key, paid service, or extra dependency is required.

Wikidata's [structured-data licensing](https://www.wikidata.org/wiki/Wikidata:Licensing) publishes these data under CC0; [access guidance](https://www.wikidata.org/wiki/Wikidata:Data_access) and [API etiquette](https://www.mediawiki.org/wiki/API:Etiquette) govern requests. This supports reuse of structured metadata in future recommendation work; data quality, personal labels and model evaluation require separate review; M3A.2/M3A.3 provide the offline pipeline and explicit activation.

Wikidata replaced the proposed TMDB source with the author's approval on 18 December 2026. The [TMDB API terms](https://www.themoviedb.org/api-terms-of-use), last updated 20 October 2023 and read directly on that date of review, restrict API/content use in AI/ML applications (1.C.x), conflicting with the planned recommender without a specific agreement. No TMDB API calls, credentials, or content are used. M3A.0 uses a separate availability source described below; Wikidata supplies only its CC0 identity mapping.

## Discover movie candidates — M3.0

Open **Recomendações** (`/recommendations`) and choose **Atualizar candidatos**. A CSRF-protected POST requests up to five public discovery pages of twenty source IDs, reads entity details in batches of five within the existing 2 MB response limit, verifies the films, omits entities without a title in the supported languages, deduplicates identities, and atomically replaces the local pool with at most 100 movies. The [Wikibase search filter](https://www.mediawiki.org/wiki/Help:Extension:WikibaseCirrusSearch) uses only `haswbstatement:P31=Q11424`; it does not send titles from your history, ratings, or import contents. This is a partial catalog, independent of the movies you have watched. It uses the same CC0 structured metadata and source protections as the catalog adapter above.

Opening or reloading the list reads PostgreSQL only. The pool and its last complete refresh survive application restarts. Any mapped movie with a viewing is excluded, including imported, incomplete, and unknown-completion activities. A mapped `NOT_INTERESTED` entry is also excluded; M3.2 provides the marking and undo actions described below. A movie with a personal rating also moves out of discovery and into the separate rewatch list; saving a rating on the movie detail page still does not fabricate a viewing. Homonyms are not merged by title. Unresolved imports and watched local movies without a confirmed Wikidata identity prevent an absolute guarantee of unseen results; the page explains this limitation and links to pending imports.

M3.0 provides the pool; M3.1 adds the local affinity ranking described below. There is no source popularity score or trained model. M3A.0 adds a separate, on-demand availability lookup. Empty or fully excluded pools show an explicit insufficiency message. Inspect a candidate through the existing catalog detail/confirmation workflow; discovery itself creates no local movie, viewing, or rating.

Refresh is synchronous and allows one active request in the local application process. A second concurrent refresh returns HTTP 409; attempts less than a minute apart return HTTP 429. Reading the previous pool and using the history remain available during source requests. All source calls finish before the atomic cache/membership write. A source failure on any page preserves the complete previous pool and cache and records a sanitized failure; a successful empty response replaces membership with an empty set and records success. Database write errors roll back cache and membership together.

The page shows last-attempt, last-complete-refresh, metadata dates, and list-generation times in UTC. After 24 hours, old CC0 data remain readable with stale warnings; this freshness interval is not a license expiry. Refresh is manual, with no startup fetch or background schedule. `CATALOG_ENABLED=false` disables new discovery while keeping the local list readable. Source failures are never presented as a successful empty discovery. Reconciliation changes, event deletion/correction, and feedback changes affect exclusions on the next list request without another remote refresh.

The separate `./gradlew catalogSmokeTest` task now also exercises the real public discovery endpoint. It remains outside deterministic `test`/`check` and ordinary CI.

## Preference profile and ranking — M3.1

Open **Recomendações** (`/recommendations`). Each request recalculates `content-v1` from a read-only PostgreSQL `REPEATABLE READ` snapshot covering candidates, identity-based exclusions, events, ratings, feedback, and cached metadata. Ranking makes no HTTP requests and stores no derived profile. Reload an open page to apply committed changes; another catalog refresh is unnecessary.

The baseline uses only known Wikidata genre and director IDs, separately by block. Matching labels alone do not identify a feature. Keywords and popularity are unavailable in the current adapter and contribute nothing; descriptions, runtime, and release year are not preference features. Missing metadata stays unknown. The version fixes these technical parameters:

| Signal | `content-v1` rule |
|---|---|
| Personal rating | `(scoreTenths - 50) / 50`: 5/10 is neutral; lower ratings, including zero, are negative |
| Unrated viewing | Weak positive signal `u = 0.1`; absence of a rating is distinct from zero |
| Repeated viewings | `1 + 0.25 * min(log1p(n), 2)`, capped at 1.5; preserves the sign of negative ratings |
| Recency | Mean of `0.5 + 0.5 * exp(-max(0, ageDays) / 365)` over actual event dates; old evidence retains at least half its weight |
| Feature blocks | Genre weight 0.6; direction weight 0.4; deduplicate IDs and divide by each block's feature count on both source and candidate |
| Ties and general baseline | Stable Wikidata ID order over the same eligible pool; no invented popularity |

The reference day is the generation timestamp's UTC date. A rating without events is explicit profile evidence with no repetition or date decay, and does not exclude the movie as watched. A movie without either a rating or a viewing supplies no evidence. A missing feature block contributes zero without reallocating its weight. `NOT_INTERESTED` excludes that movie only; it does not imply disliking its genres.

Scores sum signed contributions and express **affinity, not a probability**. Positive results show up to three largest positive contributions, identifying the actual source movie, feature, rating or weak unrated signal, viewing count, and contribution. All signed terms and their signal/repetition/recency factors remain in the transient result. A nonpositive total has no positive personalized explanation. No shared signals produce an explicitly general selection; only nonpositive shared evidence produces an insufficient-positive-affinity warning. No candidates produce the existing empty-pool message.

Controlled fictional fixtures compare the same candidate pool with the general ID baseline and with `u=0`. Positive science-fiction evidence moves its matching candidate above an earlier unrelated ID; removing the weak unrated signal restores the general order when that was the only evidence. Zero/low ratings penalize matching features, repetitions saturate without reversing their sign, and old/recent dates and missing features are tested separately. These parameters are initial engineering choices, not personally calibrated or optimal weights. No personal dataset, temporal evaluation, Precision@K/Recall@K, or measured recommendation-quality improvement is claimed. Model training remains a separate M3A milestone.

## Recommendation feedback — M3.2

On **Recomendações** (`/recommendations`), choose **Sem interesse** for a movie. The CSRF-protected `POST /recommendations/{wikidataId}/feedback` uses cached metadata and the confirmed external identity. If necessary, it creates only a local movie identity; it does not add a viewing or rating. The next recommendation request excludes that identity without a remote refresh. Homonyms remain separate, and the feedback does not penalize genres or direction in the preference profile.

Open **Filmes sem interesse — desfazer** (`/recommendations/feedback`) to review marked movies, their years, and marking dates. This local list has 25 entries per page and includes movies outside the current candidate pool. **Desfazer desinteresse** submits `POST /movies/{uuid}/feedback/delete`, removing only the feedback. The movie can return on the next recommendation request if it belongs to the current pool and has no viewings. Its local identity remains registered after undo.

Both actions use a database transaction, row locking, versioned forms, and a 303 redirect. A monotonic `movie.version` survives undo and rejects duplicate or stale forms with HTTP 409, including old forms submitted after another mark/undo cycle. Ratings already use this revision: a concurrent rating change can require reloading a feedback form, and vice versa; feedback never changes the stored rating value or row. Invalid or unknown identifiers and missing/invalid revisions do not create personal records. Failed operations roll back the feedback and any new movie identity together.

Marking, reviewing, and undoing feedback make no external HTTP requests and remain available with `CATALOG_ENABLED=false`. M3.2 reuses the V7 table and existing exclusion filter, without new dependencies or database migrations.

### Interest and already-watched recommendations

Validated locally on 23 December 2026: **458 tests passed** (318 Java unit/MVC, 116 PostgreSQL integration and 24 Python), with zero failures, errors or skips. Interest registrations, unknown-date viewings and the active artifact also survived disposable-container recreation and `down/up`. A fresh private backup was restored and checked in an isolated database before updating the local application; all pre-existing table contents and the active model were preserved. No personal interest, rating or viewing was submitted during UI verification. The author authorized publication and local Git synchronization on 23 December 2026.

Choose **Tenho interesse** on a recommendation to save its Wikidata identity, the current strategy/model version, its server-calculated score and the registration time. **Interesse registrado** and **Desfazer** replace that button after saving. The counter totals distinct registrations for the displayed version, including films that later leave its visible pool. Repeated clicks count once; an old undo form cannot remove a newer registration. These V10 records remain separate from movie identities, ratings, viewing history and training inputs, so recording or undoing interest preserves the active model and ranking. They measure interest in suggestions, without claiming viewing satisfaction or measured recommendation accuracy.

**Já assisti — dar nota** opens the existing four personal rating choices and an optional viewing date. Saving stores the rating and confirms one viewing in a single transaction; an existing viewing is preserved rather than duplicated. A blank date means **Não lembro a data**: V11 stores an `UNKNOWN` viewing with no date, time, offset or inferred instant. The film immediately leaves the candidate list. General history counts include unknown-date viewings; period filters include known dates only. You can correct the date through the normal viewing editor. Ordinary ratings on the movie detail page keep their existing behavior.

All mutations retain CSRF/Origin protection and redirect after success, using local cached identities without external requests. A newly saved rating/viewing changes training inputs. With automatic learning enabled, the last valid model remains available until its replacement is ready; otherwise the existing `content-v1` fallback applies until training and activation. Interest alone does not change training inputs. Private training snapshots represent each unknown viewing date as `null`, preserving the viewing count and exclusions; baseline recency uses known dates only. Existing snapshots without unknown dates retain their canonical fingerprint.

## Automatic learning and recommendation tabs

**Descobrir filmes** (`/recommendations`) excludes every movie with a personal rating, including zero, or an identified viewing, as well as not-interested feedback. **Rever filmes que já assistiu** (`/recommendations/rewatch`) reads all locally cached rated/viewed identities, rather than only the external candidate pool. It sorts by the saved rating, then the model score, with 25 films per page. Historical ratings need no fabricated viewing event or date to appear here. Changing an existing rating and recording/undoing interest remain available in this tab.

**Ativar aprendizado automático com minhas notas** on the model page records authorization in V12. Once enabled, a background worker checks the current local inputs every five seconds, groups changes made between checks, trains a replacement and activates it without per-rating approval. Saving, editing and deleting ratings through either rating flow are detected, as are relevant catalog/history changes. A PostgreSQL session lock prevents concurrent trainers. Startup resumes the saved setting. Deactivation disables automatic learning transactionally and prevents a pending job from reactivating the model.

The serving artifact is `recommender-model/v2` / `ridge-v2`: Ridge with alpha **1.0**, retained from the offline experiment, fitted to **all usable current personal ratings** and their genre/director features. Prior validation/test members participate in this serving fit. It records no independent test metrics and does not repeatedly tune against held-out results; the separate v1 offline experiment remains available for evaluation. Ratings without usable metadata are skipped; zero is a label, and interest/unrated consumption are not satisfaction labels.

Training runs outside the request/database transaction, in private temporary files, using the existing Python environment and `training/automatic.py`. Run from the project root with `.venv-training/bin/python` and `training/requirements.txt` installed; `TRAINING_PYTHON` can select another local interpreter. No Gradle invocation or external HTTP is needed for an update. The process has a 60-second limit and one BLAS thread, and temporary files are cleaned up. Java validates bytes, checksum, source permissions, finite parameters, all usable training members/vocabulary and the current input snapshot before replacing the database artifact. Changed inputs cause another update; failures preserve the prior artifact and retry automatically after 30 seconds. The UI shows progress and refreshes when a new version becomes available. v1/v2 versions keep separate interest registrations.

Validated locally on **23 December 2026**: **474 tests passed** (324 Java unit/MVC, 120 PostgreSQL integration and 30 Python), with zero failures, errors or skips. Tests include real scheduled fitting after committed rating edits/deletion, Java/Python prediction parity, failure/stale-result preservation, authorization/deactivation, disjoint discovery/rewatch lists and rating priority. Disposable volume recreation and `down/up` preserved the automatic setting and feedback. The local application was updated after a private backup was restored and checked in isolation; existing personal rows and interest registrations were preserved, and automatic learning was enabled under the user's explicit authorization. No personal rating was fabricated for verification. The author authorized publication and local Git synchronization on 23 December 2026.

## Training data and protocol — M3A.1

Open **Recomendações → Dados para treino** (`GET /recommendations/training`) to inspect coverage and missing data. **Baixar snapshot privado** submits `POST /recommendations/training/snapshot` with CSRF protection and downloads a `recommender-dataset/v1` JSON attachment with `Cache-Control: no-store`. Each action reads a fresh, read-only PostgreSQL `REPEATABLE READ` snapshot and makes no external requests or database writes. A download can differ from an earlier coverage page if data changed in between.

Choose a private download destination outside this repository, for example a directory under your personal application data folder. The server does not save a copy. Do not commit or share this JSON: it contains personal identifiers, ratings, viewing dates, and feedback. Its SHA-256 identifies inputs; it does not anonymize them. `datasets/` and `models/` remain ignored as an additional safeguard, not the recommended download destination.

The frozen inputs include all local movie IDs and confirmed Wikidata identities, current personal ratings in exact integer tenths or `null`, rating update timestamps, observed viewing dates (including repetitions), not-interested feedback exclusions, the full local candidate pool, unresolved-import count, and only the relevant Wikidata genre/director IDs, source revision, fetch time, and expiry. Personal titles, raw CSV/import records, platform details, secrets, images, descriptions, availability offers, and source links are omitted. A rating without a viewing remains eligible for supervised training. One rated film supplies one supervised example; zero is valid, while unrated viewing and not-interested feedback never become negative labels. Ratings lacking an identity, local metadata, or every usable feature are excluded and counted separately. Unrated history remains available for a later `content-v1` comparison, without becoming supervised data.

Structured metadata uses Wikidata's [CC0 licensing policy](https://www.wikidata.org/wiki/Wikidata:Licensing) and [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/), rechecked on 21 December 2026. The manifest records these sources, the review date, the limited local personal-data purpose, and excluded sources. No Movie of the Night or TMDB data enter the snapshot or training features. This preparation does not fetch a new catalog or establish the quality of the personal labels.

The versioned `film-split-v1` protocol orders eligible works by SHA-256 of `film-split-v1:<Wikidata ID>`, independently of ratings and viewing frequency. Validation and test each receive `floor(n/5)` works, with one each when at least three works exist; training gets the remainder. Every session of a work stays with its one rating in one partition. Reordering inputs, duplicate feature IDs, and generation time do not change the canonical input hash or partitions. Changes to inventory, identities, labels, dates, feedback, relevant metadata, candidate membership, or unresolved counts change the fingerprint. Freeze the downloaded file for an experiment; adding/removing eligible works can change partition membership.

Feature preparation is specified for M3A.2: separate `genre:<ID>` and `director:<ID>` blocks, unique IDs normalized by known feature count in each block, vocabulary fitted on training only, unseen categories ignored, and uniform weight per film. UUIDs, titles, availability, and labels are not features. Validation chooses hyperparameters; test labels must remain unused until final evaluation. Planned MAE comparisons use the training-mean predictor, with `content-v1` and general ID order compared on the same eligible held-out works; held-out labels must not enter the baseline profile. No vocabulary, model, metrics, or improvement are produced in M3A.1.

Empty partitions, missing usable labels, and constant training targets are explicit blockers. Otherwise the page says **prepared for review**, without declaring the sample statistically sufficient. Coverage, representativeness, and data quality still require inspection. Only the current rating is stored: its last-update time cannot establish earlier rating availability. This protocol therefore cannot claim temporal evaluation of historical discovery; the current catalog also introduces retrospective coverage bias. MAE alone does not prove better recommendations, and Precision@K/Recall@K require a separately defined relevance/candidate protocol. Offline training is available in M3A.2 below. M3A.3 adds explicit activation; `content-v1` serves recommendations until a current, valid personal model is activated.

## Offline model training — M3A.2

Inspect **Recomendações → Dados para treino** at [the local coverage page](http://127.0.0.1:8080/recommendations/training) and download the private snapshot. Review its labels, missing metadata, partition sizes and representativeness before starting a personal experiment. No movies or ratings were present in the local installation inspected on 21 December 2026, so personal training remains blocked. Do not substitute viewing counts or fictional labels for personal ratings.

Create the isolated Python environment from the Tests section. Save the downloaded snapshot as `datasets/snapshot.json`, then run from the project root:

```bash
mkdir -p datasets models
./gradlew --offline prepareTraining \
  -PtrainingSnapshot=datasets/snapshot.json \
  -PtrainingOutput=datasets/experiment.json
.venv-training/bin/python training/train.py \
  --input datasets/experiment.json \
  --output models/experiment-001 \
  --data-kind personal
```

`prepareTraining` validates the M3A.1 format, canonical input fingerprint, source permissions, deterministic film partitions and structural blockers. It reuses the real Java `ContentRanking` with evidence only from rated training works and exports its scores alongside the frozen dataset. It runs without Spring, a database or external HTTP. Choose a new output file for each export; an existing file is never overwritten. The export limit is 20 MB. Dataset and model directories are private and ignored by Git; they are not anonymized backups.

Python fits the `genre-director-v1` vocabulary on training works only. Each genre/director block uses unique IDs present in that vocabulary, divided by the number of known IDs in that block; unknown IDs and missing blocks contribute zero. Each rated film is one uniformly weighted example, including rating zero. The target is `scoreTenths / 10.0`. Movie IDs, titles, dates, availability and ratings themselves are not learned features. A dense matrix is limited to ten million cells; exceeding the operational limit fails explicitly.

[scikit-learn Ridge](https://scikit-learn.org/stable/modules/generated/sklearn.linear_model.Ridge.html) uses an intercept and deterministic SVD solver. Alpha is selected from `0.1`, `1.0`, `10.0` by validation MAE, with smaller alpha breaking ties. Coefficients remain fitted on training only; no refit on validation or test occurs. Test MAE is computed after selection, against the same training-mean predictor. The [separate validation/test protocol](https://scikit-learn.org/stable/modules/cross_validation.html) prevents using test performance to choose parameters. Repeatedly tuning against the reported test result would invalidate its held-out interpretation.

`model.json` records `recommender-model/v1`, model/version hashes, inactive status, personal/fixture provenance, training-code hash, actual package versions, permissions, coverage, partition IDs, feature transformation/vocabulary, finite coefficients/intercept, parameter-selection results and actual validation/test MAEs. Predictions are unclipped linear scores, so they may fall outside 0–10; they are neither saved personal ratings nor calibrated probabilities. `model.json.sha256` verifies the exact artifact bytes. Both files are created with private permissions inside a new private directory; an existing experiment is never replaced. Verify with `cd models/experiment-001 && sha256sum --check model.json.sha256`.

Candidate comparison records Ridge, Java `content-v1`, and general ID order on exactly the same frozen pool after excluding every viewed or not-interested work and entries without metadata. The baseline profile uses only training ratings, without retained labels or the unrated signal. Empty pools remain empty. These orders have no known relevance labels: no Precision/Recall or recommendation-quality improvement is claimed. MAE evaluates held-out rating estimation and cannot establish better discovery. Current ratings/catalog do not support temporal retrospective evaluation. Artifact export does not activate a model; use the separate M3A.3 control below.

To exercise the pipeline without personal data, use `--input training/fixtures/experiment.json --data-kind fixture` and a new output directory. This checked-in file contains only fictional records, and Java tests verify its baseline against the current production implementation. No personal dataset, generated model, credential or raw CSV belongs in Git.

## Integrated model inference — M3A.3

Open **Recomendações → Modelo — estado e ativação** at [the local model control](http://127.0.0.1:8080/recommendations/model). Review the personal snapshot, coverage, labels, partition sizes, validation/test MAEs and experiment limitations offline. Upload `model.json` (up to 10 MB) and its `model.json.sha256` (up to 128 bytes), confirm that review, then choose **Validar e ativar modelo**. Activation is explicit and never trains a model. Improving on the mean predictor is not a mandatory activation threshold for a learning experiment; accepting the limitations is required, and MAE alone never proves improved discovery. Models marked `fixture` are refused.

The loader accepts only the non-executable `recommender-model/v1` / `ridge-v1` / `genre-director-v1` contract. It checks exact uploaded bytes against the checksum, unique JSON keys, schema and transformation compatibility, sorted unique feature IDs, coefficient dimensions, finite numbers and a finite score bound, disjoint nonempty partitions, source permissions, metric counts, training-only vocabulary and the current canonical snapshot fingerprint. An invalid or outdated replacement preserves the previous model. The checksum verifies integrity, not the truth of the artifact's provenance or metrics; activate only your reviewed offline experiment.

V9 stores one private copy of the exact artifact bytes, checksum and activation time in PostgreSQL. Replacement is transactional and survives application/container restarts with the existing persistent volume. Original model/dataset files remain separate private artifacts. **Desativar modelo e usar baseline** deletes only the active database copy; it preserves ratings, viewings, feedback, catalog data and original files. Database backups include that private model copy; portable export/restore remains a later milestone.

Each recommendation request reads the candidate pool, exclusions, active artifact and current input fingerprint in one read-only `REPEATABLE READ` snapshot. Java applies unique known IDs divided by their known count separately for genres and directors; unknown IDs and missing blocks contribute zero. It orders by the unclipped intercept plus learned contributions, breaking ties by Wikidata ID. The UI shows the actual `coefficient × feature` contributions and the intercept without attributing a cause to a particular rated film or saving predicted ratings. With no known feature, only the intercept contributes.

A missing, corrupt, incompatible, numerically invalid or stale model falls back to freshly calculated `content-v1` and shows why. Changes to ratings (including new/removal), observed viewing dates, inventory/identities, not-interested feedback, relevant metadata, pool membership or unresolved imports invalidate the frozen input fingerprint on the next request. Exclusions apply immediately under either strategy. Export a new snapshot, train offline and explicitly activate again; fixed weights never learn automatically. Availability remains a separate dated lookup and does not enter model features or the stale-model fingerprint.

## Where to watch in Brazil — M3A.0

Each recommendation card has **Onde assistir no Brasil** and **Consultar disponibilidade BR**. Opening recommendations reads the local cache only. The button submits a CSRF-protected POST for that film; JavaScript shows progress and replaces only the availability section. Without JavaScript, the same form returns a complete HTML page with a link back. `GET /recommendations/{wikidataId}/availability` reads the local snapshot; `POST` on the same path requests a lookup, reusing a valid cache.

The backend resolves the film’s P345/IMDb identifier from Wikidata and requests `GET https://api.movieofthenight.com/v4/shows/{imdbId}?country=br` with `X-API-Key`. It requires the returned IMDb ID to match and the source to identify a movie. Missing or ambiguous identities remain unknown; there is no title-based matching or fabricated offer. Only `streamingOptions.br` is used. Subscription, rental, purchase, free access, add-on subscription, and ads (if supplied) stay distinct. Add-on names are shown separately; free access does not imply an ads-free plan. Only valid source-provided HTTPS reference links are displayed, without loading remote artwork.

V8 stores normalized offers by film/country/source with query and expiry timestamps. A successful snapshot is reused for at most 24 hours, shortened by an explicit offer expiry. Missing BR data, an empty offer list, or source 404 means no information in this source, not universal unavailability. Failures preserve the previous snapshot, label it stale, and retain a sanitized failure status. There is a one-minute per-film failure cooldown; availability HTTP calls are serialized, separated by at least one second, and respect longer `Retry-After` pauses. Connection/read limits are 2/5 seconds, response bodies are limited to 1 MB, and authenticated redirects are rejected. There are no automatic retries or bulk availability scans. The source can still be incomplete or outdated; verify the service’s region, price, and plan.

### Configure the optional source

1. Create your own **Free** account at the [official developer portal](https://developers.movieofthenight.com/). At the time of review, the [direct Free plan](https://www.movieofthenight.com/about/api/pricing) includes 1,000 requests/month, all supported catalogs, and requires no payment information. Quotas are hard limits; this application does not purchase or upgrade plans. Use a direct portal key, not a RapidAPI key.
2. Add `STREAMING_AVAILABILITY_API_KEY=your_private_key` to your local, ignored `.env`. Keep the value out of Git, screenshots, chat, and logs. The backend reads it as an environment variable; it never sends it to the browser. Load the environment as shown below before restarting the application. `CATALOG_ENABLED=false` also disables availability calls.
3. Run the separate real-source check after loading your local environment:

```bash
set -a
source .env
set +a
./gradlew --offline availabilitySmokeTest
```

The smoke check queries public film *The Godfather* (Wikidata Q47703 / IMDb tt0068646), verifies the identity, and requires at least one real BR offer. It makes no request using personal history. With no API key the task fails explicitly before the smoke test runs; deterministic tests and local features remain available.

Availability information is provided by [Streaming Availability API by Movie of the Night](https://www.movieofthenight.com/about/api), whose [coverage](https://www.movieofthenight.com/about/api/services) includes Brazil. Its [terms](https://developers.movieofthenight.com/terms-and-conditions), dated 7 December 2026 and reviewed on 21 December 2026, permit display in recommendation applications and local caching with attribution, and prohibit using these data to train models. Availability stays outside ranking features, personal ratings, model training, and personal exports. The integration does not use source artwork, descriptions, or ratings. Streaming service names identify their respective services and do not imply affiliation. No TMDB integration is activated.

## Import subscription catalogs in Brazil

The explicit catalog load collects movies included in the Brazilian base subscriptions supported by the configured Movie of the Night API. Rental, purchase, add-on channels, free-only catalogs and series are outside this load; rental/purchase support is planned for a future version. Source coverage is partial and dated, so completing pagination does not establish universal coverage of every streaming service.

The importer retains only source IDs, TMDB movie IDs and matching subscription service IDs in private checkpoints. It discards IMDb fields, public ratings, prizes, descriptions and artwork from the source response. TMDB IDs are identifiers used to resolve Wikidata property P4947; this procedure makes no TMDB API calls. Missing or ambiguous identities remain pending. The Java loader verifies the TMDB claim and movie type in bounded queries to the Wikidata RDF index. It reuses the existing film parser and catalog repository in one transaction per work. New entries receive known titles, publication years, genres and directors; fields not fetched remain unknown. Existing metadata are preserved, and the regular catalog detail page can refresh the complete metadata on demand. It creates local movies/identities without creating personal ratings, viewing events or feedback. Source revision and consultation time are recorded; the query index can lag behind edits. Existing identities and personal fields are preserved.

From the project root, load your private environment and run:

```bash
set -a
source .env
set +a
python3 scripts/import-streaming-catalog.py \
  --directory data/streaming-catalog-import/2026-12-22
```

The script uses Python's standard library; no extra Python dependency is required for this import. It collects pages until the source ends or the current free request quota is fully used, saves the received catalog, resolves IDs in batches, then runs the Gradle Java loader. A quota-limited manifest remains explicitly partial; processing its verified works does not claim complete source coverage. `--collect-only` performs collection/matching without database writes. To run only the database stage after reviewing the private manifest:

```bash
./gradlew --offline importStreamingCatalog \
  -PcatalogManifest=data/streaming-catalog-import/2026-12-22/matches.json
```

Resume with the same directory and frozen manifest. Completed pages and matching batches are reused; committed identities are idempotent. Errors preserve earlier successful work, and source pauses are respected. At the author's explicit request, this run uses the remaining free quota up to 100%. The collector stops on the response reporting the granted limit, without sending an extra request; saved quota/reset headers also prevent repeated consumption in the same window. The configured free API quota is a hard limit: the procedure never upgrades a plan, pays for overages, bypasses a quota or labels partial collection as complete. The data/checkpoint directories remain private and ignored by Git. No complete catalog Markdown fallback is needed with the measured local storage capacity.

After loading, open **Filmes locais** to find a movie and save **Minha avaliação**. Availability fields remain separate from training. Only personal labels and independently retrieved Wikidata CC0 features belong to training; provider data must not be used to train models under the [provider terms](https://developers.movieofthenight.com/terms-and-conditions).

### Saved catalog — 22 December 2026

At the author's request, collection used the complete free quota: **1,000/1,000 requests**. **19,860 unique source movie records across 993 pages** were preserved in the private `data/streaming-catalog-import/2026-12-22/saved-catalog.json` (1,352,358 bytes), with all page checkpoints retained. The source still reported more pages, so this is explicitly a **partial catalog**, not every film in every service. No paid plan was enabled. The source reports its quota reset at 00:00 UTC on 1 January 2027 (21:00 São Paulo on 31 December 2026).

Processing of the saved records is complete: **12,361 movies were registered** with their Wikidata identities. All database identities were checked against the final private checkpoint. The other **7,499 records remain pending**: 5,002 have no exact Wikidata match, six are ambiguous, and 2,491 did not meet the final movie identity/type/metadata checks. No title-based association was made. The database had **zero personal ratings and zero viewing events** after this load; you can now open [Filmes locais](http://127.0.0.1:8080/movies/search), choose a film and save **Minha avaliação**.

The source/TMDB identifiers and service memberships remain private, without IMDb fields, public ratings, prizes, artwork or plot text. The final database occupies approximately **18.8 MB**, so no complete-catalog Markdown alternative was necessary. Matching groups up to 500 IDs while retaining 100-row checkpoints; metadata reads use up to 200 identities, a 2 MB response limit and 15-second spacing. Requested pauses are honored; failures without a waiting header pause for 60 seconds. Unknown RDF values remain unknown while known metadata are preserved.

The following counts refer to the **received partial catalog**, not guaranteed complete or current service inventories. A movie offered by multiple services appears in each applicable row; the service totals are not additive.

| Service | Received movie records | Registered movies |
|---|---:|---:|
| Netflix | 4,248 | 3,174 |
| Prime Video | 4,007 | 3,027 |
| HBO Max | 1,710 | 1,001 |
| Disney+ | 1,930 | 1,039 |
| Apple TV | 119 | 84 |
| Crunchyroll | 24 | 6 |
| Curiosity Stream | 368 | 86 |
| Exxen | 8 | 2 |
| Globoplay | 532 | 307 |
| Kanopy | 5,917 | 2,840 |
| Mubi | 534 | 414 |
| Paramount+ | 275 | 172 |
| Rakuten Viki | 188 | 165 |
| GAİN | 12 | 0 |
| Zee5 | 733 | 619 |

`./scripts/test-local.sh --offline` passed **398 deterministic tests** in 31 seconds (276 Java unit/MVC, 98 PostgreSQL integration, 12 Python training and 12 catalog collector tests), with zero failures, errors or skipped tests. Disposable test resources were removed. A regression reproduced and fixed the handling of a Wikidata unknown director without inventing metadata; the affected real batch then passed. The public RDF smoke check was verified separately. No personal model was trained or activated, and The author approved these tests and authorized GitHub publication and local Git synchronization on 22 December 2026.

## Planned series ratings

Series support remains a future milestone; the current application supports films. As decided by the author on 22 December 2026, a series will have one current, editable personal rating for the entire series. Episodes will not have separate ratings.

## CI and releases

GitHub Actions workflows are included before the first commit:

| Workflow | Trigger | Result |
|---|---|---|
| `.github/workflows/ci.yml` | Push to `main`, pull request, manual run, or a release workflow call | Java 25, disposable PostgreSQL 18.3, Wrapper checksum validation, `clean check bootJar`, test reports, executable JAR, and SHA-256 checksum |
| `.github/workflows/release.yml` | Push of a stable version tag such as `v0.1.0` | Validate the tag and its `main` ancestry, run CI again, then publish the tested JAR and checksum as GitHub Release assets |

CI runs on Ubuntu with Temurin 25, the pinned Node version, isolated Chromium and its own PostgreSQL service container. It receives only test database settings; personal database or streaming credentials are not required. Test reports, including Playwright reports, are retained for 7 days, including reports available after a failing build. Successful JAR/checksum artifacts are retained for 14 days.

A release reuses the CI workflow and publishes its validated artifact. Repository write permission is limited to the publishing job. Download integrity, the JAR checksum, and the embedded version are checked before publication. Action dependencies are pinned to full commit SHAs from their official repositories.

After the intended commit is on `main` and its checks have passed, create and push a version tag:

```bash
git tag -a v0.1.0 -m "Release v0.1.0"
git push origin v0.1.0
```

The release workflow passes `-PreleaseVersion=0.1.0` to Gradle so the manifest matches the tag. Assets will be named `streaming-history-v0.1.0.jar` and `streaming-history-v0.1.0.jar.sha256`. Run the downloaded JAR with the same database environment settings described above. Without a release property, local builds keep version `0.1.0-SNAPSHOT`.

To validate a versioned build locally before tagging:

```bash
./scripts/test-local.sh -PreleaseVersion=0.1.0
```

Workflow YAML, action inputs/commit pins, job permissions/dependencies, environment context availability, and Bash syntax were checked locally. Twelve isolated release scenarios passed, covering valid/invalid tags, `main` ancestry, checksum corruption, version mismatch, and release asset naming. The database service port is resolved in the test step, where the runtime `job` context is available. Check [GitHub Actions](https://github.com/Mayezer/streaming_history/actions) for hosted run results.

## Project structure

| Path | Purpose |
|---|---|
| `frontend/` | Progressive Angular/TypeScript application, production build configuration, dependency lock and isolated browser tests |
| `src/main/java/com/mayezer/streaminghistory` | Application entry point, local security, MVC pages, history, personal ratings, Wikidata catalog, Netflix reconciliation, independent candidates, affinity ranking, recommendation feedback, and regional availability |
| `src/main/resources/db/migration` | Versioned Flyway migrations |
| `src/main/resources/templates` | Thymeleaf pages |
| `src/main/resources/static` | Local CSS and progressive availability JavaScript |
| `src/test` | Tests without a real database |
| `src/test/resources/imports` | Fictional Netflix CSV fixture shared by parser and integration tests; contains intentional invalid items |
| `src/integrationTest` | Tests with real PostgreSQL and an HTTP server |
| `compose.yaml` | Local PostgreSQL with a persistent volume |
| `compose.test.yaml` | Isolated disposable PostgreSQL for tests |
| `scripts/test-local.sh` | Complete verification with a disposable Compose project |
| `scripts/test-persistence.sh` | Verify the actual Compose volume after container recreation with fictional data |
| `.github/workflows` | CI and tag-triggered delivery through GitHub Releases |
| `docs/` | PRD, FSD, STATUS, ERRORS, and project instructions |

The README stays in the project root and is written in English, as requested by the author. Other Markdown documents remain in `docs/`. Project documentation and the application interface are in Brazilian Portuguese.

## Planning and publication

Local planning documents: `docs/PRD.md`, `docs/FSD.md`, `docs/STATUS.md`, `docs/ERRORS.md`, and `docs/AGENTS.md`. The existing project configuration excludes `docs/` from Git; these files are available in the local workspace.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history).

Each increment is published to GitHub after its tests are approved. M1.1 passed all 65 tests in the author's terminal and is approved for publication under the agreed workflow. Tokens, `.env`, real viewing history, database dumps, datasets, and private models stay out of Git. M1.2 passed all 112 tests in the author's terminal and is approved for publication under the agreed workflow. M1.3 uses Wikidata as the catalog source and passed local unit, integration, persistence, and real-source verification. The author approved publication through the agreed test workflow. M2.0 source-contract documentation and its fictional fixture are preserved. M2.1 is implemented and its tests are approved for publication. M2.2 passed 235 tests and the persistence checks; the author approved publication and local Git synchronization on 21 December 2026.

M3.0 passed 263 deterministic tests, two separate real Wikidata smoke tests, and persistence checks. The author approved the tests and authorized publication and local Git synchronization on 21 December 2026. M3.1 passed all 281 tests and implements the local profile/ranking; the author approved publication and local Git synchronization on 21 December 2026. M3.2 passed 294 tests and the separate persistence checks; the author approved publication and local Git synchronization on 21 December 2026. M3A.0 implements regional availability and passed 341 deterministic tests, persistence checks, a public identity smoke test, and an authenticated real BR availability smoke test. The author approved this milestone’s tests and authorized publication and local Git synchronization on 21 December 2026. M3A.1 adds training-data preparation and a versioned evaluation protocol, with all 358 tests approved by the author and publication/local Git synchronization authorized on 21 December 2026. M3A.2 implements the offline training/evaluation pipeline, the subscription-catalog import procedure and four reaction ratings. The author approved the current 419 tests and authorized publication/local Git synchronization on 22 December 2026. M3A.3 implements Java inference, durable explicit activation and stale-model fallback; the author approved its 444 tests and persistence checks and authorized publication/local Git synchronization on 22 December 2026. The later personal experiment and M4.0 export/recovery validation are recorded above. M4.0 was approved and published on 23 December 2026; The author approved M4.1’s 500 tests, clean-install, browser and performance verification and authorized GitHub publication and local synchronization on 23 December 2026.
