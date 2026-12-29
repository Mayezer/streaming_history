# Streaming History

Streaming History is a local movie diary and recommendation app by **Mayezer Santana de Souza**. Keep a record of each viewing, import Netflix history, rate films and see why the app suggests a title. One Spring Boot application serves the Brazilian Portuguese Angular interface and stores the library in PostgreSQL. Optional Ridge training runs locally.

[Run locally](#run-locally) · [Recommendation rules](#recommendation-rules) · [Verification](#verification-and-performance) · [Recovery](#backup-and-recovery) · [Project map](#project-map-and-documentation)

**Current increment — EVO-R01.** Recommendations require a confirmed original release year of **1985 or later**. The cutoff applies across the application and offline comparisons. Your earlier viewing history and ratings remain available.

## Features

- **Personal library:** register distinct films, search local titles and maintain individual viewing sessions, including rewatches and unknown dates.
- **Personal reactions:** Deslike, Uma vez só, Like and Amei, with explicit removal and conflict handling.
- **Netflix import:** upload viewing-history CSV, review uncertain identities and overlap decisions, and resume interrupted batches with provenance retained.
- **Discovery and rewatch:** separate rankings with actual explanations, interest controls, dismissals and locally cached availability.
- **Wikidata catalog:** search public identities and confirm associations without replacing personal titles or merging films by title.
- **Brazil availability:** optional, on-demand provider lookup with source, modality, dates and coverage limits.
- **Local recommendations:** deterministic baseline or versioned Ridge model with Python/Java prediction parity; automatic learning requires explicit consent.
- **Statistics:** period filters and annual/genre distributions with exact text tables.
- **Data control:** private personal export, restoration preview and atomic restoration into an empty destination after explicit confirmation.

## Recommendation rules

The server checks eligibility before it scores films, chooses the top ten or builds a page. The home suggestion and spotlight use the same discovery ranking. A retained model, an unavailable provider or an empty list cannot relax the cutoff.

| Film | Discovery | Rewatch | History and personal export |
|---|---|---|---|
| Released in 1984, including a later reissue | Excluded | Excluded | Preserved |
| Released in 1985 or later | Eligible if in the pool, unseen, unrated and undismissed | Eligible if watched or rated and undismissed | Preserved |
| Missing catalog year or conflicting personal year | Pending | Pending | Preserved |

The app uses the earliest non-deprecated Wikidata release statement precise to at least the year. New catalog reads include earlier dates even when a later statement has preferred rank. Previously cached records retain their stored year until explicitly refreshed. A local year alone cannot confirm a release. **Descobrir filmes**, **Rever filmes** and **Comparar estratégias** explain the cutoff and show exclusion counts.

A score estimates affinity. It never changes a personal rating. Zero is a valid rating and an unrated film stays unrated. Registering a film or changing a local reaction creates no session. **Já assisti — dar nota** records the first viewing when needed and preserves an unknown date if omitted.

### Training compatibility

Use a fresh private snapshot from **Dados para treino** and regenerate the experiment with the current tools. The v2 dataset records the confirmed year and limits the candidate pool. The v2 experiment compares the same candidates in Java and Python. Older rated films still supply learning evidence. Year is an eligibility rule and does not enter the Ridge features.

The new input fingerprint can mark an existing manual model stale. The application then uses the content baseline until a newly trained model is reviewed and activated. Automatic refits require saved consent and keep the last valid model available under the same year rule. The personal recovery file remains v1.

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

## Architecture and stack

```text
Angular /app/
                 │ same-origin HTTP
Spring controllers → application services → PostgreSQL
                              │
                Wikidata / optional BR availability
                              │
                local model artifact ← Python Ridge
```

The Java monolith groups code by capability. Explicit `/api/frontend/` contracts delegate to existing application services; Angular does not reproduce business rules. Flyway owns schema changes and Hibernate validates the schema. Angular AOT assets are packaged inside the executable JAR under `/ui/`; Node is needed only for building and testing.

| Component | Project configuration |
|---|---|
| Java / Spring Boot | Java 25; Boot 4.1.2 with BOM-managed dependencies |
| Build | Gradle Wrapper 9.8.2, Groovy DSL |
| Database | PostgreSQL 18.3 through Docker Compose; Flyway V1–V12 |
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
| `TRAINING_PYTHON` | Local interpreter; default `.venv-training/bin/python` |

Learning consent is stored in PostgreSQL and survives restart. An absent, incompatible or stale manual model falls back to the baseline; an updating automatic model may retain its previous valid version. The UI exposes these states. Scores are not calibrated probabilities, and stored experiment metrics are not a fresh evaluation of the current library.

Local access has no login. Host/Origin validation, CSRF, strict CSP, private responses and explicit confirmations protect local workflows. Remote access requires a separate authentication and transport design. Ordinary discovery/history reads use local data; explicit catalog/availability actions may contact their configured sources. No streaming password or cookie is needed.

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

The persistence script checks disposable container recreation and database dump/restore. Live-source smoke tasks remain separate: `catalogSmokeTest` and `availabilitySmokeTest`; the latter needs the private availability key.

From `frontend/`, `npm run measure --silent` measures the production build with fictional data, seven fresh Chromium contexts per 390/1440 px width, 4× CPU slowdown, reduced motion and loopback HTTP without network throttling. It reports readiness, observed paints, layout shifts, long tasks and separate raw/gzip/Brotli sizes for scripts/styles, fonts and illustration. It does not establish field Core Web Vitals, P95, INP or physical-device performance. Initial JS/CSS budgets remain 500 kB warning and 650 kB error.

**EVO-R01 verification passed all 988 tests.** The run covered 424 Java unit and MVC tests, 216 PostgreSQL and HTTP tests, 23 Python training tests, 12 catalog collector tests and 313 Chromium cases. All 41 packaged UI files matched the production build. Tests use fictional records. Browser coverage includes keyboard navigation, narrow screens, reduced motion, errors and empty lists. Keep live-provider checks separate from deterministic CI.

The local EVO-R01 verification report is in `docs/verifications-plane/verification-evo-r01/review.md`. It covers the 1984/1985 boundary, missing and conflicting years, retained models, both downloads and the packaged application. Historical measurements and visual audits remain in their original reports.

## Optional offline calibration

With the training environment installed, compare the original Ridge with a one-parameter adjustment. This example uses the fictional experiment and requires a new output folder.

```bash
.venv-training/bin/python training/train.py --input training/fixtures/experiment.json --output build/calibration-example --data-kind fixture --calibrate
```

For each alpha, the experiment compares ordinary Ridge with two variants that freeze genre weights, cap director weights at zero or ±0.25 and estimate the intercept from the median training residual. Validation MAE selects the result and favors the original on ties. The private JSON records the choice in `selection` and compares it with ordinary Ridge and the training median in `metrics.benchmarks`. Test ratings never select parameters. Review error across reaction levels before considering activation. A lower overall error can hide weaker predictions for less common reactions.

Omit `--calibrate` for the original protocol. Both paths write inactive models. Automatic training, saved consent and Java scoring stay unchanged.

## Backup and recovery

**Controle de dados** exports versioned private JSON, preserving identities, viewing precision, ratings, feedback, import decisions and active/suppressed provenance. It excludes availability caches, discovery pools, models, datasets, credentials and learning consent. Limits: 50,000,000 bytes and 100,000 records per collection.

Restoration uses a read-only preview, ten-minute session expiry, retained bytes and explicit confirmation. The destination must be empty, including caches. The transaction rechecks emptiness and restores all collections together; an occupied destination returns 409. It never overwrites the current installation. Models and learning use their separate reviewed workflows.

A full PostgreSQL backup also preserves schema, caches, learning settings and the stored model. Create a new private dump from the project root:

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
| `src/main/resources/db/migration/` | Versioned Flyway migrations |
| `src/main/java/com/mayezer/streaminghistory/frontend/LegacyRouteController.java` | Read-only redirects for saved addresses; explicit rejection of retired forms |
| `src/test/`, `src/integrationTest/` | Fixtures and real database/HTTP verification |
| `training/` | Ridge preparation, training, evaluation and parity |
| `scripts/` | Disposable verification, persistence and catalog collection |
| `.github/workflows/` | CI and tested tag-based releases |
| `docs/` | Complete English project documentation and retained historical planning/verification records |

The local documentation is in English. Start with `docs/README.md` and the new `docs/PROJECT-OVERVIEW.md` for the end-to-end workflows. The complete reference lives in `docs/PROJECT.md`. See `docs/API.md` for HTTP contracts, `docs/REQUIREMENTS.md` for acceptance criteria, `docs/UI-MOTION.md` for interface behavior and `docs/BACKUP.md` for recovery. The evidence index is `docs/verifications-plane/README.md`. These files remain local under the existing Git exclusion for `docs/`. This README is the public guide.

Before planning, implementing or reviewing a new increment, read `docs/INCREMENT-RULES.md` and `docs/AGENTS.md`. The `docs/EVOLUTION.md` roadmap marks EVO-R01 complete and tracks the remaining work on eligibility, preferences, training, catalog coverage, exports and media.

## Delivery and scope

CI runs deterministic checks, disposable persistence rehearsal and the executable-JAR build on pushes to `main`, pull requests and manual runs. A stable version tag invokes the separate release workflow, checks ancestry/version/checksum and publishes the tested JAR and checksum. Local builds do not create a tag or release.

The current product has one local profile and supports **films**. Series/episode tracking, multi-user accounts, remote hosting and broader source coverage remain future work. Availability is partial; an offer does not prove inclusion in a subscription. Synthetic tests do not establish recommendation-quality improvements.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history). Publication requires the author’s approval for each increment.
