# Streaming History

A personal application for keeping movie viewing history and ratings in one place. Future milestones will recommend unwatched movies and show where to watch them in Brazil. Built by Mayezer Santana de Souza as a learning and Software Engineering portfolio project.

**Current milestone: M1.2 — personal ratings completed and validated.** Register local movies and individual viewings, manage an optional current personal rating, and search/filter history. The application interface is in Brazilian Portuguese. Imports, external catalog integration, and recommendations belong to later milestones.

## Technology stack

| Component | Pinned version or configuration |
|---|---|
| Java | Toolchain 25 |
| Spring Boot | 4.1.2; BOM-managed Spring, JPA, Flyway, and test dependencies |
| Gradle | Wrapper 9.8.2, BIN distribution, official SHA-256 checksums |
| Database | PostgreSQL 18.3 in Docker Compose; persistent local database and isolated disposable test database |
| User interface | Spring MVC and Thymeleaf |
| Database migrations | Flyway with PostgreSQL support; Hibernate set to `validate` |
| Testing | JUnit Jupiter, Spring MVC Test, Spring Security Test, and real PostgreSQL |

The application uses one local personal profile. It listens on `127.0.0.1:8080`, validates Host and Origin, keeps CSRF protection enabled, and applies security headers. Local access does not require login. Network access requires a separate authentication and transport security milestone.

Dependencies use the pinned Spring Boot BOM. Version upgrades will be evaluated in subsequent milestones with the relevant tests.

## Prerequisites

- JDK 25 available through `java` and `javac`, or configured through `JAVA_HOME`.
- Docker with Docker Compose and a running, accessible daemon.
- Internet access for the first Wrapper run, missing dependencies, and the PostgreSQL image.
- Bash and Python 3 for the disposable local test workflow.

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

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). PostgreSQL and the application listen only on loopback. Flyway applies V1 (movie identities), V2 (viewing history), and V3 (personal ratings). V1/V2 remain unchanged. V3 adds a separate ratings table and leaves existing movies and viewings unrated. Use a dedicated database.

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

Packaging alone does not run the test suite.

## Tests

Run tests that do not require a real database or HTTP server:

```bash
./gradlew test
```

For the full check with a disposable PostgreSQL database:

```bash
./scripts/test-local.sh
```

The script uses `compose.test.yaml`, a unique Compose project, a random private password, a loopback port assigned by Docker, and temporary database storage. It runs `clean check bootJar`, then removes only that test project. It does not load your personal `.env` or attach the application data volume. Docker daemon access is required; a failure exits before Gradle runs. The `check` task requires integration test variables and never silently skips database tests.

Alternatively, use an **exclusive test PostgreSQL database**, empty on the first run, and set `TEST_DB_URL`, `TEST_DB_USERNAME`, and `TEST_DB_PASSWORD` before running `./gradlew check`. Never point this workflow at your personal application database.

Gradle reports after a complete run:

- `build/reports/tests/test/index.html`
- `build/reports/tests/integrationTest/index.html`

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

It seeds one fictional movie, a personal zero rating, and three viewings with different temporal precision, recreates the container with `--force-recreate`, then repeats with `down`/`up`. It requires new container IDs, the same named volume, and byte-identical snapshots of all fixture records, including the rating, versions, null times, platform, and command identity. Cleanup removes only the isolated test project's resources. CI runs this check after the Gradle suite. It applies V1/V2/V3 directly with `psql`; Flyway behavior is covered by the integration suite. The M1.2 fixture adds the zero rating to this separate container-recreation check; consult the hosted CI result for that scenario. No personal database is accessed. Hosted CI results are available through [GitHub Actions](https://github.com/Mayezer/streaming_history/actions).

## Use the local history

1. Open **Filmes locais** to search by title and optional year, or **Cadastrar filme** to create a local identity. Equal titles never automatically merge works; creating a movie does not record consumption.
2. Open a movie and choose **Registrar visualização**. Enter its date, known temporal precision, optional platform, and completion status. Unknown completion stays unknown; date-only events keep all time fields empty.
3. Register a distinct session with a new form. A second session on the same day requires explicit confirmation. Repeating the same submitted form returns the same event; a changed payload or replay after deletion returns a conflict.
4. Use **Histórico** to filter by title, inclusive date range, platform name, and minimum/maximum viewing count. Sort by last date, title, or count. Counts and last dates refer to events matching these filters; the movie detail shows all-time totals. Lists use 25 items per page with stable UUID tie-breaking.
5. Open a movie to set **Minha nota**, an optional current opinion from 0 to 10 with at most one decimal. Both `9,5` and `9.5` are accepted; `0` is a real rating and **Sem nota** means no rating exists. Empty, out-of-range, exponential, or overprecise input is rejected without rounding or deleting the previous score. Use **Remover nota** explicitly. Rating a movie never records a viewing.
6. Filter history by an inclusive minimum/maximum personal rating, or select **Somente filmes sem nota** with the rating range empty. Zero-rated movies are excluded from the unrated filter. Rating filters preserve event counts and pagination.
7. Edit or explicitly confirm deletion of an individual viewing. Stale versions return HTTP 409; removing a viewing preserves the movie, personal rating, and other sessions. Date-only, local-time, and known-offset precision remain distinct. Known offsets are entered in minutes; the computer's timezone is never assumed.

Rating changes and removals also reject stale versions with HTTP 409, including forms opened before a rating was removed and recreated. Reload the movie after a conflict. Removing a rating preserves all viewing events.

POST forms use CSRF protection, escaped user content, and redirect after success. Errors are shown in Portuguese with a reference identifier. Platforms are optional local labels, not verified streaming availability. Genre/director filters, import provenance, and restoring/exporting data await their respective milestones. Personal ratings are stored as exact integer tenths; public scores and recommendation scores do not populate them.

## CI and releases

GitHub Actions workflows are included before the first commit:

| Workflow | Trigger | Result |
|---|---|---|
| `.github/workflows/ci.yml` | Push to `main`, pull request, manual run, or a release workflow call | Java 25, disposable PostgreSQL 18.3, Wrapper checksum validation, `clean check bootJar`, test reports, executable JAR, and SHA-256 checksum |
| `.github/workflows/release.yml` | Push of a stable version tag such as `v0.1.0` | Validate the tag and its `main` ancestry, run CI again, then publish the tested JAR and checksum as GitHub Release assets |

CI runs on Ubuntu with Temurin 25 and its own PostgreSQL service container. It receives only test database settings; personal database or streaming credentials are not required. Test reports are retained for 7 days, including reports available after a failing build. Successful JAR/checksum artifacts are retained for 14 days.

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
| `src/main/java/com/mayezer/streaminghistory` | Application entry point, local security, MVC pages, history, and personal rating services/repositories |
| `src/main/resources/db/migration` | Versioned Flyway migrations |
| `src/main/resources/templates` | Thymeleaf pages |
| `src/main/resources/static` | Local CSS |
| `src/test` | Tests without a real database |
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

Each increment is published to GitHub after its tests are approved. M1.1 passed all 65 tests in the author's terminal and is approved for publication under the agreed workflow. Tokens, `.env`, real viewing history, database dumps, datasets, and private models stay out of Git. M1.2 passed all 112 tests in the author's terminal and is approved for publication under the agreed workflow. M1.3 (external catalog) requires a separate instruction and resolution of its integration prerequisites.
