"""Gera somente em build/ uma fixture fictícia com previsões do Ridge Python real."""

from copy import deepcopy
from pathlib import Path
import sys

import numpy as np

import train
import automatic


def calibration_fixture(prepared):
    """A fictional validation profile where relying on the director hurts."""
    changed = deepcopy(prepared)
    data = changed["dataset"]
    person = next(p for p in data["inputs"]["personal"] if p["externalId"] == "Q6")
    assert person["externalId"] in data["split"]["validation"] and person["scoreTenths"] == 0
    person["scoreTenths"] = 50
    data["coverage"]["zeroRatings"] -= 1
    data["coverage"]["ratingDistribution"]["0"] -= 1
    data["coverage"]["ratingDistribution"]["50"] += 1
    data["snapshotSha256"] = train.digest(train.encoded(data["inputs"]))
    return changed


def write(destination):
    prepared, file_sha = train.load(Path(__file__).parent / "fixtures" / "experiment.json")
    artifact = train.train(prepared, "fixture", file_sha)
    data, catalog, people = train.validate(prepared)
    vocabulary = artifact["features"]["vocabulary"]
    ids = data["split"]["train"]
    x = train.matrix(ids, catalog, vocabulary)
    y = np.array([people[key]["scoreTenths"] / 10 for key in ids])
    model = train.fit_grouped(x, y, vocabulary, artifact["parameters"]["alpha"], artifact["features"]["prior"])
    np.testing.assert_array_equal(model.coef_, artifact["parameters"]["coefficients"])
    assert model.intercept_ == artifact["parameters"]["intercept"]
    serving = automatic.train_automatic(prepared["dataset"], "fixture", file_sha)
    changed = calibration_fixture(prepared)
    calibrated = train.train(changed, "fixture", train.digest(train.encoded(changed)), calibrate=True)
    cap = calibrated["selection"]["directorCap"]
    assert cap is not None
    base = train.fit_grouped(x, y, vocabulary, calibrated["parameters"]["alpha"], calibrated["features"]["prior"])
    adjusted = train.calibrate_bias(base, x, y, cap)
    cases = list(catalog.values()) + [
        {"genres": [], "directors": []},
        {"genres": ["Q9999999999999999999"], "directors": ["Q9999999999999999999"]},
        {"genres": [feature.split(":")[1] for feature in vocabulary if feature.startswith("genre:")] * 2
                   + ["Q9999999999999999999"],
         "directors": [feature.split(":")[1] for feature in vocabulary if feature.startswith("director:")] * 2},
    ]
    for case in cases:
        row = train.matrix(["Q1"], {"Q1": case}, vocabulary)
        case["expected"] = float(model.predict(row)[0])
        case["calibratedExpected"] = float(adjusted.predict(row)[0])
    output = Path(destination)
    output.parent.mkdir(parents=True, exist_ok=True)
    serving_ids = serving["split"]["train"]
    serving_vocabulary = serving["features"]["vocabulary"]
    serving_model = train.fit_grouped(train.matrix(serving_ids, catalog, serving_vocabulary),
                                      np.array([people[key]["scoreTenths"] / 10 for key in serving_ids]), serving_vocabulary, 1., serving["features"]["prior"])
    serving_cases = [{"genres": case["genres"], "directors": case["directors"],
                      "expected": float(serving_model.predict(train.matrix(["Q1"], {"Q1": case}, serving_vocabulary))[0])}
                     for case in cases]
    typed = deepcopy(prepared)
    for m in typed["dataset"]["inputs"]["catalog"]:
        if m["externalId"] in ("Q7", "Q3", "Q11"):
            m["genres"].append("Q12336042" if m["externalId"] == "Q11" else "Q853630")
            m["directors"].append("Q301")
    typed["dataset"]["snapshotSha256"] = train.digest(train.encoded(typed["dataset"]["inputs"]))
    typed_model = train.train(typed, "fixture", train.digest(train.encoded(typed)))
    output.write_bytes(train.encoded({"model": artifact, "typedModel": typed_model, "cases": cases, "calibratedModel": calibrated,
                                     "automaticModel": serving, "automaticCases": serving_cases}) + b"\n")


if __name__ == "__main__":
    write(sys.argv[1])
