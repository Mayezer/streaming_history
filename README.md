# Streaming History

A personal application for keeping movie viewing history and ratings in one place. Future milestones will recommend unwatched movies and show where to watch them in Brazil. Built by Mayezer Santana de Souza as a learning and Software Engineering portfolio project.

**Current milestone: M1.1 — local history completed and validated.** Register local movies, record individual viewings, search and filter history, and edit or delete a specific viewing. The application interface is in Brazilian Portuguese. Ratings, imports, external catalog integration, and recommendations belong to later milestones.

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

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). PostgreSQL and the application listen only on loopback. Flyway applies the immutable V1 migration and the new V2 history migration. V2 adds tables and indexes without changing existing movie identities. Use a dedicated database.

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

### Current validation evidence — 18 December 2026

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

It seeds one fictional movie and three viewings with different temporal precision, recreates the container with `--force-recreate`, then repeats with `down`/`up`. It requires new container IDs, the same named volume, and byte-identical snapshots of all fixture records, including null times, platform, and command identity. Cleanup removes only the isolated test project's resources. CI runs this check after the Gradle suite. It applies V1/V2 directly with `psql`; Flyway behavior is covered by the integration suite above. No personal database is accessed. Hosted CI results are available through [GitHub Actions](https://github.com/Mayezer/streaming_history/actions).

## Use the local history

1. Open **Filmes locais** to search by title and optional year, or **Cadastrar filme** to create a local identity. Equal titles never automatically merge works; creating a movie does not record consumption.
2. Open a movie and choose **Registrar visualização**. Enter its date, known temporal precision, optional platform, and completion status. Unknown completion stays unknown; date-only events keep all time fields empty.
3. Register a distinct session with a new form. A second session on the same day requires explicit confirmation. Repeating the same submitted form returns the same event; a changed payload or replay after deletion returns a conflict.
4. Use **Histórico** to filter by title, inclusive date range, platform name, and minimum/maximum viewing count. Sort by last date, title, or count. Counts and last dates refer to events matching these filters; the movie detail shows all-time totals. Lists use 25 items per page with stable UUID tie-breaking.
5. Edit or explicitly confirm deletion of an individual viewing. Stale versions return HTTP 409; removing a viewing preserves the movie and other sessions. Date-only, local-time, and known-offset precision remain distinct. Known offsets are entered in minutes; the computer's timezone is never assumed.

POST forms use CSRF protection, escaped user content, and redirect after success. Errors are shown in Portuguese with a reference identifier. Platforms are optional local labels, not verified streaming availability. Genre, director, rating filters, import provenance, and restoring/exporting data await their respective milestones. Existing ratings do not exist yet in this schema.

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
| `src/main/java/com/mayezer/streaminghistory` | Application entry point, local security, MVC pages, and history services/repositories |
| `src/main/resources/db/migration` | Versioned Flyway migrations |
| `src/main/resources/templates` | Thymeleaf pages |
| `src/main/resources/static` | Local CSS |
| `src/test` | Tests without a real database |
| `src/integrationTest` | Tests with real PostgreSQL and an HTTP server |
| `compose.yaml` | Local PostgreSQL with a persistent volume |
| `compose.test.yaml` | Isolated disposable PostgreSQL for tests |
| `scripts/test-local.sh` | Complete verification with a disposable Compose project |
| `.github/workflows` | CI and tag-triggered delivery through GitHub Releases |
| `docs/` | PRD, FSD, STATUS, ERRORS, and project instructions |

The README stays in the project root and is written in English, as requested by the author. Other Markdown documents remain in `docs/`. Project documentation and the application interface are in Brazilian Portuguese.

## Planning and publication

Local planning documents: `docs/PRD.md`, `docs/FSD.md`, `docs/STATUS.md`, `docs/ERRORS.md`, and `docs/AGENTS.md`. The existing project configuration excludes `docs/` from Git; these files are available in the local workspace.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history).

Each increment is published to GitHub after its tests are approved. M1.1 passed all 65 tests in the author's terminal and is approved for publication under the agreed workflow. Tokens, `.env`, real viewing history, database dumps, datasets, and private models stay out of Git. The next milestone, M1.2, adds optional personal ratings and requires the author's instruction to begin.
