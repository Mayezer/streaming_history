"""Treino offline M3A.2; entrada validada pelo Gradle prepareTraining, sem banco/rede."""

import argparse
from dataclasses import dataclass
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
POLICY = json.loads(Path(__file__).with_name("policy.json").read_text(encoding="utf-8"))
FEATURE_VERSION = POLICY["version"]
DATASET_FORMAT = "recommender-dataset/v5"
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


def blocks(metadata):
    ids = {POLICY["aliases"].get(key, key) for key in metadata["genres"]}
    types = ids.intersection(POLICY["types"])
    return {"genre": ids - types, "type": types, "director": set(metadata["directors"])}


def features(metadata):
    return {f"{block}:{value}" for block, values in blocks(metadata).items() for value in values}


def diversify(ids, catalog):
    top, deferred, counts = [], [], {}
    for key in ids:
        directors = set(catalog[key]["directors"])
        if len(top) == 10 or any(counts.get(d, 0) >= 2 for d in directors):
            deferred.append(key)
            continue
        top.append(key)
        for director in directors:
            counts[director] = counts.get(director, 0) + 1
    return top + deferred if len(top) == 10 else top


def matrix(ids, catalog, vocabulary):
    # shortcut: matriz densa limitada a 10 milhões de células; usar sparse se uma base real exceder esse limite.
    require(len(ids) * len(vocabulary) <= 10_000_000)
    positions = {feature: index for index, feature in enumerate(vocabulary)}
    result = np.zeros((len(ids), len(vocabulary)), dtype=np.float64)
    for row, external_id in enumerate(ids):
        for block, values in blocks(catalog[external_id]).items():
            known = sorted({f"{block}:{value}" for value in values} & positions.keys())
            for feature in known:
                result[row, positions[feature]] = 1.0 / len(known)
    return result


def preference_profile(value):
    require(isinstance(value, dict) and set(value) == {"version", "genres"})
    require(value["version"] == "declared-genres-v1")
    genres = value["genres"]
    require(isinstance(genres, list) and len(genres) <= 64)
    require(all(isinstance(key, str) and re.fullmatch(r"Q[1-9][0-9]{0,14}", key)
                and key not in POLICY["types"] and key not in POLICY["aliases"] for key in genres))
    require(genres == sorted(set(genres)))
    return value


def declared_prior(inputs, ids, catalog):
    profile = preference_profile(inputs["preferences"])
    return {"profile": profile, "support": {key: sum(key in blocks(catalog[film])["genre"] for film in ids)
            for key in profile["genres"]}}


def vocabulary_for(ids, catalog, profile):
    return sorted(set().union(*(features(catalog[key]) for key in ids),
                             {"genre:" + key for key in profile["genres"]}))


def validated_catalog(inputs):
    preference_profile(inputs["preferences"])
    catalog = {m["externalId"]: m for m in inputs["catalog"]}
    require(len(catalog) == len(inputs["catalog"]))
    for key, metadata in catalog.items():
        require(re.fullmatch(r"Q[1-9][0-9]{0,18}", key) is not None)
        for block in ("genres", "directors"):
            require(isinstance(metadata[block], list))
            require(all(re.fullmatch(r"Q[1-9][0-9]{0,18}", value) for value in metadata[block]))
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


def candidate_cohort(inputs, people):
    excluded = {key for key, p in people.items() if p["scoreTenths"] is not None or p["dates"] or p["notInterested"]}
    return sorted(set(inputs["poolIds"]) - excluded)


def validate(prepared):
    require(prepared["format"] == "recommender-experiment/v5")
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
                and key in catalog and catalog[key]["genres"]}
    ordered = sorted(eligible, key=lambda key: digest(f"film-split-v1:{key}".encode()))
    held_out = max(1, len(ordered) // 5) if len(ordered) >= 3 else 0
    end = len(ordered) - 2 * held_out
    require(data["split"] == {"train": ordered[:end], "validation": ordered[end:end + held_out], "test": ordered[end + held_out:]})
    require(all(data["split"].values()))
    require(len({people[key]["scoreTenths"] for key in data["split"]["train"]}) > 1)
    candidates = candidate_cohort(inputs, people)
    require(prepared["general"] == diversify(candidates, catalog))
    declared = prepared["declaredGenres"]
    require(len({item["externalId"] for item in declared}) == len(declared))
    require(all(item["externalId"] in candidates and type(item["score"]) in (int, float)
                and math.isfinite(item["score"]) for item in declared))
    expected_prior = {key: sum(0.325 for genre in blocks(catalog[key])["genre"]
                              if genre in inputs["preferences"]["genres"]) / max(1, len(blocks(catalog[key])["genre"]))
                      for key in candidates}
    expected_order = diversify(sorted(candidates, key=lambda key: (-expected_prior[key], key)), catalog)
    require([item["externalId"] for item in declared] == expected_order)
    require(all(abs(item["score"] - expected_prior[item["externalId"]]) < 1e-12 for item in declared))
    scores = prepared["contentV3"]
    require(all(type(item["score"]) in (int, float) and math.isfinite(item["score"]) for item in scores))
    ordered = [item["externalId"] for item in sorted(scores, key=lambda item: (-item["score"], item["externalId"]))]
    require(len(ordered) == len(set(ordered)) and set(ordered).issubset(candidates))
    ordered.extend(sorted(set(candidates) - set(ordered)))
    require([item["externalId"] for item in scores] == diversify(ordered, catalog))
    return data, catalog, people


@dataclass
class GroupedRidge:
    alpha: float
    coef_: np.ndarray
    intercept_: float
    directors: np.ndarray

    def predict(self, x):
        main = x[:, ~self.directors] @ self.coef_[~self.directors]
        direction = x[:, self.directors] @ self.coef_[self.directors]
        limit = np.abs(main) / 19
        return self.intercept_ + main + np.clip(direction, -limit, limit)


def fit_grouped(x, y, vocabulary, alpha, prior=None):
    weights = np.zeros(len(vocabulary))
    mean = float(y.mean())
    require(any(not name.startswith("director:") for name in vocabulary))
    masks = {block: np.array([name.startswith(block + ":") for name in vocabulary])
             for block in ("genre", "type", "director")}
    for block, mask in masks.items():
        if mask.any():
            # Fit direction last, on the residual. It cannot alter either content fit.
            target = y - x @ weights if block == "director" else y
            fit = Ridge(alpha=alpha, solver="svd").fit(x[:, mask], target)
            weights[mask] = np.clip(fit.coef_, -5, 5) * POLICY["weights"][block]
            if block == "genre" and prior is not None:
                for i, name in enumerate(vocabulary):
                    key = name.removeprefix("genre:")
                    if name.startswith("genre:") and key in prior["support"]:
                        weight = 3 / (3 + prior["support"][key])
                        weights[i] = (1 - weight) * weights[i] + weight * 2.5 * POLICY["weights"]["genre"]
    require(np.isfinite(weights).all() and math.isfinite(mean))
    return GroupedRidge(alpha, weights, mean, masks["director"])


def calibrate_bias(base, train_x, train_y, cap):
    coefficients = base.coef_.copy()
    coefficients[base.directors] = np.clip(coefficients[base.directors], -cap, cap)
    model = GroupedRidge(base.alpha, coefficients, 0., base.directors)
    model.intercept_ = float(np.median(train_y - model.predict(train_x)))
    return model


def select_ridge(train_x, train_y, validation_x, validation_y, vocabulary, calibrate, prior=None):
    """Select a frozen fit without access to the test partition or candidate pool."""
    trials = []
    directors = np.array([feature.startswith("director:") for feature in vocabulary])
    caps = DIRECTOR_CAPS if directors.any() else (0.0,)
    best_key = baseline_key = None
    for alpha in ALPHAS:
        base = fit_grouped(train_x, train_y, vocabulary, alpha, prior)
        options = [None]
        if calibrate and np.any(base.coef_[~directors]):
            options.extend(caps)
        for cap in options:
            candidate = base if cap is None else calibrate_bias(base, train_x, train_y, cap)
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
            "criterion": "validation MAE, then uncalibrated grouped Ridge, smaller alpha, smaller director cap",
            "calibration": "median-residual-v1" if selected_cap is not None else None,
            "directorCap": selected_cap, "biasDelta": bias_delta, "baselineAlpha": baseline.alpha,
            "trainingMedian": float(np.median(train_y)),
        })
    return model, baseline, selection


def train(prepared, data_kind, input_sha256, *, calibrate=False):
    require(data_kind in ("personal", "fixture"))
    data, catalog, people = validate(prepared)
    split = data["split"]
    prior = declared_prior(data["inputs"], split["train"], catalog)
    vocabulary = vocabulary_for(split["train"], catalog, prior["profile"])
    require(vocabulary)
    train_x = matrix(split["train"], catalog, vocabulary)
    train_y = np.array([people[key]["scoreTenths"] / 10.0 for key in split["train"]])
    validation_x = matrix(split["validation"], catalog, vocabulary)
    validation_y = [people[key]["scoreTenths"] / 10.0 for key in split["validation"]]
    model, baseline, selection = select_ridge(train_x, train_y, validation_x, validation_y, vocabulary, calibrate, prior)
    training_mean = selection["trainingMean"]
    metrics = {"benchmarks": {}}
    genres = np.array([name.startswith("genre:") for name in vocabulary])
    for name in ("validation", "test"):
        ids = split[name]
        observed = [people[key]["scoreTenths"] / 10.0 for key in ids]
        x = validation_x if name == "validation" else matrix(ids, catalog, vocabulary)
        predictions = model.predict(x)
        metrics[name] = {"count": len(ids), "ridgeMae": float(mean_absolute_error(observed, predictions)),
                         "trainingMeanMae": float(mean_absolute_error(observed, [training_mean] * len(ids)))}
        metrics["benchmarks"][name] = {
            "genreMae": float(mean_absolute_error(observed, training_mean + x[:, genres] @ baseline.coef_[genres])),
            "genreTypeMae": float(mean_absolute_error(observed, training_mean + x[:, ~baseline.directors] @ baseline.coef_[~baseline.directors])),
            "groupedMae": float(mean_absolute_error(observed, baseline.predict(x))),
            "trainingMedianMae": float(mean_absolute_error(observed, [np.median(train_y)] * len(ids))),
        }
    candidate_ids = candidate_cohort(data["inputs"], people)
    candidate_predictions = model.predict(matrix(candidate_ids, catalog, vocabulary)) if candidate_ids else []
    scores = dict(zip(candidate_ids, candidate_predictions))
    ordered = sorted(scores, key=lambda key: (-scores[key], key))
    ridge_order = [{"externalId": key, "score": float(scores[key])} for key in diversify(ordered, catalog)]
    model_data = {
        "format": "recommender-model/v5", "strategy": "ridge-v5", "active": False, "dataKind": data_kind,
        "snapshotSha256": data["snapshotSha256"], "experimentFileSha256": input_sha256,
        "snapshotGeneratedAt": data["generatedAt"], "split": split,
        "permission": data["permission"], "coverage": data["coverage"],
        "features": {"prior": prior, "version": FEATURE_VERSION, "vocabulary": vocabulary, "policy": POLICY,
                     "normalization": "unique known IDs per block / known count; unknown IDs ignored",
                     "fitPartition": "train"},
        "parameters": {"alpha": model.alpha, "solver": "svd", "fitIntercept": True, "sampleWeight": "uniform",
                       "seed": None, "seedReason": "deterministic SVD solver; no random sampling",
                       "coefficients": model.coef_.tolist(), "intercept": float(model.intercept_),
                       "prediction": "bounded grouped affinity v2"},
        "selection": selection,
        "metrics": metrics,
        "candidateComparison": {"cohort": "confirmed release year >= 1985, excluding viewed, rated and dismissed films",
                                "profile": "rated training works only; no held-out labels or unrated signal",
                                "count": len(candidate_ids), "ridge": ridge_order,
                                "contentV3": prepared["contentV3"], "declaredGenres": prepared["declaredGenres"], "general": prepared["general"],
                                "diversity": POLICY["diversity"], "withheld": len(candidate_ids) - len(ridge_order),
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
            "Training uses uniform film weights; dates/repetitions enter only the content-v2 comparison.",
            "Private inactive artifact. Declared genres are priors, never rating labels; support uses training works only.",
            "Missing types have zero weight. Direction alone cannot raise affinity."
        ]}
    model_data["modelVersion"] = "ridge-v5-" + digest(encoded(model_data))[:16]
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
