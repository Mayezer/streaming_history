import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("catalog_import", Path("scripts/import-streaming-catalog.py"))
catalog = importlib.util.module_from_spec(spec)
spec.loader.exec_module(catalog)


def show(identity="1", kind="subscription"):
    return {"id": identity, "showType": "movie", "imdbId": "tt1234567", "tmdbId": "movie/123",
            "overview": "não copiar", "imageSet": {"poster": "não copiar"},
            "streamingOptions": {"br": [{"type": kind, "service": {"id": "netflix"}}]}}


class CatalogImportTest(unittest.TestCase):
    def test_saved_source_pause_blocks_network_and_audit_remains_available(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(catalog, "request") as request:
            root = Path(directory)
            until = catalog.retry_time("3600").isoformat()
            catalog.save(root / "source-backoff.json", {"retryAt": until})
            with self.assertRaises(catalog.SourcePaused): catalog.collect(root, "private")
            self.assertEqual(until, catalog.audit(root)["retryAt"])
            request.assert_not_called()

    def test_growing_partial_matching_chunk_preserves_previous_exact_mappings(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(catalog.time, "sleep"):
            root = Path(directory)
            first = {"sourceId": "1", "tmdbId": "movie/123", "services": ["netflix"]}
            second = {"sourceId": "2", "tmdbId": "movie/456", "services": ["netflix"]}
            with patch.object(catalog, "resolve", return_value=[{**first, "wikidataId": "Q1", "status": "MATCHED"}]):
                catalog.match_catalog(root, [first], False)
            with patch.object(catalog, "resolve", return_value=[{**second, "wikidataId": "Q2", "status": "MATCHED"}]) as resolve:
                manifest = catalog.match_catalog(root, [first, second], True)
                resolve.assert_called_once_with([second])
            self.assertEqual(["Q1", "Q2"], [row["wikidataId"] for row in catalog.read(manifest)["rows"]])
            with self.assertRaises(ValueError):
                catalog.match_catalog(root, [{**first, "tmdbId": "movie/999"}, second], True)

    def test_bounded_collection_resumes_new_pages_without_repeating_saved_http(self):
        country = {"countryCode": "br", "services": [{"id": "netflix", "name": "Netflix", "streamingOptionTypes": {"subscription": True}}]}
        responses = [(country, {}), ({"shows": [show()], "hasMore": True, "nextCursor": "next"}, {})]
        with tempfile.TemporaryDirectory() as directory, patch.object(catalog.time, "sleep"):
            root = Path(directory)
            with patch.object(catalog, "request", side_effect=responses):
                self.assertEqual(1, len(catalog.collect(root, "private", max_pages=1)))
            self.assertFalse(catalog.audit(root)["sourceComplete"])
            self.assertIsNone(catalog.audit(root)["remainingPages"])
            with patch.object(catalog, "request", return_value=({"shows": [show("2")], "hasMore": False}, {})) as request:
                self.assertEqual(2, len(catalog.collect(root, "private", max_pages=1)))
                self.assertEqual(1, request.call_count)
            self.assertEqual(0, catalog.audit(root)["remainingPages"])
            self.assertNotIn("sourceId", json.dumps(catalog.audit(root)))

    def test_only_br_subscription_movies_and_minimum_fields_survive(self):
        row = catalog.normalize(show(), {"netflix"})
        self.assertEqual(["netflix"], row["services"])
        self.assertEqual({"sourceId", "tmdbId", "services"}, set(row))
        for kind in ("rent", "buy", "addon", "free"):
            self.assertIsNone(catalog.normalize(show(kind=kind), {"netflix"}))
        data = show(); data["streamingOptions"] = {"us": data["streamingOptions"]["br"]}
        self.assertIsNone(catalog.normalize(data, {"netflix"}))
        data = show(); data["showType"] = "series"
        with self.assertRaises(ValueError): catalog.normalize(data, {"netflix"})

    def test_invalid_external_ids_fail_and_expired_offers_do_not_count(self):
        data = show(); data["tmdbId"] = "../not-an-id"
        with self.assertRaises(ValueError): catalog.normalize(data, {"netflix"})
        data = show(); data["streamingOptions"]["br"][0]["expiresOn"] = 1
        self.assertIsNone(catalog.normalize(data, {"netflix"}))

    def test_imdb_data_is_discarded_and_matching_uses_only_tmdb(self):
        data = show(); data["imdbId"] = ""
        row = catalog.normalize(data, {"netflix"})
        self.assertNotIn("imdbId", row)
        self.assertEqual("Q1", catalog.match_rows([row], {"123": {"Q1"}})[0]["wikidataId"])

    def test_exact_ids_match_without_title_and_conflicts_stay_pending(self):
        row = catalog.normalize(show(), {"netflix"})
        for mapping, status in (({}, "NO_MATCH"), ({"123": {"Q1"}}, "MATCHED"),
                                ({"123": {"Q1", "Q2"}}, "AMBIGUOUS")):
            result = catalog.match_rows([row], mapping)[0]
            self.assertEqual(status, result["status"])
            self.assertEqual("Q1" if status == "MATCHED" else None, result["wikidataId"])

    def test_paginated_collection_deduplicates_and_replay_performs_no_http(self):
        country = {"countryCode": "br", "services": [{"id": "netflix", "name": "Netflix", "streamingOptionTypes": {"subscription": True}}]}
        responses = [(country, {}), ({"shows": [show()], "hasMore": True, "nextCursor": "cursor&escaped"}, {}),
                     ({"shows": [show(), show("2")], "hasMore": False}, {})]
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "request", side_effect=responses) as request, patch.object(catalog.time, "sleep"):
                first = catalog.collect(root, "private-key")
                self.assertEqual(2, len(first))
                self.assertEqual(3, request.call_count)
                self.assertIn("cursor=cursor%26escaped", request.call_args[0][0])
            with patch.object(catalog, "request", side_effect=AssertionError("não repetir HTTP")):
                self.assertEqual(first, catalog.collect(root, "private-key"))
            self.assertTrue(catalog.read(root / "collection-state.json")["complete"])
            self.assertEqual(0o600, (root / "page-00000.json").stat().st_mode & 0o777)

    def test_source_failure_keeps_first_page_and_resumes_the_same_cursor(self):
        country = {"countryCode": "br", "services": [{"id": "netflix", "name": "Netflix", "streamingOptionTypes": {"subscription": True}}]}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "request", side_effect=[(country, {}), ({"shows": [show()], "hasMore": True, "nextCursor": "next"}, {}), RuntimeError("quota")]), patch.object(catalog.time, "sleep"):
                with self.assertRaises(RuntimeError): catalog.collect(root, "private-key")
            self.assertTrue((root / "page-00000.json").exists())
            self.assertFalse((root / "page-00001.json").exists())
            with patch.object(catalog, "request", return_value=({"shows": [], "hasMore": False}, {})) as request, patch.object(catalog.time, "sleep"):
                self.assertEqual(1, len(catalog.collect(root, "private-key")))
                self.assertIn("cursor=next", request.call_args[0][0])

    def test_matching_checkpoint_is_bound_to_the_frozen_input(self):
        row = catalog.normalize(show(), {"netflix"})
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "resolve", return_value=[{**row, "wikidataId": "Q1", "status": "MATCHED"}]), patch.object(catalog.time, "sleep"):
                manifest = catalog.match_catalog(root, [row])
            self.assertEqual("subscription", json.loads(manifest.read_text())["modality"])
            with patch.object(catalog, "resolve", side_effect=AssertionError("não repetir HTTP")):
                catalog.match_catalog(root, [row])
                with self.assertRaises(ValueError): catalog.match_catalog(root, [{**row, "tmdbId": "movie/999"}])

    def test_conflicting_tmdb_ids_for_one_wikidata_work_stay_pending(self):
        first = catalog.normalize(show(), {"netflix"})
        second = {**first, "sourceId": "2", "tmdbId": "movie/456"}
        resolved = [{**row, "wikidataId": "Q1", "status": "MATCHED"} for row in (first, second)]
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(catalog, "resolve", return_value=resolved), patch.object(catalog.time, "sleep"):
                manifest = catalog.match_catalog(Path(directory), [first, second])
            self.assertTrue(all(r["status"] == "AMBIGUOUS" and r["wikidataId"] is None for r in catalog.read(manifest)["rows"]))

    def test_grouped_queries_preserve_existing_hundred_row_checkpoints(self):
        rows = [{"sourceId": str(i), "tmdbId": "movie/" + str(i), "services": ["netflix"]} for i in range(1, 602)]
        def resolved(batch):
            return [{**r, "wikidataId": "Q" + r["sourceId"], "status": "MATCHED"} for r in batch]
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "resolve", side_effect=resolved), patch.object(catalog.time, "sleep"):
                catalog.match_catalog(root, rows[:100])
            first = (root / "match-00000.json").read_bytes()
            with patch.object(catalog, "resolve", side_effect=resolved) as request, patch.object(catalog.time, "sleep"):
                manifest = catalog.match_catalog(root, rows)
            self.assertEqual([500, 1], [len(call.args[0]) for call in request.call_args_list])
            self.assertEqual(first, (root / "match-00000.json").read_bytes())
            self.assertEqual(601, len(catalog.read(manifest)["rows"]))
            with patch.object(catalog, "resolve", side_effect=AssertionError("não repetir HTTP")):
                catalog.match_catalog(root, rows)

    def test_quota_limit_saves_every_received_page_without_one_extra_request(self):
        country = {"countryCode": "br", "services": [{"id": "netflix", "name": "Netflix", "streamingOptionTypes": {"subscription": True}}]}
        usage = {"X-Quota-Used": "1000", "X-Quota-Granted": "1000", "X-Quota-Reset": "2099-01-01T00:00:00Z"}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "request", side_effect=[(country, {}), ({"shows": [show()], "hasMore": True, "nextCursor": "remaining"}, usage)]) as request, patch.object(catalog.time, "sleep"):
                result = catalog.collect(root, "private-key")
                self.assertEqual(2, request.call_count)
                self.assertEqual(1, len(result))
            self.assertTrue(catalog.read(root / "collection-state.json")["quotaExhausted"])
            self.assertFalse(catalog.read(root / "saved-catalog.json")["sourceComplete"])
            with patch.object(catalog, "request", side_effect=AssertionError("não consumir cota adicional")):
                self.assertEqual(result, catalog.collect(root, "private-key"))

    def test_saved_quota_resets_only_after_the_recorded_billing_window(self):
        self.assertTrue(catalog.quota_exhausted({"X-Quota-Used": "1000", "X-Quota-Granted": "1000"}))
        self.assertFalse(catalog.quota_exhausted({"X-Quota-Used": "999", "X-Quota-Granted": "1000"}))
        self.assertFalse(catalog.quota_exhausted({"X-Quota-Used": "1000", "X-Quota-Granted": "1000", "X-Quota-Reset": "2000-01-01T00:00:00Z"}))

    def test_partial_catalog_manifest_never_claims_complete_source_coverage(self):
        row = catalog.normalize(show(), {"netflix"})
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.object(catalog, "resolve", return_value=[{**row, "wikidataId": "Q1", "status": "MATCHED"}]), patch.object(catalog.time, "sleep"):
                manifest = catalog.match_catalog(root, [row], source_complete=False)
            self.assertFalse(catalog.read(manifest)["sourceComplete"])


if __name__ == "__main__": unittest.main()
