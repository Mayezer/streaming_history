#!/usr/bin/env bash
set -euo pipefail

# Usa o Compose real em um projeto exclusivo; nenhum dado pessoal é acessado.
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$project_dir"
for executable in docker python3 cmp; do
    command -v "$executable" >/dev/null || { printf 'Pré-requisito ausente: %s\n' "$executable" >&2; exit 1; }
done
docker compose version >/dev/null
docker info >/dev/null

umask 077
test_dir=$(mktemp -d "${TMPDIR:-/tmp}/streaming-history-persistence.XXXXXXXX")
test_project=$(basename "$test_dir" | tr '[:upper:].' '[:lower:]-')
export DB_PASSWORD DB_USERNAME DB_PORT
DB_PASSWORD=$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')
DB_USERNAME=streaming_history_persistence_test
DB_PORT=0
printf 'DB_PASSWORD=%s\nDB_USERNAME=%s\nDB_PORT=0\n' "$DB_PASSWORD" "$DB_USERNAME" > "$test_dir/env"
compose=(docker compose --env-file "$test_dir/env" --project-name "$test_project" -f compose.yaml)
cleanup() {
    if ! "${compose[@]}" down --volumes --remove-orphans; then
        printf 'Falha na limpeza do projeto %s; arquivos preservados em %s\n' "$test_project" "$test_dir" >&2
        return
    fi
    rm -rf -- "$test_dir"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

psql=("${compose[@]}" exec -T db psql -X -v ON_ERROR_STOP=1 -U "$DB_USERNAME" -d streaming_history)
"${compose[@]}" up -d --wait --wait-timeout 60
first_container=$("${compose[@]}" ps -q db)
expected_volume="${test_project}_postgres_data"
check_volume() {
    local container=$1
    local volume
    volume=$(docker inspect --format '{{range .Mounts}}{{if eq .Destination "/var/lib/postgresql"}}{{.Name}}{{end}}{{end}}' "$container")
    [[ "$volume" == "$expected_volume" ]] || { printf 'Volume inesperado no container de teste.\n' >&2; return 1; }
}
check_volume "$first_container"

"${psql[@]}" < src/main/resources/db/migration/V1__create_movie.sql
"${psql[@]}" < src/main/resources/db/migration/V2__create_viewing_history.sql
"${psql[@]}" < src/main/resources/db/migration/V3__create_personal_rating.sql
"${psql[@]}" < src/main/resources/db/migration/V4__create_catalog.sql
"${psql[@]}" <<'SQL'
BEGIN;
INSERT INTO movie (id, user_title, user_year) VALUES
    ('00000000-0000-0000-0000-000000000101', 'Filme fictício de persistência', 2026);
UPDATE movie SET version = 1 WHERE id = '00000000-0000-0000-0000-000000000101';
INSERT INTO personal_rating (movie_id, score_tenths, version) VALUES
    ('00000000-0000-0000-0000-000000000101', 0, 1);
INSERT INTO platform (id, slug, display_name) VALUES
    ('00000000-0000-0000-0000-000000000102', 'plataforma fictícia', 'Plataforma fictícia');
INSERT INTO viewing_command (command_id, viewing_event_id, movie_id) VALUES
    ('00000000-0000-0000-0000-000000000103', '00000000-0000-0000-0000-000000000104', '00000000-0000-0000-0000-000000000101');
INSERT INTO viewing_event (id, command_id, movie_id, observed_date, time_precision, completion, origin, platform_id) VALUES
    ('00000000-0000-0000-0000-000000000104', '00000000-0000-0000-0000-000000000103', '00000000-0000-0000-0000-000000000101',
     '2026-12-01', 'DATE', 'UNKNOWN', 'MANUAL', '00000000-0000-0000-0000-000000000102');
INSERT INTO viewing_event (id, movie_id, observed_date, local_time, time_precision, completion, origin) VALUES
    ('00000000-0000-0000-0000-000000000105', '00000000-0000-0000-0000-000000000101', '2026-12-05', '20:15:00', 'LOCAL_TIME', 'INCOMPLETE', 'MANUAL');
INSERT INTO viewing_event (id, movie_id, observed_date, local_time, utc_offset_minutes, occurred_at, time_precision, completion, origin) VALUES
    ('00000000-0000-0000-0000-000000000106', '00000000-0000-0000-0000-000000000101', '2026-12-10', '23:30:00', -180,
     '2026-12-11 02:30:00+00', 'INSTANT', 'COMPLETED', 'MANUAL');
INSERT INTO catalog_metadata(provider, external_id, document, fetched_at, expires_at) VALUES
    ('WIKIDATA', 'Q900001', '{"id":"Q900001","title":"Metadado fictício","year":2026,"revision":1}', '2026-12-18 00:00:00+00', '2026-12-19 00:00:00+00');
INSERT INTO movie_external_identity(movie_id, provider, media_type, external_id) VALUES
    ('00000000-0000-0000-0000-000000000101', 'WIKIDATA', 'MOVIE', 'Q900001');
COMMIT;
SQL

snapshot() {
    "${psql[@]}" -Atq <<'SQL'
SELECT 'movie|' || to_jsonb(m)::text FROM movie m ORDER BY id;
SELECT 'platform|' || to_jsonb(p)::text FROM platform p ORDER BY id;
SELECT 'command|' || to_jsonb(c)::text FROM viewing_command c ORDER BY command_id;
SELECT 'viewing|' || to_jsonb(v)::text FROM viewing_event v ORDER BY id;
SELECT 'rating|' || to_jsonb(r)::text FROM personal_rating r ORDER BY movie_id;
SELECT 'catalog|' || to_jsonb(c)::text FROM catalog_metadata c ORDER BY provider, external_id;
SELECT 'external|' || to_jsonb(e)::text FROM movie_external_identity e ORDER BY movie_id, provider;
SELECT 'total|' || count(*) || '|last|' || max(observed_date) FROM viewing_event;
SQL
}
snapshot > "$test_dir/before"
python3 - "$test_dir/before" <<'PY'
import json, sys
from pathlib import Path
lines = Path(sys.argv[1]).read_text().splitlines()
assert len(lines) == 10 and lines[-1] == 'total|3|last|2026-12-10', 'Fixture inicial incorreta'
events = [json.loads(line.split('|', 1)[1]) for line in lines if line.startswith('viewing|')]
assert {event['time_precision'] for event in events} == {'DATE', 'LOCAL_TIME', 'INSTANT'}
date = next(event for event in events if event['time_precision'] == 'DATE')
assert all(date[key] is None for key in ['local_time', 'utc_offset_minutes', 'occurred_at', 'zone_id'])
rating = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('rating|')))
assert rating['score_tenths'] == 0 and rating['version'] == 1
metadata = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('catalog|')))
identity = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('external|')))
assert metadata['external_id'] == identity['external_id'] == 'Q900001'
assert metadata['document']['title'] == 'Metadado fictício'
PY

"${compose[@]}" up -d --force-recreate --wait --wait-timeout 60
second_container=$("${compose[@]}" ps -q db)
[[ -n "$second_container" && "$second_container" != "$first_container" ]] || { printf 'O container não foi recriado.\n' >&2; exit 1; }
check_volume "$second_container"
snapshot > "$test_dir/after-recreate"
cmp "$test_dir/before" "$test_dir/after-recreate"
printf 'PASS: force-recreate mudou o container e preservou o volume e todos os registros.\n'

"${compose[@]}" down
docker volume inspect "$expected_volume" >/dev/null
"${compose[@]}" up -d --wait --wait-timeout 60
third_container=$("${compose[@]}" ps -q db)
[[ -n "$third_container" && "$third_container" != "$second_container" ]] || { printf 'O container não foi recriado após down/up.\n' >&2; exit 1; }
check_volume "$third_container"
snapshot > "$test_dir/after-down-up"
cmp "$test_dir/before" "$test_dir/after-down-up"
printf 'PASS: down/up preservou o volume e todos os registros.\n'
printf 'PASS: 1 filme, 3 visualizações, nota zero, versões, datas, precisão temporal, plataforma, comando, metadados e identidade externa preservados.\n'
