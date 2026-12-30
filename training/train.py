"""Treino offline M3A.2; entrada validada pelo Gradle prepareTraining, sem banco/rede."""

import argparse
from copy import copy
import hashlib
import importlib.metadata
import json
import math
from pathlib import Path
import platform
import re
import sys

import numpy as np
from sklearn.linear_model import Ridge
from sklearn.metrics import mean_absolute_error

ALPHAS = (0.1, 1.0, 10.0)
FEATURE_VERSION = "genre-director-v1"
DATASET_FORMAT = "recommender-dataset/v3"
# A normalized director block averages known weights. A cap of 0.25 bounds
# the score difference between any two sets of directors to 0.5 on 0–10.
DIRECTOR_CAPS = (0.0, 0.25)


def encoded(value):
    return json.dumps(value, ensure_ascii=False, allow_nan=False, separators=(",", ":")).encode("utf-8")


def digest(value):
    return hashlib.sha256(value).hexdigest()


def require(condition):
    if not condition:
        raise ValueError("Experimento inválido ou bloqueado; gere novamente com prepareTraining.")


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result)
        result[key] = value
    return result


def load(path):
    with Path(path).open("rb") as source:
        raw = source.read(20_000_001)
    require(len(raw) <= 20_000_000)
    return json.loads(raw, object_pairs_hook=unique_object,
                      parse_constant=lambda _: require(False)), digest(raw)


def features(metadata):
    return {f"{block}:{value}" for block, key in (("genre", "genres"), ("director", "directors"))
            for value in metadata[key]}


def matrix(ids, catalog, vocabulary):
    # shortcut: matriz densa limitada a 10 milhões de células; usar sparse se uma base real exceder esse limite.
    require(len(ids) * len(vocabulary) <= 10_000_000)
    positions = {feature: index for index, feature in enumerate(vocabulary)}
    result = np.zeros((len(ids), len(vocabulary)), dtype=np.float64)
    for row, external_id in enumerate(ids):
        for block, key in (("genre", "genres"), ("director", "directors")):
            known = sorted({f"{block}:{value}" for value in catalog[external_id][key]} & positions.keys())
            for feature in known:
                result[row, positions[feature]] = 1.0 / len(known)
    return result


def validated_catalog(inputs):
    catalog = {m["externalId"]: m for m in inputs["catalog"]}
    require(len(catalog) == len(inputs["catalog"]))
    for metadata in catalog.values():
        countries = metadata.get("productionCountries")
        require(isinstance(countries, dict) and countries.get("complete") is True)
        ids = countries.get("ids")
        require(isinstance(ids, list) and ids and "Q668" not in ids)
        require(all(isinstance(key, str) and re.fullmatch(r"Q[1-9][0-9]{0,14}", key) for key in ids))
    require(all(person["externalId"] in catalog for person in inputs["personal"]))
    for key in inputs["poolIds"]:
        year = catalog.get(key, {}).get("confirmedYear")
        require(type(year) is int and 1985 <= year <= 9999)
    return catalog


def validate(prepared):
    require(prepared["format"] == "recommender-experiment/v3")
    data = prepared["dataset"]
    require(data["format"] == DATASET_FORMAT and data["protocol"]["version"] == "film-split-v1")
    require(data["permission"]["provider"] == "WIKIDATA" and data["permission"]["license"] == "CC0-1.0")
    require(not data["blockers"] and digest(encoded(data["inputs"])) == data["snapshotSha256"])
    inputs = data["inputs"]
    catalog = validated_catalog(inputs)
    people = {p["externalId"]: p for p in inputs["personal"] if p["externalId"] is not None}
    require(len(people) == sum(p["externalId"] is not None for p in inputs["personal"]))
    for person in inputs["personal"]:
        score = person["scoreTenths"]
        require(score is None or type(score) is int and 0 <= score <= 100)
    eligible = {key for key, p in people.items() if p["scoreTenths"] is not None
                and key in catalog and features(catalog[key])}
    ordered = sorted(eligible, key=lambda key: digest(f"film-split-v1:{key}".encode()))
    held_out = max(1, len(ordered) // 5) if len(ordered) >= 3 else 0
    end = len(ordered) - 2 * held_out
    require(data["split"] == {"train": ordered[:end], "validation": ordered[end:end + held_out], "test": ordered[end + held_out:]})
    require(all(data["split"].values()))
    require(len({people[key]["scoreTenths"] for key in data["split"]["train"]}) > 1)
    excluded = {key for key, p in people.items() if p["scoreTenths"] is not None or p["dates"] or p["notInterested"]}
    candidates = sorted(set(inputs["poolIds"]) - excluded)
    require(prepared["general"] == candidates)
    scores = prepared["contentV1"]
    require(sorted(item["externalId"] for item in scores) == candidates)
    require(all(type(item["score"]) in (int, float) and math.isfinite(item["score"]) for item in scores))
    require(scores == sorted(scores, key=lambda item: (-item["score"], item["externalId"])))
    return data, catalog, people


def calibrate_bias(base, train_x, train_y, directors, cap):
    """Freeze the Ridge fit, bound director weights and fit one MAE offset."""
    model = copy(base)
    model.coef_ = base.coef_.copy()
    model.coef_[directors] = np.clip(model.coef_[directors], -cap, cap)
    # The median residual minimizes absolute error for a fixed linear term.
    model.intercept_ = float(np.median(train_y - train_x @ model.coef_))
    return model


def select_ridge(train_x, train_y, validation_x, validation_y, vocabulary, calibrate):
    """Select a frozen fit without access to the test partition or candidate pool."""
    trials = []
    directors = np.array([feature.startswith("director:") for feature in vocabulary])
    caps = DIRECTOR_CAPS if directors.any() else (0.0,)
    best_key = baseline_key = None
    for alpha in ALPHAS:
        base = Ridge(alpha=alpha, fit_intercept=True, solver="svd").fit(train_x, train_y)
        options = [None]
        if calibrate and np.any(base.coef_[~directors]):
            options.extend(caps)
        for cap in options:
            candidate = base if cap is None else calibrate_bias(base, train_x, train_y, directors, cap)
            mae = float(mean_absolute_error(validation_y, candidate.predict(validation_x)))
            trial = {"alpha": alpha, "validationMae": mae}
            if calibrate:
                trial["directorCap"] = cap
            trials.append(trial)
            if cap is None and (baseline_key is None or (mae, alpha) < baseline_key):
                baseline_key, baseline = (mae, alpha), base
            key = (mae, cap is not None, alpha, cap)
            if best_key is None or key < best_key:
                best_key, model, selected_cap = key, candidate, cap
                bias_delta = float(candidate.intercept_ - base.intercept_)
    require(np.isfinite(model.coef_).all() and math.isfinite(model.intercept_))
    selection = {"criterion": "validation MAE; ties choose smaller alpha", "trials": trials,
                 "fitPartition": "train; no refit after selection", "trainingMean": float(train_y.mean())}
    if calibrate:
        selection.update({
            "criterion": "validation MAE, then unmodified Ridge, smaller alpha, smaller director cap",
            "calibration": "median-residual-v1" if selected_cap is not None else None,
            "directorCap": selected_cap, "biasDelta": bias_delta, "baselineAlpha": baseline.alpha,
            "trainingMedian": float(np.median(train_y)),
        })
    return model, baseline, selection


def train(prepared, data_kind, input_sha256, *, calibrate=False):
    require(data_kind in ("personal", "fixture"))
    data, catalog, people = validate(prepared)
    split = data["split"]
    vocabulary = sorted(set().union(*(features(catalog[key]) for key in split["train"])))
    require(vocabulary)
    train_x = matrix(split["train"], catalog, vocabulary)
    train_y = np.array([people[key]["scoreTenths"] / 10.0 for key in split["train"]])
    validation_x = matrix(split["validation"], catalog, vocabulary)
    validation_y = [people[key]["scoreTenths"] / 10.0 for key in split["validation"]]
    model, baseline, selection = select_ridge(train_x, train_y, validation_x, validation_y, vocabulary, calibrate)
    training_mean = selection["trainingMean"]
    metrics = {"benchmarks": {}} if calibrate else {}
    for name in ("validation", "test"):
        ids = split[name]
        observed = [people[key]["scoreTenths"] / 10.0 for key in ids]
        x = validation_x if name == "validation" else matrix(ids, catalog, vocabulary)
        predictions = model.predict(x)
        metrics[name] = {"count": len(ids), "ridgeMae": float(mean_absolute_error(observed, predictions)),
                         "trainingMeanMae": float(mean_absolute_error(observed, [training_mean] * len(ids)))}
        if calibrate:
            metrics["benchmarks"][name] = {
                "originalRidgeMae": float(mean_absolute_error(observed, baseline.predict(x))),
                "trainingMedianMae": float(mean_absolute_error(observed, [selection["trainingMedian"]] * len(ids))),
            }
    candidate_ids = prepared["general"]
    candidate_predictions = model.predict(matrix(candidate_ids, catalog, vocabulary)) if candidate_ids else []
    ridge_order = sorted([{"externalId": key, "score": float(value)}
                          for key, value in zip(candidate_ids, candidate_predictions)],
                         key=lambda item: (-item["score"], item["externalId"]))
    model_data = {
        "format": "recommender-model/v1", "strategy": "ridge-v1", "active": False, "dataKind": data_kind,
        "snapshotSha256": data["snapshotSha256"], "experimentFileSha256": input_sha256,
        "snapshotGeneratedAt": data["generatedAt"], "split": split,
        "permission": data["permission"], "coverage": data["coverage"],
        "features": {"version": FEATURE_VERSION, "vocabulary": vocabulary,
                     "normalization": "unique known IDs per block / known count; unknown IDs ignored",
                     "fitPartition": "train"},
        "parameters": {"alpha": model.alpha, "solver": "svd", "fitIntercept": True, "sampleWeight": "uniform",
                       "seed": None, "seedReason": "deterministic SVD solver; no random sampling",
                       "coefficients": model.coef_.tolist(), "intercept": float(model.intercept_),
                       "prediction": "unclipped linear score, not a personal rating or probability"},
        "selection": selection,
        "metrics": metrics,
        "candidateComparison": {"cohort": "confirmed release year >= 1985, excluding viewed, rated and dismissed films",
                                "profile": "rated training works only; no held-out labels or unrated signal",
                                "count": len(candidate_ids), "ridge": ridge_order,
                                "contentV1": prepared["contentV1"], "general": candidate_ids,
                                "qualityMetric": None},
        "environment": {"python": platform.python_version(),
                        "packages": {name: importlib.metadata.version(name) for name in
                                     ("numpy", "scipy", "scikit-learn", "joblib", "threadpoolctl", "narwhals", "cloudpickle")},
                        "trainingCodeSha256": digest(Path(__file__).read_bytes())},
        "limitations": [
            "Fixtures prove the pipeline, not personal preference; personal coverage requires human review.",
            "Small or unrepresentative partitions do not support broad statistical conclusions.",
            "Current ratings/catalog do not establish historical availability; this is not temporal evaluation.",
            "MAE measures held-out rating estimation, not discovery quality; predictions are not clipped to 0-10.",
            "Candidate orders share exclusions but have no known relevance; no Precision/Recall or quality gain claimed.",
            "Training uses uniform film weights; dates/repetitions enter only the content-v1 comparison.",
            "Artifact is private and inactive; Java parity, activation and fallback belong to M3A.3."
        ]}
    model_data["modelVersion"] = "ridge-v1-" + digest(encoded(model_data))[:16]
    encoded(model_data)
    return model_data


def save(model, destination):
    payload = encoded(model) + b"\n"
    destination = Path(destination)
    destination.mkdir(mode=0o700)
    created = []
    try:
        for name, content in (("model.json", payload),
                              ("model.json.sha256", f"{digest(payload)}  model.json\n".encode())):
            path = destination / name
            with path.open("xb") as output:
                created.append(path)
                path.chmod(0o600)
                output.write(content)
    except OSError:
        for path in created:
            path.unlink()
        destination.rmdir()
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, help="JSON privado gerado por prepareTraining")
    parser.add_argument("--output", required=True, help="nova pasta privada para este experimento")
    parser.add_argument("--data-kind", required=True, choices=("personal", "fixture"), help="origem dos dados, sem inferência automática")
    parser.add_argument("--calibrate", action="store_true",
                        help="comparar Ridge com ajuste da mediana dos resíduos e limite para direção")
    args = parser.parse_args()
    try:
        prepared, file_sha = load(args.input)
        model = train(prepared, args.data_kind, file_sha, calibrate=args.calibrate)
        save(model, args.output)
    except (OSError, ValueError, KeyError, TypeError, OverflowError):
        print("Treino não concluído: confira a entrada prepareTraining, bloqueios, dependências e um novo destino privado. Arquivos existentes não são sobrescritos.", file=sys.stderr)
        return 1
    print("Modelo offline salvo com métricas e checksum; não ativado. Dados: " + args.data_kind + ".")
    return 0


if __name__ == "__main__":
    sys.exit(main())
