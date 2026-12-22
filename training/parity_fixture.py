"""Gera somente em build/ uma fixture fictícia com previsões do Ridge Python real."""

from pathlib import Path
import sys

import numpy as np
from sklearn.linear_model import Ridge

import train


def write(destination):
    prepared, file_sha = train.load(Path(__file__).parent / "fixtures" / "experiment.json")
    artifact = train.train(prepared, "fixture", file_sha)
    data, catalog, people = train.validate(prepared)
    vocabulary = artifact["features"]["vocabulary"]
    ids = data["split"]["train"]
    model = Ridge(alpha=artifact["parameters"]["alpha"], fit_intercept=True, solver="svd").fit(
        train.matrix(ids, catalog, vocabulary), [people[key]["scoreTenths"] / 10 for key in ids])
    np.testing.assert_array_equal(model.coef_, artifact["parameters"]["coefficients"])
    assert model.intercept_ == artifact["parameters"]["intercept"]
    cases = list(catalog.values()) + [
        {"genres": [], "directors": []},
        {"genres": ["Q9999999999999999999"], "directors": ["Q9999999999999999999"]},
        {"genres": [feature.split(":")[1] for feature in vocabulary if feature.startswith("genre:")] * 2
                   + ["Q9999999999999999999"],
         "directors": [feature.split(":")[1] for feature in vocabulary if feature.startswith("director:")] * 2},
    ]
    for case in cases:
        case["expected"] = float(model.predict(train.matrix(["Q1"], {"Q1": case}, vocabulary))[0])
    output = Path(destination)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(train.encoded({"model": artifact, "cases": cases}) + b"\n")


if __name__ == "__main__":
    write(sys.argv[1])
