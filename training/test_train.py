import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import numpy as np
from sklearn.linear_model import Ridge
from parity_fixture import calibration_fixture
import train

FIXTURE = Path(__file__).parent / "fixtures" / "experiment.json"


class TrainingTest(unittest.TestCase):
    def setUp(self):
        self.prepared, self.file_sha = train.load(FIXTURE)

    def run_training(self, prepared=None):
        prepared = prepared or self.prepared
        return train.train(prepared, "fixture", train.digest(train.encoded(prepared)))

    def update_hash(self, prepared):
        data = prepared["dataset"]
        data["snapshotSha256"] = train.digest(train.encoded(data["inputs"]))

    def test_real_ridge_fit_is_reproducible_and_exports_finite_parameters_and_metrics(self):
        result = self.run_training()
        self.assertEqual(result, self.run_training())
        self.assertFalse(result["active"])
        self.assertEqual("fixture", result["dataKind"])
        self.assertEqual("recommender-model/v5", result["format"])
        self.assertEqual(len(result["features"]["vocabulary"]), len(result["parameters"]["coefficients"]))
        self.assertTrue(np.isfinite(result["parameters"]["coefficients"]).all())
        best = min(result["selection"]["trials"], key=lambda item: (item["validationMae"], item["alpha"]))
        self.assertEqual(best["alpha"], result["parameters"]["alpha"])
        data, _, people = train.validate(self.prepared)
        mean = sum(people[key]["scoreTenths"] / 10 for key in data["split"]["train"]) / len(data["split"]["train"])
        for name in ("validation", "test"):
            expected = sum(abs(people[key]["scoreTenths"] / 10 - mean) for key in data["split"][name]) / len(data["split"][name])
            self.assertAlmostEqual(expected, result["metrics"][name]["trainingMeanMae"])
        self.assertEqual(self.prepared["contentV3"], result["candidateComparison"]["contentV3"])
        self.assertEqual({"Q11", "Q12", "Q13"}, {item["externalId"] for item in result["candidateComparison"]["ridge"]})
        self.assertIsNone(result["candidateComparison"]["qualityMetric"])

    def test_declared_genres_have_bounded_decaying_prior_without_fabricating_training_rows(self):
        vocabulary = ["genre:Q157443"]
        x, y = np.ones((2, 1)), np.array([0., 10.])
        prior = {"profile": {"version": "declared-genres-v1", "genres": ["Q157443"]}, "support": {"Q157443": 2}}
        fitted = train.fit_grouped(x, y, vocabulary, 1., prior)
        self.assertAlmostEqual(fitted.coef_[0], 1.625 * 3 / 5)
        self.assertEqual(fitted.intercept_, 5.)
        self.assertEqual(x.shape, (2, 1))
        self.assertAlmostEqual(train.fit_grouped(x, y, vocabulary, 1.).coef_[0], 0.)
        prior["support"]["Q157443"] = 0
        self.assertAlmostEqual(train.fit_grouped(x, y, vocabulary, 1., prior).coef_[0], 1.625)

    def test_prior_support_uses_only_explicit_distinct_training_works_and_is_versioned(self):
        data, catalog, people = train.validate(self.prepared)
        inputs = copy.deepcopy(data["inputs"])
        inputs["preferences"]["genres"] = ["Q200"]
        prior = train.declared_prior(inputs, data["split"]["train"], catalog)
        expected = sum("Q200" in catalog[key]["genres"] for key in data["split"]["train"])
        self.assertEqual(prior["support"]["Q200"], expected)
        self.assertLess(expected, sum("Q200" in catalog[key]["genres"] for key in people))
        inputs["preferences"]["version"] = "old"
        with self.assertRaises(ValueError): train.validated_catalog(inputs)

    def test_test_labels_cannot_change_vocabulary_alpha_or_parameters(self):
        changed = copy.deepcopy(self.prepared)
        test_ids = changed["dataset"]["split"]["test"]
        for person in changed["dataset"]["inputs"]["personal"]:
            if person["externalId"] in test_ids:
                person["scoreTenths"] = 100 - person["scoreTenths"]
        self.update_hash(changed)
        original, updated = self.run_training(), self.run_training(changed)
        self.assertEqual(original["features"], updated["features"])
        self.assertEqual(original["parameters"], updated["parameters"])
        self.assertEqual(original["selection"], updated["selection"])
        self.assertEqual(original["candidateComparison"], updated["candidateComparison"])

    def test_optional_calibration_selects_by_validation_and_keeps_test_labels_out_of_the_fit(self):
        prepared = calibration_fixture(self.prepared)
        baseline = self.run_training(prepared)
        def calibrated():
            return train.train(prepared, "fixture", train.digest(train.encoded(prepared)), calibrate=True)
        result = calibrated()
        self.assertEqual(result, calibrated())
        self.assertFalse(result["active"])
        self.assertEqual("median-residual-v1", result["selection"]["calibration"])
        self.assertEqual(0, result["selection"]["directorCap"])
        self.assertLess(result["metrics"]["validation"]["ridgeMae"], baseline["metrics"]["validation"]["ridgeMae"])
        for partition in ("validation", "test"):
            self.assertEqual(result["metrics"]["benchmarks"][partition]["groupedMae"],
                             baseline["metrics"][partition]["ridgeMae"])
        for person in prepared["dataset"]["inputs"]["personal"]:
            if person["externalId"] in prepared["dataset"]["split"]["test"]:
                person["scoreTenths"] = 0
        self.update_hash(prepared)
        changed = calibrated()
        for key in ("features", "selection", "parameters", "candidateComparison"):
            self.assertEqual(result[key], changed[key])
        self.assertNotEqual(result["metrics"]["test"], changed["metrics"]["test"])

    def test_calibration_freezes_genres_preserves_base_and_bounds_director_swaps(self):
        x = np.array([[1, 1, 0], [1, 0, 1], [0, 0, 1], [1, .5, .5], [0, 0, 0]])
        y = np.array([10., 0., 0., 5., 2.])
        base = train.GroupedRidge(.1, np.array([5., 2., -2.]), 0., np.array([False, True, True]))
        previous = base.predict(x)
        adapted = train.calibrate_bias(base, x, y, 0.25)
        np.testing.assert_array_equal(previous, base.predict(x))
        self.assertEqual(base.coef_[0], adapted.coef_[0])
        np.testing.assert_allclose(adapted.coef_[1:], [0.25, -0.25])
        scores = adapted.predict(x[[0, 1, 3]])
        self.assertAlmostEqual(0.5, max(scores) - min(scores))
        self.assertAlmostEqual(0., np.median(y - adapted.predict(x)))

    def test_original_ridge_wins_on_ties_or_when_calibration_hurts(self):
        for force_tie in (False, True):
            with self.subTest(tie=force_tie), patch.object(
                    train.GroupedRidge, "predict", (lambda model, x: np.full(len(x), 5.0)) if force_tie else train.GroupedRidge.predict):
                original = self.run_training()
                compared = train.train(self.prepared, "fixture", self.file_sha, calibrate=True)
                self.assertNotIn("directorCap", original["selection"])
                self.assertIsNone(compared["selection"]["directorCap"])
                self.assertIsNone(compared["selection"]["calibration"])
                self.assertEqual(original["parameters"], compared["parameters"])
                self.assertEqual(original["candidateComparison"], compared["candidateComparison"])

    def test_director_only_training_is_rejected(self):
        for metadata in self.prepared["dataset"]["inputs"]["catalog"]:
            metadata["directors"] = metadata["genres"]
            metadata["genres"] = []
        self.update_hash(self.prepared)
        with self.assertRaises(ValueError):
            self.run_training()

    def test_taxonomy_aliases_and_bounded_residual_include_no_director_only_signal(self):
        meta = {"genres": ["Q853630", "Q12336042", "Q1"], "directors": ["Q2"]}
        self.assertEqual(train.features(meta), {"genre:Q1", "type:Q853630", "director:Q2"})
        mask = np.array([False, False, True, True])
        model = train.GroupedRidge(1, np.array([.12, -.12, -.25, .25]), 5., mask)
        for sign in (1, -1):
            for director in ([1, 0], [0, 1], [.5, .5]):
                x = np.array([[1, 1] + director, [0, 0] + director, [int(sign > 0), int(sign < 0)] + director])
                a, b, c = model.predict(x)
                self.assertEqual(a, 5.)
                self.assertEqual(b, 5.)
                self.assertLessEqual(abs(c - 5 - sign * .12), .12 / 19 + 1e-12)

    def test_director_identity_cannot_change_the_two_fitted_content_blocks(self):
        vocabulary = ["genre:Q1", "genre:Q2", "type:Q853630", "director:Q3", "director:Q4"]
        x = np.array([[1,0,1,1,0], [1,0,0,1,0], [0,1,1,0,1], [0,1,0,0,1]], dtype=float)
        y = np.array([10., 8., 3., 0.])
        first = train.fit_grouped(x, y, vocabulary, 1)
        x[:, 3:] = x[:, 3:][::-1]
        second = train.fit_grouped(x, y, vocabulary, 1)
        np.testing.assert_array_equal(first.coef_[:3], second.coef_[:3])
        self.assertNotEqual(first.coef_[2], 0)
        self.assertLessEqual(np.abs(first.coef_[3:]).max(), .25)

    def test_offline_diversity_is_stable_for_overlap_shortage_and_unknowns(self):
        catalog = {k: {"directors": d} for k, d in enumerate([["a","b"], ["a","b"], ["b"], ["a"], []])}
        self.assertEqual([0, 1, 4], train.diversify(catalog, catalog))
        catalog.update({k: {"directors": []} for k in range(5, 15)})
        self.assertEqual([0, 1, *range(4, 12), 2, 3, 12, 13, 14], train.diversify(catalog, catalog))

    def test_every_fit_sees_only_training_labels_with_one_row_per_film(self):
        original_fit = Ridge.fit
        calls = []

        def capture(model, x, y):
            calls.append((x.copy(), y.copy()))
            return original_fit(model, x, y)

        with patch.object(Ridge, "fit", capture):
            self.run_training()
        self.assertEqual(6, len(calls))
        data, _, people = train.validate(self.prepared)
        expected = [people[key]["scoreTenths"] / 10 for key in data["split"]["train"]]
        for (x, y), (direction, residual) in zip(calls[::2], calls[1::2]):
            self.assertEqual(len(expected), len(x))
            np.testing.assert_array_equal(expected, y)
            self.assertEqual(len(direction), len(x))
            self.assertEqual(len(residual), len(y))

    def test_unknown_categories_and_missing_blocks_do_not_enter_training_vocabulary(self):
        changed = copy.deepcopy(self.prepared)
        held_out = set(changed["dataset"]["split"]["validation"] + changed["dataset"]["split"]["test"])
        for metadata in changed["dataset"]["inputs"]["catalog"]:
            if metadata["externalId"] in held_out:
                metadata["genres"] = ["Q999999"]
                metadata["directors"] = []
        self.update_hash(changed)
        result = self.run_training(changed)
        self.assertNotIn("genre:Q999999", result["features"]["vocabulary"])
        people = {p["externalId"]: p for p in changed["dataset"]["inputs"]["personal"]}
        for name in ("validation", "test"):
            ids = changed["dataset"]["split"][name]
            expected = sum(abs(people[key]["scoreTenths"] / 10 - result["parameters"]["intercept"]) for key in ids) / len(ids)
            self.assertAlmostEqual(expected, result["metrics"][name]["ridgeMae"])

    def test_normalizes_unique_known_ids_per_block_and_ignores_unknowns(self):
        catalog = {"Q1": {"genres": ["Q10", "Q10", "Q20", "Q99"], "directors": ["Q10"]},
                   "Q2": {"genres": [], "directors": ["Q99"]}}
        matrix = train.matrix(["Q1", "Q2"], catalog, ["genre:Q10", "genre:Q20", "director:Q10"])
        np.testing.assert_array_equal([[.5, .5, 1], [0, 0, 0]], matrix)

    def test_refuses_tampered_hash_overlap_nonconstant_test_but_constant_train_and_invalid_labels(self):
        variants = []
        bad = copy.deepcopy(self.prepared); bad["dataset"]["snapshotSha256"] = "0" * 64; variants.append(bad)
        bad = copy.deepcopy(self.prepared); bad["dataset"]["split"]["test"] = bad["dataset"]["split"]["train"]; variants.append(bad)
        bad = copy.deepcopy(self.prepared)
        for person in bad["dataset"]["inputs"]["personal"]:
            if person["externalId"] in bad["dataset"]["split"]["train"]:
                person["scoreTenths"] = 50
        self.update_hash(bad); variants.append(bad)
        for score in (-1, 101, 9.5, True):
            bad = copy.deepcopy(self.prepared); bad["dataset"]["inputs"]["personal"][0]["scoreTenths"] = score
            self.update_hash(bad); variants.append(bad)
        bad = copy.deepcopy(self.prepared); bad["dataset"]["permission"]["provider"] = "TMDB"; variants.append(bad)
        bad = copy.deepcopy(self.prepared); bad["general"].append("Q1"); variants.append(bad)
        for bad in variants:
            with self.subTest(bad=variants.index(bad)), self.assertRaises(ValueError):
                self.run_training(bad)

    def test_save_uses_private_permissions_checksum_and_refuses_overwrite(self):
        with tempfile.TemporaryDirectory() as root:
            destination = Path(root) / "experiment"
            model = self.run_training()
            train.save(model, destination)
            self.assertEqual(0o700, destination.stat().st_mode & 0o777)
            payload = (destination / "model.json").read_bytes()
            self.assertEqual(0o600, (destination / "model.json").stat().st_mode & 0o777)
            self.assertEqual(train.digest(payload) + "  model.json\n", (destination / "model.json.sha256").read_text())
            self.assertEqual(model, json.loads(payload))
            with self.assertRaises(FileExistsError):
                train.save(model, destination)
            self.assertEqual(payload, (destination / "model.json").read_bytes())

    def test_validation_tie_selects_smaller_alpha_without_refitting(self):
        with patch.object(train.GroupedRidge, "predict", lambda model, x: np.full(len(x), 5.0)):
            result = self.run_training()
        self.assertEqual(0.1, result["parameters"]["alpha"])
        self.assertEqual(1, len({trial["validationMae"] for trial in result["selection"]["trials"]}))

    def test_failed_write_cleans_only_the_new_experiment_and_nonfinite_model_creates_nothing(self):
        with tempfile.TemporaryDirectory() as root:
            destination = Path(root) / "failed"
            original_open = Path.open

            def fail_checksum(path, *args, **kwargs):
                if path.name.endswith(".sha256"):
                    raise OSError("simulated disk failure")
                return original_open(path, *args, **kwargs)

            model = self.run_training()
            with patch.object(Path, "open", fail_checksum), self.assertRaises(OSError):
                train.save(model, destination)
            self.assertFalse(destination.exists())
            model["parameters"]["intercept"] = float("inf")
            with self.assertRaises(ValueError):
                train.save(model, destination)
            self.assertFalse(destination.exists())

    def test_invalid_json_and_oversized_inputs_fail_without_output_or_private_error(self):
        with tempfile.TemporaryDirectory() as root:
            source, destination = Path(root) / "input.json", Path(root) / "output"
            for raw in ('{"secret":"private-marker","secret":1}', '{"score":NaN}', 'invalid-private-marker'):
                source.write_text(raw)
                result = subprocess.run([sys.executable, str(Path(train.__file__)), "--input", str(source), "--output",
                                         str(destination), "--data-kind", "fixture"], capture_output=True, text=True)
                self.assertEqual(1, result.returncode)
                self.assertNotIn("private-marker", result.stderr)
                self.assertFalse(destination.exists())
            source.write_bytes(b" " * 20_000_001)
            with self.assertRaises(ValueError):
                train.load(source)

    def test_cli_trains_fixture_and_never_claims_activation_or_personal_learning(self):
        with tempfile.TemporaryDirectory() as root:
            destination = Path(root) / "run"
            command = [sys.executable, str(Path(train.__file__)), "--input", str(FIXTURE), "--output", str(destination), "--data-kind", "fixture"]
            first = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(0, first.returncode, first.stderr)
            self.assertIn("Dados: fixture", first.stdout)
            payload = (destination / "model.json").read_bytes()
            repeated = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual(1, repeated.returncode)
            self.assertEqual(payload, (destination / "model.json").read_bytes())

    def test_blocked_or_unverified_production_countries_invalidate_the_experiment(self):
        for countries in (None, {"ids": ["Q155", "Q668"], "complete": True},
                          {"ids": ["Q155"], "complete": False}, {"ids": [], "complete": True}):
            self.prepared["dataset"]["inputs"]["catalog"][0]["productionCountries"] = countries
            self.update_hash(self.prepared)
            with self.subTest(countries=countries), self.assertRaises(ValueError):
                self.run_training()

    def test_only_confirmed_years_from_1985_are_accepted_in_frozen_candidate_lists(self):
        candidate = next(m for m in self.prepared["dataset"]["inputs"]["catalog"] if m["externalId"] == "Q11")
        for year in (None, 1984, "1985", 1985.5, 10000):
            candidate["confirmedYear"] = year
            self.update_hash(self.prepared)
            with self.subTest(year=year), self.assertRaises(ValueError):
                self.run_training()
        candidate["confirmedYear"] = 1985
        self.update_hash(self.prepared)
        self.assertIn("Q11", self.run_training()["candidateComparison"]["general"])

    def test_empty_eligible_pool_produces_no_invented_ranking(self):
        changed = copy.deepcopy(self.prepared)
        changed["dataset"]["inputs"]["poolIds"] = []
        changed["general"] = []; changed["contentV3"] = []; changed["declaredGenres"] = []
        self.update_hash(changed)
        result = self.run_training(changed)
        self.assertEqual([], result["candidateComparison"]["ridge"])
        self.assertEqual(0, result["candidateComparison"]["count"])


if __name__ == "__main__":
    unittest.main()
