#!/usr/bin/env python3
"""Bounded BR subscription intake with private checkpoints and exact identity matching."""
import argparse
from datetime import datetime, timezone, timedelta
from email.utils import parsedate_to_datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

AGENT = "StreamingHistory/0.1 (https://github.com/Mayezer/streaming_history)"


def require(value):
    if not value:
        raise ValueError("Resposta ou checkpoint incompatível; carga interrompida sem substituir dados pessoais.")


def save(path, value):
    temporary = path.with_suffix(path.suffix + ".tmp")
    with temporary.open("w", encoding="utf-8") as target:
        temporary.chmod(0o600)
        json.dump(value, target, ensure_ascii=False, separators=(",", ":"), allow_nan=False)
    temporary.replace(path)


def read(path):
    return json.loads(path.read_text())


def quota_exhausted(usage):
    headers = {key.lower(): value for key, value in usage.items()}
    used, granted = headers.get("x-quota-used"), headers.get("x-quota-granted")
    if used is None or granted is None:
        return False
    require(used.isdigit() and granted.isdigit() and int(granted) > 0)
    if int(used) < int(granted):
        return False
    reset = headers.get("x-quota-reset")
    if reset:
        try:
            return datetime.now(timezone.utc) < datetime.fromisoformat(reset.replace("Z", "+00:00"))
        except (ValueError, TypeError):
            pass
    return True


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class SourcePaused(RuntimeError):
    def __init__(self, retry_at):
        self.retry_at = retry_at


def retry_time(value):
    now = datetime.now(timezone.utc)
    minimum = now + timedelta(seconds=60)
    try:
        requested = now + timedelta(seconds=int(value)) if value.isdigit() else parsedate_to_datetime(value)
        return max(minimum, requested)
    except (ValueError, TypeError, OverflowError):
        return minimum


def check_pause(root):
    path = root / "source-backoff.json"
    if path.exists():
        until = datetime.fromisoformat(read(path)["retryAt"])
        if until > datetime.now(timezone.utc):
            raise SourcePaused(until)


def request(url, key=None):
    headers = {"Accept": "application/json", "User-Agent": AGENT}
    if key:
        require(urllib.parse.urlsplit(url).netloc == "api.movieofthenight.com")
        headers["X-API-Key"] = key
    try:
        with urllib.request.build_opener(NoRedirect()).open(urllib.request.Request(url, headers=headers), timeout=45) as response:
            raw = response.read(2_000_001)
            require(len(raw) <= 2_000_000)
            return json.loads(raw), {k: v for k, v in response.headers.items() if "quota" in k.lower()}
    except urllib.error.HTTPError as error:
        print(f"Fonte recusou consulta: HTTP {error.code}; Retry-After={error.headers.get('Retry-After', 'não informado')}. Checkpoint preservado.", flush=True)
        if error.code in (429, 503):
            raise SourcePaused(retry_time(error.headers.get("Retry-After", ""))) from None
        raise RuntimeError("Consulta externa interrompida; não há retry imediato ou mudança de plano.") from None


def normalize(show, services):
    require(show.get("showType") == "movie")
    offers = show.get("streamingOptions", {}).get("br", [])
    require(isinstance(offers, list))
    included = sorted({o["service"]["id"] for o in offers if o.get("type") == "subscription"
                       and o.get("service", {}).get("id") in services
                       and (not o.get("expiresOn") or o["expiresOn"] > time.time())})
    if not included:
        return None
    require(isinstance(show.get("id"), str) and re.fullmatch(r"[0-9]{1,20}", show["id"]))
    tmdb = show.get("tmdbId")
    tmdb = None if tmdb == "" else tmdb
    require(tmdb is None or re.fullmatch(r"movie/[1-9][0-9]{0,14}", tmdb))
    return {"sourceId": show["id"], "tmdbId": tmdb, "services": included}


def collect(root, key, max_pages=5):
    check_pause(root)
    require(type(max_pages) is int and 1 <= max_pages <= 50)
    new_pages = 0
    country_file = root / "countries.json"
    if not country_file.exists():
        country, usage = request("https://api.movieofthenight.com/v4/countries/br", key)
        require(country.get("countryCode") == "br")
        services = [{"id": s["id"], "name": s["name"]} for s in country["services"]
                    if s.get("streamingOptionTypes", {}).get("subscription")]
        require(services and len(services) <= 32 and all(re.fullmatch(r"[a-z0-9]+", s["id"]) for s in services))
        save(country_file, {"services": services, "usage": usage})
    services = read(country_file)["services"]
    service_ids = {s["id"] for s in services}
    params = {"country": "br", "catalogs": ",".join(s["id"] + ".subscription" for s in services),
              "show_type": "movie", "order_by": "original_title", "order_direction": "asc"}
    cursor, seen, rows, index = None, set(), {}, 0
    while True:
        path = root / f"page-{index:05}.json"
        if path.exists():
            page = read(path)
            require(page["cursor"] == cursor and page["parameters"] == params)
        else:
            query = dict(params)
            if cursor:
                query["cursor"] = cursor
            data, usage = request("https://api.movieofthenight.com/v4/shows/search/filters?" + urllib.parse.urlencode(query), key)
            require(isinstance(data.get("shows"), list) and len(data["shows"]) <= 20)
            require(type(data.get("hasMore")) is bool)
            page_rows = [row for show in data["shows"] if (row := normalize(show, service_ids)) is not None]
            page = {"parameters": params, "cursor": cursor, "rows": page_rows, "hasMore": data["hasMore"],
                    "nextCursor": data.get("nextCursor"), "usage": usage,
                    "fetchedAt": datetime.now(timezone.utc).isoformat()}
            require(not page["hasMore"] or isinstance(page["nextCursor"], str) and 0 < len(page["nextCursor"]) <= 4096)
            save(path, page)
            new_pages += 1
            time.sleep(1)
        for row in page["rows"]:
            prior = rows.get(row["sourceId"])
            require(prior is None or prior["tmdbId"] == row["tmdbId"])
            row = dict(row)
            row["services"] = sorted(set(row["services"]) | set(prior["services"] if prior else []))
            rows[row["sourceId"]] = row
        exhausted = quota_exhausted(page["usage"])
        save(root / "collection-state.json", {"pages": index + 1, "uniqueMovies": len(rows),
             "complete": not page["hasMore"], "quotaExhausted": exhausted, "usage": page["usage"]})
        if index % 10 == 0 or not page["hasMore"]:
            print(f"Catálogo: {index + 1} páginas, {len(rows)} filmes únicos; concluído={not page['hasMore']}", flush=True)
        if not page["hasMore"] or exhausted or new_pages >= max_pages:
            save(root / "saved-catalog.json", {"format": "streaming-catalog-saved/v1", "country": "br",
                 "modality": "subscription", "sourceComplete": not page["hasMore"], "rows": list(rows.values())})
            if exhausted:
                print("Cota gratuita utilizada. Catálogo recebido salvo; nenhuma consulta adicional à fonte será feita nesta janela.", flush=True)
            return list(rows.values())
        cursor = page["nextCursor"]
        require(cursor not in seen)
        seen.add(cursor)
        index += 1


def resolve(rows):
    identifiers = {row["tmdbId"].split("/")[1] for row in rows if row["tmdbId"]}
    if not identifiers:
        return [{**row, "wikidataId": None, "status": "NO_EXTERNAL_ID"} for row in rows]
    values = " ".join(json.dumps(value) for value in sorted(identifiers))
    query = "SELECT ?value ?item WHERE { VALUES ?value { " + values + " } ?item <http://www.wikidata.org/prop/direct/P4947> ?value . }"
    data, _ = request("https://query.wikidata.org/sparql?" + urllib.parse.urlencode({"query": query, "format": "json"}))
    bindings = data["results"]["bindings"]
    require(isinstance(bindings, list) and len(bindings) <= 2000)
    mapping = {}
    for binding in bindings:
        value, uri = binding["value"]["value"], binding["item"]["value"]
        require(re.fullmatch(r"http://www.wikidata.org/entity/Q[1-9][0-9]{0,14}", uri))
        require(value in identifiers)
        mapping.setdefault(value, set()).add(uri.rsplit("/", 1)[1])
    return match_rows(rows, mapping)


def match_rows(rows, mapping):
    result = []
    for row in rows:
        matches = mapping.get(row["tmdbId"].split("/")[1], set()) if row["tmdbId"] else set()
        status = "NO_EXTERNAL_ID" if not row["tmdbId"] else "MATCHED" if len(matches) == 1 else "AMBIGUOUS" if matches else "NO_MATCH"
        result.append({**row, "wikidataId": next(iter(matches)) if len(matches) == 1 else None, "status": status})
    return result


def match_catalog(root, rows, source_complete=True):
    check_pause(root)
    result = []
    for start in range(0, len(rows), 100):
        batch = rows[start:start + 100]
        signature = hashlib.sha256(json.dumps(batch, sort_keys=True).encode()).hexdigest()
        path = root / f"match-{start // 100:05}.json"
        if path.exists():
            checkpoint = read(path)
            if checkpoint["signature"] != signature:
                old = checkpoint["rows"]
                require(len(old) <= len(batch) and all(a["sourceId"] == b["sourceId"] and a["tmdbId"] == b["tmdbId"]
                        for a, b in zip(old, batch)))
                retained = [{**row, "wikidataId": previous["wikidataId"], "status": previous["status"]}
                            for previous, row in zip(old, batch)]
                appended = resolve(batch[len(old):]) if len(batch) > len(old) else []
                checkpoint = {"signature": signature, "rows": retained + appended}
                save(path, checkpoint)
        else:
            resolved = resolve(rows[start:start + 500])
            for offset in range(0, len(resolved), 100):
                part = rows[start + offset:start + offset + 100]
                digest = hashlib.sha256(json.dumps(part, sort_keys=True).encode()).hexdigest()
                target = root / f"match-{(start + offset) // 100:05}.json"
                if target.exists():
                    require(read(target)["signature"] == digest)
                else:
                    save(target, {"signature": digest, "rows": resolved[offset:offset + 100]})
            checkpoint = read(path)
            time.sleep(15)
        result.extend(checkpoint["rows"])
        if start % 500 == 0 or start + 100 >= len(rows):
            print(f"Wikidata: {len(result)}/{len(rows)} consultados; {sum(r['status']=='MATCHED' for r in result)} correspondências únicas", flush=True)
    by_work = {}
    for row in result:
        if row["wikidataId"]:
            by_work.setdefault(row["wikidataId"], set()).add(row["tmdbId"])
    for row in result:
        if row["wikidataId"] and len(by_work[row["wikidataId"]]) > 1:
            row["wikidataId"], row["status"] = None, "AMBIGUOUS"
    manifest = {"format": "streaming-catalog-matches/v1", "country": "br", "modality": "subscription", "sourceComplete": source_complete,
                "source": "MOVIE_OF_THE_NIGHT", "rows": result}
    save(root / "matches.json", manifest)
    return root / "matches.json"


def audit(root):
    """Read aggregate progress only; never return film IDs, credentials or cursors."""
    state = read(root / "collection-state.json") if (root / "collection-state.json").exists() else {}
    result = {"format": "streaming-catalog-audit/v1", "country": "br", "modality": "subscription",
              "pagesReceived": state.get("pages", 0), "uniqueMovies": state.get("uniqueMovies", 0),
              "sourceComplete": state.get("complete", False), "quotaExhausted": state.get("quotaExhausted", False),
              "remainingPages": 0 if state.get("complete") else None, "identityOutcomes": {}, "databaseOutcomes": {}}
    result["retryAt"] = read(root / "source-backoff.json")["retryAt"] if (root / "source-backoff.json").exists() else None
    if (root / "matches.json").exists():
        for row in read(root / "matches.json")["rows"]:
            status = row["status"]
            require(status in ("MATCHED", "NO_MATCH", "NO_EXTERNAL_ID", "AMBIGUOUS"))
            result["identityOutcomes"][status] = result["identityOutcomes"].get(status, 0) + 1
    if (root / "database-state.json").exists():
        for row in read(root / "database-state.json")["results"].values():
            status = row.get("outcome") or row["status"]
            require(status in ("IMPORTED", "PENDING_WIKIDATA_IDENTITY_OR_TYPE", "READY", "PENDING_IDENTITY", "PENDING_COUNTRY", "PENDING_YEAR", "BLOCKED_COUNTRY", "BLOCKED_YEAR"))
            result["databaseOutcomes"][status] = result["databaseOutcomes"].get(status, 0) + 1
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", required=True, help="pasta privada de checkpoints desta carga")
    parser.add_argument("--audit", action="store_true", help="ler somente totais locais, sem rede ou banco")
    parser.add_argument("--max-pages", type=int, default=5, help="novas páginas por execução, de 1 a 50; padrão 5")
    parser.add_argument("--collect-only", action="store_true", help="coletar e resolver IDs sem gravar no banco")
    args = parser.parse_args()
    os.umask(0o077)
    root = Path(args.directory).resolve()
    if args.audit:
        print(json.dumps(audit(root), ensure_ascii=False, indent=2))
        return 0
    root.mkdir(parents=True, exist_ok=True, mode=0o700)
    key = os.environ.get("STREAMING_AVAILABILITY_API_KEY", "").strip()
    try:
        require(key)
        rows = collect(root, key, args.max_pages)
        manifest = match_catalog(root, rows, read(root / "collection-state.json")["complete"])
        if not args.collect_only:
            subprocess.run(["./gradlew", "--offline", "importStreamingCatalog", "-PcatalogManifest=" + str(manifest)], check=True)
    except SourcePaused as failure:
        save(root / "source-backoff.json", {"retryAt": failure.retry_at.isoformat()})
        print("Fonte em pausa até " + failure.retry_at.isoformat() + "; checkpoint preservado.", file=sys.stderr)
        return 1
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.CalledProcessError) as failure:
        print(f"Carga não concluída ({type(failure).__name__}); checkpoints privados preservados. Nenhum plano pago é ativado.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
