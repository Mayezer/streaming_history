# Streaming History

A personal application for keeping movie viewing history and ratings in one place. Future milestones will recommend unwatched movies and show where to watch them in Brazil. Built by Mayezer Santana de Souza as a learning and Software Engineering portfolio project.

**Current milestone: M1.0 — foundation completed and validated.** This delivery includes a Spring MVC application, a Brazilian Portuguese landing page, local configuration, security, and the first database migration. Movie and viewing management belongs to M1.1. Ratings, imports, external catalog integration, and the recommendation model will follow in later milestones.

## Technology stack

| Component | Pinned version or configuration |
|---|---|
| Java | Toolchain 25 |
| Spring Boot | 4.1.2; BOM-managed Spring, JPA, Flyway, and test dependencies |
| Gradle | Wrapper 9.8.2, BIN distribution, official SHA-256 checksums |
| Database | PostgreSQL 18; integration tested against PostgreSQL 18.3 |
| User interface | Spring MVC and Thymeleaf |
| Database migrations | Flyway with PostgreSQL support; Hibernate set to `validate` |
| Testing | JUnit Jupiter, Spring MVC Test, Spring Security Test, and real PostgreSQL |

The application uses one local personal profile. It listens on `127.0.0.1:8080`, validates Host and Origin, keeps CSRF protection enabled, and applies security headers. Local access does not require login. Network access requires a separate authentication and transport security milestone.

Dependencies use the pinned Spring Boot BOM. Version upgrades will be evaluated in subsequent milestones with the relevant tests.

## Prerequisites

- JDK 25 available through `java` and `javac`, or configured through `JAVA_HOME`.
- A local PostgreSQL 18 instance and a dedicated application database.
- Internet access for the first Wrapper run and dependencies missing from the cache.
- For disposable database tests: Linux/macOS, Bash, Python 3, and `initdb`, `pg_ctl`, and `createdb` on `PATH`.

A global Gradle installation is not required. The local test workflow uses native PostgreSQL and does not require Docker, streaming accounts, catalog tokens, or paid services.

## Run locally

In an administrative PostgreSQL session, create a dedicated role and database if they do not already exist. Use the interactive `psql` command to set the password:

```sql
CREATE ROLE streaming_history LOGIN;
\password streaming_history
CREATE DATABASE streaming_history OWNER streaming_history;
```

Keep PostgreSQL restricted to loopback and use password authentication (`scram-sha-256`). Configure your existing PostgreSQL installation separately; the application does not modify the system service.

From the project root:

```bash
cp .env.example .env
```

Set `DB_PASSWORD` in your local file and adjust `DB_URL` and `DB_USERNAME` if needed. Keep this file out of Git. Load the variables in the same terminal before starting the application; Spring Boot does not load `.env` automatically:

```bash
set -a
source .env
set +a
./gradlew bootRun
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). On the first startup, Flyway should apply `V1__create_movie.sql` to an empty database. This migration creates local movie identity with a UUID, optional user-supplied title/year, technical timestamps, and a version. It does not insert movies or provide movie management through the interface yet. Use a dedicated database.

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

For complete M1.0 validation, run as a regular, non-root user:

```bash
./scripts/test-local.sh
```

The script creates a temporary PostgreSQL cluster with a random password, an available loopback port, and a dedicated database. It runs `clean check bootJar`, then stops and removes the cluster on exit. It does not use your personal `DB_URL`. The `check` task includes integration tests and fails when test database variables are missing; it does not silently skip those tests.

Alternatively, use an **exclusive test PostgreSQL database**, empty on the first run, and set `TEST_DB_URL`, `TEST_DB_USERNAME`, and `TEST_DB_PASSWORD` before running `./gradlew check`. Configure the password locally without adding it to shared commands or documents. Never point this workflow at your personal application database.

Standard reports, available after running Gradle tests:

- `build/reports/tests/test/index.html`
- `build/reports/tests/integrationTest/index.html`

Tests cover Host/Origin validation, the MVC page, security headers, and CSRF. Integration tests cover real HTTP startup, migration/re-execution, and table integrity in PostgreSQL.

### Validation evidence

Latest validation: **18 December 2026**, using `./scripts/test-local.sh` (`clean check bootJar`). The build completed successfully. The generated Gradle XML reports were inspected: **33 tests passed, with no failures, errors, or skipped tests**.

| Test suite | Passed |
|---|---:|
| Local Host/Origin filter | 23 |
| MVC rendering, security headers, and CSRF | 6 |
| PostgreSQL, Flyway, and real HTTP startup | 4 |
| **Total** | **33** |

Integration evidence confirms that Flyway applied `V1__create_movie.sql` to an empty PostgreSQL 18.3 database and that re-running migration required no changes. The tests also checked UUID identity, nullable year/defaults, negative-version rejection, and the application page served over real loopback HTTP.

The executable JAR was generated at `build/libs/streaming-history.jar`. Its manifest, application resources, and compiled classes were inspected. The Wrapper JAR checksum also matched the official Gradle checksum.

A second validation with `./scripts/test-local.sh -PreleaseVersion=0.1.0` also completed successfully: 33 tests passed, with no failures, errors, or skipped tests. The generated manifest contains `Implementation-Version: 0.1.0`, confirming the release-version property used by the CD workflow.

The first restricted implementation environment could not create local sockets. Full validation was subsequently completed in the author's local terminal, and its generated reports and JAR were verified in the workspace. Local planning notes retain this history in `docs/STATUS.md` and `docs/ERRORS.md`.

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
| `src/main/java/com/mayezer/streaminghistory` | Application entry point, local configuration, and landing page |
| `src/main/resources/db/migration` | Versioned Flyway migrations |
| `src/main/resources/templates` | Thymeleaf pages |
| `src/main/resources/static` | Local CSS |
| `src/test` | Tests without a real database |
| `src/integrationTest` | Tests with real PostgreSQL and an HTTP server |
| `scripts/test-local.sh` | Complete verification with a disposable database |
| `.github/workflows` | CI and tag-triggered delivery through GitHub Releases |
| `docs/` | PRD, FSD, STATUS, ERRORS, and project instructions |

The README stays in the project root and is written in English, as requested by the author. Other Markdown documents remain in `docs/`. Project documentation and the application interface are in Brazilian Portuguese.

## Planning and publication

Local planning documents: `docs/PRD.md`, `docs/FSD.md`, `docs/STATUS.md`, `docs/ERRORS.md`, and `docs/AGENTS.md`. The existing project configuration excludes `docs/` from Git; these files are available in the local workspace.

Repository: [Mayezer/streaming_history](https://github.com/Mayezer/streaming_history).

Each increment is published to GitHub after its tests are approved. M1.0 is the first validated increment. Tokens, `.env`, real viewing history, database dumps, datasets, and private models stay out of Git. The next planned milestone is M1.1: local movies, individual viewings, dates, counts, and history operations.
