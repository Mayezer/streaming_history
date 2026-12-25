#!/usr/bin/env bash
set -euo pipefail

# Projeto Compose descartável, sem acesso ao banco/volume pessoal nem ao .env.
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$project_dir"
for executable in docker python3 java node npm; do
    command -v "$executable" >/dev/null || { printf 'Pré-requisito ausente: %s\n' "$executable" >&2; exit 1; }
done
docker compose version >/dev/null
docker info >/dev/null

umask 077
test_dir=$(mktemp -d "${TMPDIR:-/tmp}/streaming-history-test.XXXXXXXX")
test_project="streaming-history-test-$(basename "$test_dir" | tr '[:upper:].' '[:lower:]-')"
python3 -c 'import secrets; print("TEST_DB_PASSWORD=" + secrets.token_urlsafe(32))' > "$test_dir/env"
compose=(docker compose --env-file "$test_dir/env" --project-name "$test_project" -f compose.test.yaml)
cleanup() {
    if ! "${compose[@]}" down --volumes --remove-orphans; then
        printf 'Falha ao remover o projeto de teste %s; configuração preservada em %s\n' "$test_project" "$test_dir" >&2
        return
    fi
    rm -rf -- "$test_dir"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# A variável exportada prevalece sobre qualquer ambiente anterior do terminal.
export TEST_DB_PASSWORD
TEST_DB_PASSWORD=$(cut -d= -f2- "$test_dir/env")
"${compose[@]}" up -d --wait --wait-timeout 60
test_address=$("${compose[@]}" port db 5432)
export TEST_DB_URL="jdbc:postgresql://$test_address/streaming_history_test"
export TEST_DB_USERNAME=streaming_history_test
./gradlew clean check bootJar "$@"
