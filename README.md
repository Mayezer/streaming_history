# Streaming History

Streaming History is a local movie diary and recommendation app by **Mayezer Santana de Souza**. Keep a record of each viewing, import Netflix history, rate films and see why the app suggests a title. One Spring Boot application serves the Brazilian Portuguese Angular interface and stores the library in PostgreSQL. Optional Ridge training runs locally.

[Run locally](#run-locally) · [Recommendation rules](#recommendation-rules) · [Verification](#verification-and-performance) · [Recovery](#backup-and-recovery) · [Project map](#project-map-and-documentation)

**Film details and trailers.** Read a short, attributed [synopsis](#film-synopses) alongside the saved artwork. For a rated film with a [reviewed trailer](#reviewed-trailers), choose **Assistir trailer** to open the player. Ordinary browsing makes no request to YouTube.

**EVO-R06 · Resumable catalog growth.** Discovery imports now keep a durable cursor per general or genre scope. Each explicit action saves up to five pages, preserves earlier progress on failure and reports actual coverage, pending identities and country/year exclusions. Brazil subscription intake supports bounded collection and growing checkpoints. No live personal import is performed by upgrading.

**Saved film images beside their titles.** Each film uses its own locally saved poster or associated image across page reloads. Existing cover slots share the same verified film association. Metadata updates also save permitted artwork. There is no separate image panel or search button. Wikimedia coverage is partial; missing images retain the local clapperboard fallback.

**Editable genre preferences.** Choose your preferred genres in **Modelo de recomendações**. The six initial choices guide sparse-history suggestions and gradually yield to explicit ratings. Preferences, ratings and viewing activity remain separate.

**Genre-led recommendations.** The app learns from genres and specific film types. A director can make a small adjustment only when those signals support it. The first ten suggestions include at most two films by any one director, including co-directed work.

**Compatibility.** This version uses a new scoring policy. Keep previous artifacts for reference and regenerate training inputs before activating a model. The local baseline works without Python. The [training guide](#training-compatibility) explains the upgrade.

**Upgrading an existing library?** Older catalog records lack country data. Refresh their Wikidata metadata before relying on coverage counts. Keep a [full PostgreSQL backup](#backup-and-recovery) for recovery of the entire installation.

## Features

- **Personal library** lets you register distinct films, search local titles and maintain individual viewing sessions, including rewatches and unknown dates.
- **Personal reactions** include Deslike, Uma vez só, Like and Amei, with explicit removal and conflict handling.
- **Netflix import** lets you upload viewing-history CSV, review uncertain identities and overlap decisions, and resume interrupted batches with provenance retained.
- **Discovery and rewatch** show separate rankings, signed score contributions, changes in position, interest controls, dismissals and locally cached availability.
- **Short synopses** use licensed Wikipedia plot sections with a verified film identity, source, language and consultation date.
- **Reviewed trailers** support Portuguese and English, with a click-to-load player and a separate YouTube link.
- **Film artwork** uses verified Wikidata associations, licensed Wikimedia Commons images, private local files and same-origin delivery. No API key is required.
- **Wikidata catalog** supports reviewed identities and resumable discovery ingestion by general/genre scope, with durable page checkpoints, coverage and exclusion counts. Personal titles remain independent.
- **Brazil availability** offers optional, on-demand provider lookup with source, modality, dates and coverage limits.
- **Local recommendations** use the content baseline or a versioned Ridge model. Python and Java share a scoring policy. Automatic learning requires explicit consent.
- **Statistics** include period filters and annual/genre distributions with exact text tables.
- **Data control** supports partial JSON export, read-only preview and atomic restoration of v1 and v2 archives into an empty installation after confirmation.

## Recommendation rules

The server applies the same [eligibility checks](src/main/java/com/mayezer/streaminghistory/recommendations/RecommendationEligibility.java) before scoring, selecting highlights, comparing strategies or paging through results. The home suggestion follows the discovery ranking. The rules also apply while a model is updating or unavailable.

| Film evidence | Suggestions | Personal JSON and training evidence |
|---|---|---|
| India listed as a production country, including coproductions | Excluded | Excluded |
| Production countries missing, incomplete or disputed | Pending | Omitted until resolved |
| Country checks passed, released before 1985 | Excluded, even after a later reissue | Retained |
| Country checks passed, year missing or disputed | Pending | Retained |
| Country checks passed, released in 1985 or later | Eligible under the list rules | Retained |

**Discovery** draws from the local pool and excludes watched, rated and dismissed films. **Rewatch** uses watched or rated films and excludes dismissals. The lists and **Comparar estratégias** show reasons and counts when films are left out.

- **Country.** Catalog reads consider all non-deprecated [Wikidata country-of-origin statements](https://www.wikidata.org/wiki/Property:P495), including every country involved in a coproduction. Language, cast, names and availability in Brazil play no part in this decision.
- **Year.** The earliest non-deprecated release statement precise to at least a year determines the original release. A local year alone cannot confirm it. A disagreement with the catalog waits for review.
- **Corrections.** Link an unassociated film to its reviewed Wikidata identity or refresh the linked record. The next local read uses the saved evidence. Ordinary ranking and export requests never fetch missing metadata.

A score estimates affinity. It never changes a personal rating. Zero is a valid rating and an unrated film stays unrated. Registering a film or changing a local reaction creates no session. **Já assisti — dar nota** records the first viewing when needed and preserves an unknown date if omitted.

### How suggestions are ordered

The [shared policy](training/policy.json) gives **65%** of the scoring budget to genre, **30%** to type and **up to 5%** to direction. These weights set limits. The explanation on each film shows what actually contributed.

- The app recognizes 13 specific types from existing [Wikidata film genre identifiers](https://www.wikidata.org/wiki/Wikidata:WikiProject_Movies/lists/Instance_of_film_genre), including action comedy and psychological horror. A recognized type counts once. Missing types add zero. The app never guesses a theme from a title or a description.
- The baseline uses ratings and a weak signal for unrated viewing. Only explicit ratings train Ridge. Both strategies limit the combined effect of all directors, including negative contributions. A director alone cannot create or reverse affinity.
- Discovery sorts by affinity. Rewatch starts with the highest personal ratings. Ties use a stable film identifier after affinity. The server applies the director limit to the complete list before pagination, including in **Comparar estratégias**. Unknown directors do not share a quota.
- A film that would exceed the limit moves behind the first ten. If the list cannot reach ten within the limit, it stays short and explains how many films were withheld. The original score stays visible. Open **Entender a ordem e os limites** for details.

### Declared genre preferences

Open **Mais → Modelo de recomendações → Seus gêneros preferidos**. The initial selection is **Comédia, Ação, Velho Oeste, Guerra, Terror and Ficção científica**, mapped to canonical Wikidata genre IDs. You can select other genres already present in the local catalog, remove choices or save an empty selection. Saving changes neither ratings nor history and grants no learning consent. A concurrent edit requires a fresh read.

For each selected genre, the prior has signed affinity **+0.5** and weight **3 / (3 + n)**, where `n` counts distinct permitted films with an explicit rating for that genre. The remainder uses learned genre affinity. With three such ratings the initial weight is one half; with nine it is one quarter. Unrated viewing, repeated sessions, interest and dismissal do not increase `n`. Unselected genres remain eligible and learnable. Missing metadata creates no match.

The baseline applies this rule before the director bound and diversity. Manual Ridge fits the prior and its support using training works only; automatic refits use all usable explicit ratings under saved consent. **Comparar estratégias** includes a declared-genres-only reference. A profile change immediately uses the current baseline until a matching model is ready. No personal quality gain is inferred from fictional tests.

### Training compatibility

Download a fresh private snapshot from **Dados para treino**. Each usable rating needs a verified film identity, permitted country evidence and a known genre or type. Older permitted films can supply ratings. Only confirmed releases from 1985 onward enter the candidate pool. A film stays in one partition regardless of its viewing count.

| File | Current version | Purpose |
|---|---|---|
| Dataset and prepared experiment | v5 | Filtered inputs, coverage, film split and comparison lists |
| Manual Ridge | v5 | Validation-selected parameters and held-out rating errors |
| Automatic Ridge | v6 | Fixed-parameter refit using all usable ratings under saved consent |
| Personal export | v2, schema 14 | Partial recovery, including historical interests. The reader also accepts schemas 12/13 and legacy v1 files. |

The app rejects v1–v4 models and falls back to `content-v3`. The database migration preserves previous interests under their original strategy IDs. Keep a database backup before upgrading. An automatic refit needs the local training environment and the matching `training/` directory, including `policy.json`.

For a manual experiment, set `SNAPSHOT` to the downloaded file, `EXPERIMENT` to a new private JSON path and `MODEL_DIR` to a new directory. Install the [training dependencies](#verification-and-performance) first.

```bash
./gradlew prepareTraining -PtrainingSnapshot="$SNAPSHOT" -PtrainingOutput="$EXPERIMENT"
.venv-training/bin/python training/train.py --input "$EXPERIMENT" --output "$MODEL_DIR" --data-kind personal
```

Review the partitions, coverage, limitations and errors in `model.json`. Activation is a separate action in **Modelo de recomendações** using the file and its checksum. A small sample cannot establish whether suggestions improved.

## Interface and navigation

Open `/` to reach `/app/`. The **Arquivo Óptico / Liquid Glass** interface uses local fonts, a responsive navigation rail or dock, a shared film reel and keyboard-accessible controls. Discovery and Rewatch show up to 25 films per page. Manual navigation crosses page boundaries. Automatic advance stays on the current page and pauses for interaction, reduced motion and hidden content. Clear **Avançar filmes automaticamente** under **Mais** to stop the film and camera motion.

In **Mais**, the list scrolls independently so **Fechar mais opções** stays visible on short screens and at 200% zoom. Click the button or press Escape to close the menu and return focus to **Mais**.

The interface draws on [Animate.css](https://github.com/animate-css/animate.css) and the MIT-licensed TypeScript engine from [Liquid Glass](https://github.com/bilalgursen/liquid-glass). JavaScript is required. Saved page addresses redirect to the current screen. Retired form submissions return HTTP 410 without replaying changes.

| Address | Workflow |
|---|---|
| `/` | Redirect to the current interface at `/app/` |
| `/app/` | Suggested session, recent activity and personal summary |
| `/app/history` | Filtered, paginated viewing history |
| `/app/movies/search`, `/app/movies/new` | Local search and registration |
| `/app/movies/{id}` | Identity, current reaction and session chronology |
| `/app/recommendations`, `/app/recommendations/rewatch` | Discovery and rewatch |
| `/app/statistics` | Consumption statistics |
| `/app/catalog/search`, `/app/catalog/update` | Public catalog and discovery-pool controls |
| `/app/imports` | Upload, reports and reconciliation |
| `/app/recommendations/model` | Model status, activation and learning consent |
| `/app/recommendations/comparison`, `/app/recommendations/training` | Strategy comparison and training preparation |
| `/app/data`, `/app/data/restore` | Export and restoration preview |

### Film synopses

Open a film's **Identidade e metadados** page and choose **Consultar metadados no Wikidata**. A successful update also attempts a Wikipedia plot and permitted image. The server uses the exact Wikidata identity, verifies the article association and saves a specific article revision. Ordinary page loads never query Wikipedia.

The app prefers Portuguese and labels an English fallback. Source and CC BY-SA 4.0 credits stay visible beside the text. Only a reduced synopsis is displayed. Plots longer than 600 characters end at a paragraph or word boundary within the first 500 characters, followed by an ellipsis; there is no full-text expansion control. Missing or unsupported sections show **Sinopse indisponível**; a provider failure keeps a previously saved copy and its consultation date. Wikipedia coverage is partial. Plot text can reveal the story and does not affect your ratings or recommendation scores.

Synopses persist in PostgreSQL and belong in a full database backup. They remain outside personal JSON and training files. Disable new lookup with `SYNOPSES_ENABLED=false`; saved text stays available. Reviewed YouTube trailers are handled separately through EVO-R08.

### Reviewed trailers

For a rated film with a reviewed link, choose **Assistir trailer**. The YouTube player opens inside a dialog without autoplay. **Fechar trailer** removes the player and returns focus; Escape works with focus in the application controls. When the player owns keyboard focus, return to the close button with Shift+Tab. The visible **Abrir no YouTube** link also handles removed, regional or non-embeddable videos. Missing links never block history or ratings.

Trailer links are imported from a private reviewed manifest, without a provider key or automatic title matching. Research checks both public metadata and the availability of the embed preview; an oEmbed response alone cannot establish that a video can be embedded. Known unavailable embeds stay outside the import-ready manifest. With the intended database environment already loaded, validate before applying:

```bash
./gradlew importTrailers -PtrailerManifest=/private/reviewed-trailers.json --offline --console=plain
```

The importer checks the canonical movie UUID, current rating, exact catalog identity, title and year in a single transaction. The default run returns `validated` and zero `applied`. Only `-PapplyTrailers=true` writes links and requires schema V18. The `applied` count includes inserts and updates accepted by PostgreSQL. An older review cannot replace a newer one and contributes zero writes.

The importer runs without migrations, provider requests or training. Full PostgreSQL backups preserve trailer metadata. Personal JSON and training files exclude it. YouTube playback and embedding permissions can change after a successful check.

### Catalog growth and progress

Open **Mais → Atualizar catálogo de descoberta** and select the general catalog or a known genre. **Atualizar candidatos no Wikidata** processes up to five pages of twenty entries and resumes the saved source continuation. A fresh run requires the explicit checkbox and preserves the local catalog. The general scope includes genres outside your declared preferences.

Each page saves independently. Later failures retain earlier pages; retry after the displayed pause. Runs distinguish partial progress, exhausted queries, the 10,000-result query limit and failures. Remaining pages stay unknown until the source ends the query. Results can change between source requests; no count represents all existing films. Verified country/year evidence and existing activity determine discovery eligibility.

**Cobertura local** shows which films have eligible, pending or blocked country and year data. Separate counts cover genres, film types, saved images, saved plots and reviewed trailer links. A preserved plot still counts after a temporary source failure. Removing a rating hides the trailer and removes it from the count. These figures describe local records. They cannot predict playback or recommendation quality.

The private BR collector now defaults to five new pages per invocation and accepts `--max-pages 1` through `50`. Audit saved progress without a key, HTTP or database changes:

```bash
python3 scripts/import-streaming-catalog.py --directory "$PRIVATE_CHECKPOINT_DIRECTORY" --audit
```

A separately authorized intake resumes exact-ID matching and database ingestion from compatible checkpoints. Growing manifests must preserve previous verified mappings; legacy checkpoints first require their original manifest. Country/year-eligible unseen works enter discovery without creating activity or consent. Keep checkpoints private and retain them separately from the database backup.

## Architecture and stack

```text
Angular /app/
  ├─ same-origin HTTP → Spring Boot → PostgreSQL
  │                        ├─ private artwork storage
  │                        ├─ Wikidata, Wikimedia Commons and Wikipedia
  │                        ├─ optional Brazil availability provider
  │                        └─ local model artifact ← Python Ridge
  └─ user-initiated frame → YouTube (privacy-enhanced mode)
```

The Java monolith groups code by capability. Explicit `/api/frontend/` contracts delegate to existing application services; Angular does not reproduce business rules. Flyway owns schema changes and Hibernate validates the schema. Angular AOT assets are packaged inside the executable JAR under `/ui/`; Node is needed only for building and testing.

| Component | Project configuration |
|---|---|
| Java / Spring Boot | Java 25; Boot 4.1.2 with BOM-managed dependencies |
| Build | Gradle Wrapper 9.8.2, Groovy DSL |
| Database | PostgreSQL 18.3 through Docker Compose; Flyway V1–V18 |
| Frontend | Angular 22.3.4; CLI/build 22.3.2; TypeScript 6.0.3; RxJS 7.8.2 |
| Build runtime | Node 22.23.4 in `frontend/.nvmrc`; npm 10+ |
| Verification | JUnit/Spring, real PostgreSQL/HTTP, Python unittest, Playwright 1.58.2/Chromium |
| Training | Python 3.12+; scikit-learn 1.10.0 and numerical dependencies pinned in `training/requirements.txt` |

These are pinned project versions, not a claim about the newest releases.

## Run locally

Install JDK 25, Docker with Compose, Node from `frontend/.nvmrc` and npm 10+. A prebuilt JAR needs Java, PostgreSQL and private database configuration. Python is optional for application use and required for training and the full verification suite.

From the repository root:

```bash
cp -n .env.example .env
```

Set a private `DB_PASSWORD`. Keep the default database user for a new installation. If changing `DB_PORT`, update the port in `DB_URL` as well. Use shell-compatible quoting: the commands below source the file. Spring does not load `.env` automatically.

```bash
docker compose up -d --wait
set -a
source .env
set +a
./gradlew bootRun
```

Open [Streaming History](http://127.0.0.1:8080/). For a first session, use **Cadastrar filme**, then record a viewing from the movie page. For discovery, open **Mais** and update the discovery catalog. A new database starts with an empty candidate pool. Application and database bind to loopback. Existing database volumes retain their original credentials; editing `.env` does not change the password inside an initialized volume.

To package and run with the same environment:

```bash
./gradlew bootJar
java -jar build/libs/streaming-history.jar
```

Gradle installs locked frontend dependencies when needed and packages the production build. `bootJar` alone does not run tests. npm may need network access even when Gradle uses `--offline`. `docker compose down` stops the database while preserving its named volume. A volume is persistence, not a backup.

## Configuration and data

| Variable | Purpose |
|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Private Spring database connection |
| `DB_PORT` | Host port for the personal Compose database |
| `CATALOG_ENABLED` | Allow new Wikidata requests; default `true` |
| `STREAMING_AVAILABILITY_API_KEY` | Optional backend-only availability credential |
| `POSTERS_ENABLED` | Allow explicit Wikimedia artwork queries; default `true` |
| `SYNOPSES_ENABLED` | Allow licensed Wikipedia plot lookup on explicit metadata refresh; default `true` |
| `POSTERS_DIRECTORY` | Private image directory; default `data/posters` |
| `TRAINING_PYTHON` | Local interpreter; default `.venv-training/bin/python` |

Learning consent is stored in PostgreSQL and survives restart. An absent, incompatible or stale manual model falls back to the baseline; an updating automatic model may retain its previous valid version. The UI exposes these states. Scores are not calibrated probabilities, and stored experiment metrics are not a fresh evaluation of the current library.

Local access has no login. Host/Origin validation, CSRF, strict CSP, private responses and explicit confirmations protect local workflows. Remote access requires a separate authentication and transport design. Ordinary discovery/history/image reads use local data; explicit catalog, availability, synopsis and artwork actions may contact their configured sources. No streaming password or cookie is needed.

Keep `.env`, source CSVs, personal exports, datasets, models, backups and logs private. The repository ignores their working directories. Font sources and licenses are included in `frontend/public/fonts/`. README text, project documentation, source comments and docstrings use English; product text remains in Brazilian Portuguese.

## Verification and performance

Prepare Python and the isolated browser once:

```bash
python3 -m venv .venv-training
.venv-training/bin/python -m pip install -r training/requirements.txt
npm ci --prefix frontend --no-audit --no-fund
npm run test:install --prefix frontend
```

Run complete deterministic verification:

```bash
./scripts/test-local.sh --offline --console=plain
```

The script generates a separate PostgreSQL Compose project and credentials, does not read the personal `.env`, and removes its resources on exit. It runs Java unit/MVC, real PostgreSQL/HTTP, Python training/collector tests, Playwright and the JAR build. Omit `--offline` for an initial dependency download.

Focused checks:

```bash
npm run build --prefix frontend
npm test --prefix frontend -- tests/visual-audit.spec.ts tests/visual-navigation.spec.ts
./gradlew test trainingTest catalogImportTest --offline --console=plain
./scripts/test-persistence.sh
```

The persistence script checks disposable container recreation and database dump/restore. Live-source smoke tasks remain separate: `catalogSmokeTest`, `synopsisSmokeTest` and `availabilitySmokeTest`; the last needs the private availability key.

From `frontend/`, `npm run measure --silent` measures the production build with fictional data, seven fresh Chromium contexts per 390/1440 px width, 4× CPU slowdown, reduced motion and loopback HTTP without network throttling. It reports readiness, observed paints, layout shifts, long tasks and separate raw/gzip/Brotli sizes for scripts/styles, fonts and illustration. It does not establish field Core Web Vitals, P95, INP or physical-device performance. Initial JS/CSS budgets remain 500 kB warning and 650 kB error.

### EVO-R08 verification

The complete local regression on 2 January 2027 passed **1,159 tests** in one run, with no failures or skips.

| Suite | Passed |
|---|---:|
| Java unit and MVC | 497 |
| PostgreSQL and HTTP integration | 248 |
| Python training | 31 |
| Catalog collector | 15 |
| Chromium | 368 |

The packaged JAR matched all 41 production UI files, 18 migrations and 267 compiled Java files. The PostgreSQL recovery rehearsal preserved the V18 associations. Restarting the isolated app retained the reviewed trailer and the source and dates of the saved synopsis.

The packaged interface passed checks at 320, 390, 768 and 1440 px, including catalog counts, reduced synopsis, keyboard navigation, click-only loading and fallback links. These checks use silent simulated frames. Actual playback depends on the video, region and provider permissions. The local review record is in `docs/verifications-plane/verification-evo-r08/audit.md`.

### EVO-R07 verification (historical)

The completed regression covers **1,120 passing cases**: 481 Java unit/MVC, 241 PostgreSQL/HTTP, 31 Python training, 15 collector and 352 distinct Chromium cases across the full and affected follow-up runs. A separate public-source check verified a real Wikipedia plot. V17 text/provenance survived database recovery and application restart. All 41 UI assets match the final JAR; the original packaged checks covered four widths, language, credits, missing states, export isolation and camera separation. EVO-R08 replaced the expandable plot with the reduced synopsis.

The retained evidence is in `docs/verifications-plane/verification-evo-r07/review.md`. Personal data and prior review installations were preserved. The author accepted EVO-R07 after local verification and approved its GitHub publication. Wikipedia coverage is partial, and trailers remain EVO-R08.

### EVO-R06 verification

The accepted catalog increment passed **1,081 tests**: 463 Java unit/MVC, 236 PostgreSQL/HTTP, 31 Python training, 15 collector and 336 Chromium. V16 checkpoint/outcome recovery and four-width packaged checks passed. The author approved and published EVO-R06; its historical evidence remains in `docs/verifications-plane/verification-evo-r06/review.md`.

### EVO-R05 verification

The current title-linked artwork revision passed **459 Java unit/MVC and 231 PostgreSQL/HTTP tests**. All 331 browser scenarios were verified across the complete attempt and the successful 67-case repeat after updating image-read fixtures. Reloads retain the film/image association; equal titles keep independent images. The four-width JAR review confirms one image beside the title, with no separate image panel or search control. Current evidence: `docs/verifications-plane/verification-evo-r05/placement-follow-up.md`.

Initial delivery receipt:

The local regression passed **1,059 tests**: 457 Java unit/MVC, 231 PostgreSQL/HTTP, 31 Python training, 12 collector and 328 Chromium cases. All 41 packaged UI assets matched the production build. Database recreation and dump/restore preserved image metadata; application restart retained the same image and checksum. The packaged review covered 320, 390, 768 and 1440 px, real artwork, visible credits, keyboard use, missing-image fallback and unchanged personal activity.

A minimal public-source check saved a permitted Metropolis poster. This establishes one working example, not universal coverage. Local evidence is in `docs/verifications-plane/verification-evo-r05/review.md`. The author accepted this increment and approved its GitHub publication.

### EVO-R04 verification

The local regression passed **1,024 tests**: 437 Java unit/MVC, 227 PostgreSQL/HTTP, 31 Python training, 12 collector and 317 Chromium cases. All 41 packaged UI assets matched the production build. Container recreation and PostgreSQL dump/restore preserved the profile. The final JAR review covered four widths, preference edits, an empty selection, both downloads and recovery preview.

Evidence is retained in `docs/verifications-plane/verification-evo-r04/review.md`. The author accepted this increment after local verification. Verification uses fictional data and does not establish personal recommendation quality. No personal model was promoted.

### Previous milestone: EVO-R03

The local regression passed **1,010 tests** with fictional data.

| Suite | Passed |
|---|---:|
| Java unit and MVC | 431 |
| PostgreSQL and HTTP integration | 223 |
| Python training and parity preparation | 29 |
| Catalog collector | 12 |
| Chromium | 315 |

All 41 UI assets in the executable JAR matched the production build. The packaged review covered four viewport widths, both recommendation lists, pagination, highlights, comparison, both downloads and the v2 recovery preview. The database migration and PostgreSQL dump/restore rehearsal passed. The local evidence is in `docs/verifications-plane/verification-evo-r03/review.md`.

On the frozen fictional split, the new grouped Ridge had a higher test MAE than the previous joint Ridge (6.67 versus 5.11 rating points). Only two films were held out for testing and the fixture contained no recognized subgenres. Separate tests cover subgenre scoring and director limits. No personal model was promoted. The regression excludes live providers and cannot establish personal recommendation quality.

## Optional offline calibration

With the training environment installed, compare the grouped Ridge model with a training-only intercept adjustment. This example uses the fictional experiment and requires a new output folder.

```bash
.venv-training/bin/python training/train.py --input training/fixtures/experiment.json --output build/calibration-example --data-kind fixture --calibrate
```

The experiment compares the grouped fit with median-residual adjustments, either keeping the bounded director contribution or setting it to zero. Validation MAE selects the variant and favors the uncalibrated grouped fit on ties. The test partition stays separate. The private artifact records the choice in `selection` and reports genre-only, genre-plus-type, grouped and training-median errors in `metrics.benchmarks`. Review the distribution of reactions alongside average error.

Omit `--calibrate` to use the standard grouped protocol. Both paths write inactive artifacts. Calibration never changes automatic training or saved consent.

## Backup and recovery

**Artwork requires a separate file backup.** Copy the private `POSTERS_DIRECTORY` alongside a matching PostgreSQL dump while application writes are stopped. The dump retains image associations and credits; image bytes remain in that directory. Verify object checksums before using a restored copy. A missing file falls back to local artwork and can be fetched again explicitly, subject to current source availability and permission. Personal JSON omits the media cache and binaries.

**Controle de dados** produces a private, **partial** `streaming-history-export-v2.json` file. Check the included, excluded and pending totals before downloading. Each linked film or distinct interest-only identity counts once. A local film without a verified association remains pending.

| Recovery option | What it preserves |
|---|---|
| Personal JSON v2 | Declared genre preferences, retained film identities, linked metadata, sessions and time precision, reactions, interests, dismissals and active import receipts for the retained sessions |
| Existing personal JSON v1 | Readable through the same preview and confirmation workflow. Current rules apply after restoration. |
| Full PostgreSQL dump | All stored films, unfiltered history, complete import and suppression records, schema, caches, learning settings and model |

The portable file omits unresolved import rows and suppressed origins. It rebuilds batch summaries from retained items, substitutes current film titles for raw import text and assigns a separate batch fingerprint. Reimporting the source CSV can open a new batch. Check overlaps before confirming any new sessions. Use the database dump to preserve the entire import ledger.

Validate the personal JSON in a separate installation with an empty database, including caches and any edited preference profile. The untouched initial preference row is allowed. Older files without a profile keep the six initial genres. The server retains the validated bytes for ten minutes, rechecks emptiness and restores all collections in one transaction after confirmation. An occupied destination returns HTTP 409. Limits are 50,000,000 bytes and 100,000 records per collection. Models, learning consent, discovery pools, ingestion runs/checkpoints, availability caches, datasets and credentials stay outside the portable file.

Create a new private PostgreSQL dump from the project root:

```bash
umask 077
mkdir -p backups
backup_file="backups/streaming-history-$(date -u +%Y%m%dT%H%M%SZ).dump"
(set -o noclobber; docker compose exec -T db sh -c \
  'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=custom' > "$backup_file")
```

Verify the command's exit status. Rehearse restoration into a newly created database and compare collections, identities and temporal fields before using it. Keep roles and `.env` separately, and copy verified backups to another device under your control. A partial file does not prove a successful backup. No automatic backup schedule is configured.

## Project map and documentation

| Path | Responsibility |
|---|---|
| `frontend/src/app/` | Standalone pages, contracts, routing and shared film reel |
| `frontend/src/*.css` | Visual system and responsive preferences |
| `frontend/public/` | Local fonts, licenses and artwork |
| `frontend/tests/` | Fictional browser scenarios and fixture server |
| `src/main/java/com/mayezer/streaminghistory/` | Domain capabilities, HTTP adapters and local security |
| `src/main/resources/db/migration/` | Versioned Flyway migrations through V18 |
| `src/main/java/com/mayezer/streaminghistory/media/` | Licensed artwork and plot lookup, local storage, reviewed trailer import and read services |
| `src/main/java/com/mayezer/streaminghistory/frontend/LegacyRouteController.java` | Read-only redirects for saved addresses; explicit rejection of retired forms |
| `src/test/`, `src/integrationTest/` | Fixtures and real database/HTTP verification |
| `training/` | Ridge preparation, training, evaluation and parity |
| `scripts/` | Disposable verification, persistence and catalog collection |
| `.github/workflows/` | CI and tested tag-based releases |
| `docs/` | Complete English project documentation and retained historical planning/verification records |

The local documentation is in English. Start with `docs/README.md` and `docs/PROJECT-OVERVIEW.md` for the end-to-end workflows. The complete reference lives in `docs/PROJECT.md`. See `docs/MEDIA.md` for artwork sources/storage, `docs/API.md` for HTTP contracts, `docs/REQUIREMENTS.md` for acceptance criteria, `docs/UI-MOTION.md` for interface behavior and `docs/BACKUP.md` for recovery. The evidence index is `docs/verifications-plane/README.md`. These files remain local under the existing Git exclusion for `docs/`. This README is the public guide.

Before planning, implementing or reviewing a new increment, read `docs/INCREMENT-RULES.md` and `docs/AGENTS.md`. The `docs/EVOLUTION.md` roadmap records published EVO-R01 through EVO-R07, the current reduced-synopsis refinement, locally implemented EVO-R08 reviewed trailers, and remaining personal evaluation and broader source coverage. `docs/SYNOPSES.md` describes text identity, permission, presentation and recovery. `docs/CATALOG.md` describes ingestion, counters, limits and recovery. `docs/TRAILERS.md` documents reviewed link import, local playback, privacy and keyboard limits.

## Delivery and scope

CI runs deterministic checks, disposable persistence rehearsal and the executable-JAR build on pushes to `main`, pull requests and manual runs. A stable version tag invokes the separate release workflow, checks ancestry/version/checksum and publishes the tested JAR and checksum. Local builds do not create a tag or release.

The current product has one local profile and supports **films**. Series/episode tracking, multi-user accounts, remote hosting and broader source coverage remain future work. Availability is partial; an offer does not prove inclusion in a subscription. Synthetic tests do not establish recommendation-quality improvements.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history). Publication requires the author’s approval for each increment.
