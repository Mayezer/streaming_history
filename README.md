# Streaming History

A local application for organizing movie viewing history, recording personal reactions and discovering what to watch next. Built by **Mayezer Santana de Souza** as a Software Engineering learning and portfolio project.

Spring Boot handles the domain and HTTP workflows, PostgreSQL stores personal data, Angular supplies the interface, and an optional local Ridge model learns from explicit preferences. The interface is in Brazilian Portuguese. The complete project documentation is in English.

**Delivery status:** VIS-00–12 are complete and the author has approved the visual tests and GitHub publication. The Angular interface is now the only interface. Opening `/` redirects to `/app/`; saved classical page addresses open the corresponding current screen.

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

Movie identity, viewing activity, personal rating and recommendation score remain separate. Zero is a valid rating; an absent rating stays absent. Registering a movie or editing its local rating does not create a viewing. The explicit “Já assisti — dar nota” discovery flow records a first viewing when needed; an omitted date remains unknown. Unknown dates retain their original precision without invented times or timezones.

## Interface and navigation

The **Arquivo Óptico / Liquid Glass** system uses local fonts, a dark cinema palette, restrained glass surfaces and a shared decorative clapperboard. The film strip fills the available width with up to three films per desktop group, adapting to two or one on smaller spaces. It advances through consecutive groups with physical transport and finite animation bursts. Previous/next and direct selection remain available; focus, pointer interaction, hidden tabs, off-screen display and reduced motion suspend automatic progression.

In **Mais**, clear **Avançar filmes automaticamente** to stop automatic film changes and camera motion. The browser stores only this preference for the feature. Reduced motion still takes priority. A keyboard shortcut before the recommendation reel goes directly to the ranking. The reel keeps up to six films mounted at once. Discovery and Rewatch show up to 25 films per page in server order. Use **Anterior** and **Próxima** to change pages. Manual reel controls can cross page boundaries. Automatic advance stays on the current page.

The workspace fills the monitor with responsive gutters, from mobile to ultrawide. Desktop uses a floating rail; mobile uses a dock and **Mais** for secondary workflows. A cyan outline marks the active destination on the shared glass lens. When no destination matches, the lens stays hidden. Action buttons respond with elastic motion and pointer light, and Mais grows into its panel. An original camera on a tripod projects toward the actual highlighted film.

Motion draws on [Animate.css](https://github.com/animate-css/animate.css) and the MIT-licensed standalone TypeScript engine from [Liquid Glass](https://github.com/bilalgursen/liquid-glass). CSS draws the glass while the original TypeScript spring laws provide interaction. Startup does not initialize WebGL, compile shaders or capture the page into canvases. Native controls, visible keyboard focus, reduced motion/transparency, forced colors and the self-only CSP remain supported. Day/month/year Date Reel wheels retain native ISO form values, validation and direct keyboard editing; empty and ambiguous months cannot be confirmed. If the main bundle fails to load, **Recarregar página** retries the current route. JavaScript is required; a disabled-script message explains how to enable it. No React/UI SDK dependency or remote fonts are added. Local implementation details are documented in `docs/UI-MOTION.md`.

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
cp .env.example .env
```

Set a private `DB_PASSWORD`. Keep the default database user for a new installation. If changing `DB_PORT`, update the port in `DB_URL` as well. Use shell-compatible quoting: the commands below source the file. Spring does not load `.env` automatically.

```bash
docker compose up -d --wait
set -a
source .env
set +a
./gradlew bootRun
```

Open [Streaming History](http://127.0.0.1:8080/). Application and database bind to loopback. Existing database volumes retain their original credentials; editing `.env` does not change the password inside an initialized volume.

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

**Latest regression — 981 tests passed** across 422 Java unit/MVC, 214 PostgreSQL/HTTP, 22 Python training, 12 collector and 311 Playwright cases. All 40 browser files matched the final JAR byte for byte. Initial JS/CSS including startup measured 435,365 raw bytes. The local audit and regression evidence is in `docs/verifications-plane/verification-discovery-optics/review.md`.

During the preceding single-interface consolidation, the packaged application passed 42 route/viewport checks. All 267 compiled/resource entries and 39 frontend assets matched that JAR. Initial JS/CSS was 430,644 raw bytes. That evidence is retained locally in `docs/verifications-plane/verification-new-interface/review.md`. It checks saved-address redirects, retired form rejection, unchanged JSON workflows, database integrity and the complete visual system. Classical presentation-only tests were retired with their deleted adapters; database workflow checks were migrated to the current JSON contracts. Historical VIS and rounded-film receipts remain separate and are not added to current totals.

The Angular build uses `ng build` directly. The JAR contains the current AOT assets, local fonts, licenses and artwork. Thymeleaf, classical templates, the old CSS/JavaScript and duplicate classical bundles have been removed. Saved GET addresses retain encoded filters, pagination and identity; the old export bookmark redirects to the current export endpoint. Retired form submissions return 410 after the existing CSRF/origin checks, with no automatic replay. Use the current screen and check state before submitting again.

Timing samples below belong to the preceding visual review, before the interface consolidation; they are historical measurements rather than results for the current build.

| Lab median | 390 px | 1440 px |
|---|---:|---:|
| Start-page readiness | 446.0 ms | 454.4 ms |
| History navigation readiness | 225.7 ms | 226.7 ms |
| Observed layout shift | 0.0529 | 0.0208 |

These measurements follow the limited lab protocol above. Separate runner sessions do not establish a controlled speed comparison. Accessibility checks use Chromium and emulated preferences; they do not constitute accessibility certification, real screen-reader testing or other-engine/physical-device validation. Earlier receipts remain available in local documentation.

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

The complete English documentation starts at `docs/README.md`. `docs/PROJECT.md` covers the whole product, domain rules, architecture, database, installation, every workflow, recommendations/training, security, testing, CI/CD and maintenance. `docs/REQUIREMENTS.md` preserves product requirement and acceptance IDs in English; `docs/API.md` documents the implemented HTTP contracts; `docs/BACKUP.md` gives operational recovery instructions. Original PRD/FSD and status/error records remain as historical source material, and the visual plan tracks VIS-00–12. Earlier English milestone receipts are preserved in `docs/PROJECT-HISTORY.en.md`. Existing repository policy keeps `docs/` local and ignored by Git; this README is the public entry point.

## Delivery and scope

CI runs deterministic checks, disposable persistence rehearsal and the executable-JAR build on pushes to `main`, pull requests and manual runs. A stable version tag invokes the separate release workflow, checks ancestry/version/checksum and publishes the tested JAR and checksum. Local builds do not create a tag or release.

The current product has one local profile and supports **films**. Series/episode tracking, multi-user accounts, remote hosting and broader source coverage remain future work. Availability is partial; an offer does not prove inclusion in a subscription. Synthetic tests do not establish recommendation-quality improvements.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history). Each increment is sent only after approval of its tests. The author approved the VIS redesign and explicitly authorized publication after consolidating the application on the current interface.
