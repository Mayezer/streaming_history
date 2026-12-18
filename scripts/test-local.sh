#!/usr/bin/env bash
set -euo pipefail

# Banco descartável exclusivo dos testes. Não utiliza o PostgreSQL pessoal.
project_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
cd "$project_dir"

for executable in initdb pg_ctl createdb python3 java; do
    command -v "$executable" >/dev/null || { printf 'Pré-requisito ausente: %s\n' "$executable" >&2; exit 1; }
done
if [[ $(id -u) == 0 ]]; then
    printf 'Execute os testes com um usuário comum; o PostgreSQL não inicia como root.\n' >&2
    exit 1
fi

umask 077
test_dir=$(mktemp -d "${TMPDIR:-/tmp}/streaming-history-test.XXXXXXXX")
cleanup() {
    if [[ -f "$test_dir/db/postmaster.pid" ]]; then
        if ! pg_ctl -D "$test_dir/db" -m fast -w stop >/dev/null 2>&1; then
            printf 'Não foi possível parar o PostgreSQL de teste; arquivos preservados em %s\n' "$test_dir" >&2
            return
        fi
    fi
    rm -rf -- "$test_dir"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

python3 -c 'import secrets; print(secrets.token_urlsafe(32))' > "$test_dir/password"
test_password=$(< "$test_dir/password")
# Seleciona porta livre; se outro processo a ocupar antes do startup, falha com diagnóstico.
test_port=$(python3 - <<'PY'
import socket
import sys
try:
    with socket.socket() as connection:
        connection.bind(("127.0.0.1", 0))
        print(connection.getsockname()[1])
except OSError:
    print("O ambiente precisa permitir sockets locais para executar PostgreSQL e os testes completos.", file=sys.stderr)
    raise SystemExit(1)
PY
)
if ! initdb -D "$test_dir/db" -U streaming_history_test --pwfile="$test_dir/password" \
    --auth-local=scram-sha-256 --auth-host=scram-sha-256 --encoding=UTF8 --locale=C \
    --no-instructions > "$test_dir/initdb.log" 2>&1; then
    cat "$test_dir/initdb.log" >&2
    exit 1
fi
if ! pg_ctl -D "$test_dir/db" -l "$test_dir/postgres.log" \
    -o "-h 127.0.0.1 -p $test_port -c unix_socket_directories='' -c logging_collector=off" -w start; then
    cat "$test_dir/postgres.log" >&2
    exit 1
fi
PGPASSWORD="$test_password" createdb -h 127.0.0.1 -p "$test_port" -U streaming_history_test streaming_history_test

export TEST_DB_URL="jdbc:postgresql://127.0.0.1:$test_port/streaming_history_test"
export TEST_DB_USERNAME=streaming_history_test
export TEST_DB_PASSWORD="$test_password"
./gradlew clean check bootJar "$@"
