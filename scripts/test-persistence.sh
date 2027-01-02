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
"${psql[@]}" < src/main/resources/db/migration/V5__create_import_staging.sql
"${psql[@]}" < src/main/resources/db/migration/V6__create_import_reconciliation.sql
"${psql[@]}" < src/main/resources/db/migration/V7__create_candidate_pool.sql
"${psql[@]}" < src/main/resources/db/migration/V8__create_watch_availability.sql
"${psql[@]}" < src/main/resources/db/migration/V9__create_recommendation_model.sql
"${psql[@]}" < src/main/resources/db/migration/V10__create_recommendation_interest.sql
"${psql[@]}" < src/main/resources/db/migration/V11__allow_viewings_without_known_date.sql
"${psql[@]}" < src/main/resources/db/migration/V12__create_automatic_learning.sql
"${psql[@]}" < src/main/resources/db/migration/V13__allow_genre_led_strategies.sql
"${psql[@]}" < src/main/resources/db/migration/V14__create_declared_genre_preferences.sql
"${psql[@]}" < src/main/resources/db/migration/V15__create_poster_assets.sql
"${psql[@]}" < src/main/resources/db/migration/V16__create_catalog_ingestion.sql
"${psql[@]}" < src/main/resources/db/migration/V17__create_film_synopsis.sql
"${psql[@]}" < src/main/resources/db/migration/V18__create_film_trailer.sql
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
INSERT INTO catalog_metadata(provider, external_id, document, fetched_at, expires_at) VALUES
    ('WIKIDATA', 'Q900002', '{"id":"Q900002","title":"Candidato fictício","revision":1}', '2026-12-21 00:00:00+00', '2026-12-22 00:00:00+00');
INSERT INTO catalog_ingestion_run(id,scope,query_version,policy_version,state,next_offset,pages,received,started_at,updated_at,retry_at) VALUES
    ('00000000-0000-0000-0000-000000000160','ALL','wikidata-direct-film-v1','country-year-1985-v2','FAILED',120,6,120,'2026-12-01','2026-12-02','2026-12-03');
INSERT INTO catalog_ingestion_item VALUES ('00000000-0000-0000-0000-000000000160','Q900002','READY',true);
INSERT INTO candidate_pool VALUES ('WIKIDATA', 'Q900002');
INSERT INTO watch_availability(external_id, country, source, document, fetched_at, expires_at, attempted_at, error_code) VALUES
    ('Q900002', 'BR', 'MOVIE_OF_THE_NIGHT', '{"imdbId":"tt1234567","offers":[{"service":"Serviço fictício","modality":"RENT","addon":null,"link":"https://example.com/film","expiresAt":null}]}',
     '2026-12-21 00:00:00+00', '2026-12-22 00:00:00+00', '2026-12-21 01:00:00+00', 'SOURCE_UNAVAILABLE');
INSERT INTO candidate_refresh(singleton, attempted_at, succeeded_at, error_code) VALUES
    (true, '2026-12-21 01:00:00+00', '2026-12-21 00:00:00+00', 'SOURCE_UNAVAILABLE');
INSERT INTO recommendation_feedback(movie_id, kind, version) VALUES
    ('00000000-0000-0000-0000-000000000101', 'NOT_INTERESTED', 0);
INSERT INTO recommendation_model(artifact, sha256) VALUES
    (convert_to('{"fixture":"model-persistence"}', 'UTF8'),
     encode(sha256(convert_to('{"fixture":"model-persistence"}', 'UTF8')), 'hex'));
INSERT INTO recommendation_interest(id, external_id, strategy, score) VALUES
    ('00000000-0000-0000-0000-000000000115', 'Q900002', 'ridge-v2-0000000000000000', 9.25);
UPDATE recommendation_learning SET enabled = TRUE;
INSERT INTO viewing_event(id, movie_id, time_precision, completion, origin) VALUES
    ('00000000-0000-0000-0000-000000000114', '00000000-0000-0000-0000-000000000101', 'UNKNOWN', 'UNKNOWN', 'MANUAL');
INSERT INTO import_scope(source, code) VALUES ('NETFLIX', 'perfil-ficticio');
INSERT INTO import_batch(id, source, source_scope, format_version, parser_version, file_sha256) VALUES
    ('00000000-0000-0000-0000-000000000107', 'NETFLIX', 'perfil-ficticio', 'netflix-viewing-history/v1', 'netflix-csv/1', repeat('a', 64));
INSERT INTO import_item(id, batch_id, row_number, original_title, search_title, original_date_text, observed_date, state) VALUES
    ('00000000-0000-0000-0000-000000000108', '00000000-0000-0000-0000-000000000107', 2,
     '  Filme fictício  ', 'Filme fictício', '1/2/26', '2026-01-02', 'WAITING');
INSERT INTO import_item(id, batch_id, row_number, original_title, search_title, original_date_text, state, reason) VALUES
    ('00000000-0000-0000-0000-000000000109', '00000000-0000-0000-0000-000000000107', 3,
     ' ', '', '2/29/25', 'REJECTED', 'Título vazio. Data inválida.');
INSERT INTO source_record(id, source, source_scope, source_fingerprint, viewing_event_id) VALUES
    ('00000000-0000-0000-0000-000000000110', 'NETFLIX', 'perfil-ficticio', repeat('b',64), '00000000-0000-0000-0000-000000000104');
INSERT INTO source_record(id, source, source_scope, source_fingerprint, suppressed) VALUES
    ('00000000-0000-0000-0000-000000000111', 'NETFLIX', 'perfil-ficticio', repeat('c',64), true);
INSERT INTO import_item(id, batch_id, row_number, original_title, search_title, original_date_text, observed_date, state, source_record_id) VALUES
    ('00000000-0000-0000-0000-000000000112', '00000000-0000-0000-0000-000000000107', 4,
     'Filme confirmado', 'Filme confirmado', '12/1/26', '2026-12-01', 'LINKED_EXISTING', '00000000-0000-0000-0000-000000000110'),
    ('00000000-0000-0000-0000-000000000113', '00000000-0000-0000-0000-000000000107', 5,
     'Origem suprimida', 'Origem suprimida', '1/2/26', '2026-01-02', 'DUPLICATE', '00000000-0000-0000-0000-000000000111');
INSERT INTO film_trailer(movie_id,video_id,video_title,channel_name,language,kind,official,checked_at)
VALUES ('00000000-0000-0000-0000-000000000101','abcdefghijk','Fictional trailer','Fictional publisher','en','TRAILER',NULL,'2026-12-01T12:00:00Z');
INSERT INTO film_synopsis(external_id,text_content,language,source_title,source_revision,license,fetched_at,expires_at,state)
    VALUES ('Q900002','Enredo fictício de persistência.','pt','Artigo fictício',123,'CC BY-SA 4.0','2026-12-01','2026-12-31','READY');
INSERT INTO poster_asset(checksum,byte_size,width,height) VALUES (repeat('a',64),100,60,90);
INSERT INTO film_poster(external_id,checksum,source_file,source_url,author,license,license_url,kind,fetched_at,state)
VALUES ('Q900001',repeat('a',64),'Fictional.png','https://commons.wikimedia.org/wiki/File:Fictional.png',
'Fictional author','CC0','https://creativecommons.org/publicdomain/zero/1.0/','IMAGE',CURRENT_TIMESTAMP,'READY');
COMMIT;
SQL

snapshot() {
    local snapshot_database=${1:-streaming_history}
    "${compose[@]}" exec -T db psql -X -v ON_ERROR_STOP=1 -U "$DB_USERNAME" -d "$snapshot_database" -Atq <<'SQL'
SELECT 'movie|' || to_jsonb(m)::text FROM movie m ORDER BY id;
SELECT 'platform|' || to_jsonb(p)::text FROM platform p ORDER BY id;
SELECT 'command|' || to_jsonb(c)::text FROM viewing_command c ORDER BY command_id;
SELECT 'viewing|' || to_jsonb(v)::text FROM viewing_event v ORDER BY id;
SELECT 'rating|' || to_jsonb(r)::text FROM personal_rating r ORDER BY movie_id;
SELECT 'catalog|' || to_jsonb(c)::text FROM catalog_metadata c ORDER BY provider, external_id;
SELECT 'external|' || to_jsonb(e)::text FROM movie_external_identity e ORDER BY movie_id, provider;
SELECT 'scope|' || to_jsonb(s)::text FROM import_scope s ORDER BY source, code;
SELECT 'batch|' || to_jsonb(b)::text FROM import_batch b ORDER BY id;
SELECT 'item|' || to_jsonb(i)::text FROM import_item i ORDER BY batch_id, row_number;
SELECT 'receipt|' || to_jsonb(r)::text FROM source_record r ORDER BY id;
SELECT 'ingestion_run|' || to_jsonb(r)::text FROM catalog_ingestion_run r ORDER BY id;
SELECT 'ingestion_item|' || to_jsonb(i)::text FROM catalog_ingestion_item i ORDER BY run_id, external_id;
SELECT 'candidate|' || to_jsonb(p)::text FROM candidate_pool p ORDER BY provider, external_id;
SELECT 'refresh|' || to_jsonb(r)::text FROM candidate_refresh r;
SELECT 'feedback|' || to_jsonb(f)::text FROM recommendation_feedback f ORDER BY movie_id;
SELECT 'availability|' || to_jsonb(a)::text FROM watch_availability a ORDER BY external_id, country, source;
SELECT 'model|' || to_jsonb(m)::text FROM recommendation_model m;
SELECT 'interest|' || to_jsonb(i)::text FROM recommendation_interest i ORDER BY strategy, external_id;
SELECT 'learning|' || to_jsonb(l)::text FROM recommendation_learning l;
SELECT 'poster_asset|' || to_jsonb(p)::text FROM poster_asset p ORDER BY checksum;
SELECT 'trailer|' || to_jsonb(t)::text FROM film_trailer t ORDER BY movie_id;
SELECT 'synopsis|' || to_jsonb(s)::text FROM film_synopsis s ORDER BY external_id;
SELECT 'film_poster|' || to_jsonb(p)::text FROM film_poster p ORDER BY external_id;
SELECT 'preferences|' || to_jsonb(p)::text FROM recommendation_preference p;
SELECT 'total|' || count(*) || '|last|' || max(observed_date) FROM viewing_event;
SQL
}
snapshot > "$test_dir/before"
python3 - "$test_dir/before" <<'PY'
import hashlib, json, sys
from pathlib import Path
lines = Path(sys.argv[1]).read_text().splitlines()
assert len(lines) == 34 and lines[-1] == 'total|4|last|2026-12-10', 'Fixture inicial incorreta'
synopsis = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('synopsis|')))
assert synopsis['text_content'] == 'Enredo fictício de persistência.' and synopsis['source_revision'] == 123
assert synopsis['language'] == 'pt' and synopsis['license'] == 'CC BY-SA 4.0'
events = [json.loads(line.split('|', 1)[1]) for line in lines if line.startswith('viewing|')]
assert {event['time_precision'] for event in events} == {'DATE', 'LOCAL_TIME', 'INSTANT', 'UNKNOWN'}
unknown = next(event for event in events if event['time_precision'] == 'UNKNOWN')
assert all(unknown[key] is None for key in ['observed_date', 'local_time', 'utc_offset_minutes', 'occurred_at', 'zone_id'])
date = next(event for event in events if event['time_precision'] == 'DATE')
assert all(date[key] is None for key in ['local_time', 'utc_offset_minutes', 'occurred_at', 'zone_id'])
rating = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('rating|')))
assert rating['score_tenths'] == 0 and rating['version'] == 1
metadata = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('catalog|')))
identity = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('external|')))
assert metadata['external_id'] == identity['external_id'] == 'Q900001'
assert metadata['document']['title'] == 'Metadado fictício'
batch = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('batch|')))
items = [json.loads(line.split('|', 1)[1]) for line in lines if line.startswith('item|')]
assert batch['source_scope'] == 'perfil-ficticio' and batch['state'] == 'RECEIVED'
assert {item['state'] for item in items} == {'WAITING', 'REJECTED', 'LINKED_EXISTING', 'DUPLICATE'}
assert items[0]['original_title'] == '  Filme fictício  ' and items[0]['observed_date'] == '2026-01-02'
assert all(item['time_precision'] == 'DATE' and item['completion'] == 'UNKNOWN' for item in items)
receipts = [json.loads(line.split('|', 1)[1]) for line in lines if line.startswith('receipt|')]
assert len(receipts) == 2 and {r['suppressed'] for r in receipts} == {False, True}
assert next(r for r in receipts if r['suppressed'])['viewing_event_id'] is None
assert next(r for r in receipts if not r['suppressed'])['viewing_event_id'] == date['id']
assert {i['source_record_id'] for i in items if i['source_record_id']} == {r['id'] for r in receipts}
candidate = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('candidate|')))
refresh = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('refresh|')))
feedback = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('feedback|')))
assert candidate == {'provider': 'WIKIDATA', 'external_id': 'Q900002'}
assert refresh['error_code'] == 'SOURCE_UNAVAILABLE' and refresh['succeeded_at'] is not None
assert refresh['attempted_at'] > refresh['succeeded_at']
assert feedback['kind'] == 'NOT_INTERESTED' and feedback['version'] == 0
availability = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('availability|')))
assert availability['country'] == 'BR' and availability['source'] == 'MOVIE_OF_THE_NIGHT'
assert availability['document']['imdbId'] == 'tt1234567'
assert availability['document']['offers'][0]['modality'] == 'RENT'
assert availability['error_code'] == 'SOURCE_UNAVAILABLE' and availability['fetched_at'] is not None
assert availability['attempted_at'] > availability['fetched_at']
model = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('model|')))
raw_model = bytes.fromhex(model['artifact'][2:])
assert json.loads(raw_model) == {'fixture': 'model-persistence'}
assert model['sha256'] == hashlib.sha256(raw_model).hexdigest() and model['activated_at']
interest = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('interest|')))
assert interest['external_id'] == 'Q900002' and interest['strategy'] == 'ridge-v2-0000000000000000'
assert interest['score'] == 9.25 and interest['created_at']
learning = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('learning|')))
assert learning['enabled'] is True and learning['updated_at']
preferences = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('preferences|')))
assert preferences['profile']['version'] == 'declared-genres-v1'
assert preferences['profile']['genres'] == ['Q157443', 'Q172980', 'Q188473', 'Q200092', 'Q369747', 'Q471839']
assert preferences['revision'] == 0
assert json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('ingestion_run|')))['next_offset'] == 120
assert json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('ingestion_item|')))['outcome'] == 'READY'
assert json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('poster_asset|')))['width'] == 60
assert json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('film_poster|')))['state'] == 'READY'
trailer = json.loads(next(line.split('|', 1)[1] for line in lines if line.startswith('trailer|')))
assert trailer['video_id'] == 'abcdefghijk' and trailer['language'] == 'en' and trailer['official'] is None
assert trailer['policy_version'] == 'youtube-reviewed-v1'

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
printf 'PASS: filme, visualizações, nota zero, versões, datas, precisão, plataforma, comando, metadados, identidade, staging, procedência/supressão, candidatos, atualização, feedback, disponibilidade BR e bytes/checksum/ativação do modelo preservados.\n'

# Recuperação operacional em outro banco do mesmo projeto descartável.
"${compose[@]}" exec -T db pg_dump -U "$DB_USERNAME" -d streaming_history --format=custom > "$test_dir/fixture.dump"
"${compose[@]}" exec -T db createdb -U "$DB_USERNAME" --template=template0 streaming_history_restore_test
"${compose[@]}" exec -T db pg_restore -U "$DB_USERNAME" -d streaming_history_restore_test \
    --single-transaction --exit-on-error --no-owner --no-privileges < "$test_dir/fixture.dump"
snapshot streaming_history_restore_test > "$test_dir/after-restore"
cmp "$test_dir/before" "$test_dir/after-restore"
snapshot > "$test_dir/source-after-restore"
cmp "$test_dir/before" "$test_dir/source-after-restore"
"${compose[@]}" exec -T db dropdb -U "$DB_USERNAME" streaming_history_restore_test
printf 'PASS: pg_dump custom/pg_restore em banco separado preservou todas as coleções e manteve a origem intacta.\n'
