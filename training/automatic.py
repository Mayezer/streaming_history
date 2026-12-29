"""Modelo de uso: Ridge fixo ajustado a todas as notas utilizáveis, sem avaliação de teste."""

import argparse
import json
import math
import re
import sys
from pathlib import Path

import numpy as np
from sklearn.linear_model import Ridge

from train import DATASET_FORMAT, encoded, digest, features, load, matrix, require, save


def train_automatic(data, data_kind, input_sha):
    require(data_kind in ("personal", "fixture"))
    require(data["format"] == DATASET_FORMAT)
    require(data["permission"]["provider"] == "WIKIDATA" and data["permission"]["license"] == "CC0-1.0")
    inputs = data["inputs"]
    require(digest(encoded(inputs)) == data["snapshotSha256"])
    catalog = {m["externalId"]: m for m in inputs["catalog"]}
    require(len(catalog) == len(inputs["catalog"]))
    for key, metadata in catalog.items():
        require(re.fullmatch(r"Q[1-9][0-9]{0,18}", key) is not None)
        require(all(re.fullmatch(r"Q[1-9][0-9]{0,18}", value) for block in ("genres", "directors") for value in metadata[block]))
    people = {}
    for person in inputs["personal"]:
        score = person["scoreTenths"]
        require(score is None or type(score) is int and 0 <= score <= 100)
        key = person["externalId"]
        if key is not None:
            require(key not in people)
            people[key] = person
    ids = sorted(key for key, p in people.items()
                 if p["scoreTenths"] is not None and key in catalog and features(catalog[key]))
    require(bool(ids))
    vocabulary = sorted(set().union(*(features(catalog[key]) for key in ids)))
    targets = np.array([people[key]["scoreTenths"] / 10.0 for key in ids])
    # Alpha 1 foi escolhido no experimento offline; atualizações não reutilizam o teste para ajuste.
    fitted = Ridge(alpha=1.0, fit_intercept=True, solver="svd").fit(matrix(ids, catalog, vocabulary), targets)
    require(np.isfinite(fitted.coef_).all() and math.isfinite(fitted.intercept_))
    model = {
        "format": "recommender-model/v2", "strategy": "ridge-v2", "active": False, "dataKind": data_kind,
        "snapshotSha256": data["snapshotSha256"], "experimentFileSha256": input_sha,
        "snapshotGeneratedAt": data["generatedAt"], "split": {"train": ids, "validation": [], "test": []},
        "permission": data["permission"], "coverage": data["coverage"],
        "features": {"version": "genre-director-v1", "vocabulary": vocabulary,
                     "normalization": "unique known IDs per block / known count; unknown IDs ignored", "fitPartition": "all-rated"},
        "parameters": {"alpha": 1.0, "solver": "svd", "fitIntercept": True, "sampleWeight": "uniform",
                       "seed": None, "seedReason": "deterministic SVD solver; no random sampling",
                       "coefficients": fitted.coef_.tolist(), "intercept": float(fitted.intercept_),
                       "prediction": "unclipped linear score, not a personal rating or probability"},
        "selection": {"criterion": "fixed alpha from the offline experiment; no live test tuning"},
        "metrics": {"validation": None, "test": None}, "candidateComparison": {},
        "environment": {"trainingCodeSha256": digest(Path(__file__).read_bytes())},
        "limitations": ["All usable current ratings fit this serving model; no independent test metric is claimed.",
                        "Interest and viewing without a rating are not satisfaction labels.",
                        "Unknown features contribute zero; scores are not calibrated probabilities."]}
    model["modelVersion"] = "ridge-v2-" + digest(encoded(model))[:16]
    encoded(model)
    return model


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--data-kind", required=True, choices=("personal", "fixture"))
    args = parser.parse_args()
    try:
        data, sha = load(args.input)
        save(train_automatic(data, args.data_kind, sha), args.output)
    except (OSError, ValueError, KeyError, TypeError, OverflowError):
        print("Atualização não concluída: confira os dados utilizáveis e o ambiente Python.", file=sys.stderr)
        return 1
    print("Modelo de uso salvo; ativação depende da autorização automática local.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
