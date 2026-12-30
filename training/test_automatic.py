import copy
import json
import unittest
from pathlib import Path

import automatic
import train


class AutomaticTrainingTest(unittest.TestCase):
    def data(self):
        return json.loads((Path(__file__).parent / "fixtures/experiment.json").read_text())["dataset"]

    def fit(self, data):
        data["snapshotSha256"] = train.digest(train.encoded(data["inputs"]))
        return automatic.train_automatic(data, "fixture", train.digest(train.encoded(data)))

    def test_uses_all_usable_ratings_including_previous_holdouts_without_claiming_test_metrics(self):
        data = self.data()
        model = self.fit(data)
        expected = sorted(data["split"]["train"] + data["split"]["validation"] + data["split"]["test"])
        self.assertEqual(model["split"]["train"], expected)
        self.assertEqual(model["split"]["test"], [])
        self.assertEqual(model["metrics"], {"validation": None, "test": None})
        self.assertEqual(model["parameters"]["alpha"], 1.0)
        self.assertEqual(model["dataKind"], "fixture")
        self.assertTrue(model["modelVersion"].startswith("ridge-v6-"))

    def test_changing_a_previously_heldout_rating_changes_the_fitted_weights(self):
        data = self.data()
        before = self.fit(copy.deepcopy(data))
        heldout = data["split"]["test"][0]
        person = next(p for p in data["inputs"]["personal"] if p["externalId"] == heldout)
        person["scoreTenths"] = 0 if person["scoreTenths"] else 100
        after = self.fit(data)
        self.assertNotEqual(before["parameters"], after["parameters"])
        self.assertNotEqual(before["modelVersion"], after["modelVersion"])

    def test_deleting_a_rating_removes_its_example(self):
        data = self.data()
        person = data["inputs"]["personal"][0]
        person["scoreTenths"] = None
        model = self.fit(data)
        self.assertNotIn(person["externalId"], model["split"]["train"])

    def test_director_only_ratings_are_excluded_and_never_fit_alone(self):
        data = self.data()
        for m in data["inputs"]["catalog"]:
            m["genres"] = []
        with self.assertRaises(ValueError):
            self.fit(data)

    def test_zero_and_constant_ratings_are_valid_and_unknown_dates_stay_unknown(self):
        data = self.data()
        for person in data["inputs"]["personal"]:
            person["scoreTenths"] = 0
            person["dates"] = [None]
        model = self.fit(data)
        self.assertEqual(model["parameters"]["intercept"], 0)
        for name, value in zip(model["features"]["vocabulary"], model["parameters"]["coefficients"]):
            expected = 1.625 if name in {"genre:" + key for key in data["inputs"]["preferences"]["genres"]} else 0
            self.assertEqual(value, expected)
        self.assertTrue(all(value == 0 for value in model["features"]["prior"]["support"].values()))
        self.assertEqual(data["inputs"]["personal"][0]["dates"], [None])

    def test_no_usable_ratings_hash_tampering_and_bad_features_are_rejected(self):
        data = self.data()
        data["snapshotSha256"] = "0" * 64
        with self.assertRaises(ValueError): automatic.train_automatic(data, "fixture", "a" * 64)
        data = self.data()
        for person in data["inputs"]["personal"]: person["scoreTenths"] = None
        with self.assertRaises(ValueError): self.fit(data)
        data = self.data()
        data["inputs"]["catalog"][0]["genres"] = ["invalid"]
        with self.assertRaises(ValueError): self.fit(data)

    def test_missing_metadata_and_interest_do_not_fabricate_supervised_labels(self):
        data = self.data()
        person = data["inputs"]["personal"][0]
        person["scoreTenths"] = None
        person["notInterested"] = True
        model = self.fit(data)
        self.assertNotIn(person["externalId"], model["split"]["train"])
        data = self.data()
        data["inputs"]["catalog"].pop(0)
        with self.assertRaises(ValueError):
            self.fit(data)

    def test_country_evidence_is_required_for_every_film_even_outside_the_pool(self):
        for ids in ([], ["Q668"], ["Q155", "Q668"], ["invalid"]):
            data = self.data()
            data["inputs"]["catalog"][0]["productionCountries"]["ids"] = ids
            with self.subTest(ids=ids), self.assertRaises(ValueError):
                self.fit(data)
