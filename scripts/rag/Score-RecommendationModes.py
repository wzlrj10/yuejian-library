import argparse
import json
import math
import statistics
import unicodedata
from pathlib import Path


def read_results(path):
    results = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        if not line.strip():
            continue
        row = json.loads(line)
        key = (row["id"], row["mode"])
        if key in results:
            raise ValueError(f"{path}: duplicate result for {key}")
        results[key] = row
    return results


def normalized(text):
    return unicodedata.normalize("NFKC", text or "").strip().casefold()


def direction_evidence(item):
    label = normalized(item.get("direction"))
    excerpt = normalized(item.get("evidenceExcerpt"))
    return bool(label and label in excerpt and item.get("evidenceField") in {"TOC_SUMMARY", "SUMMARY"})


def latency(rows):
    durations = sorted(row["elapsedMs"] for row in rows)
    return {
        "median_ms": statistics.median(durations),
        "p95_ms": durations[math.ceil(len(durations) * 0.95) - 1],
    }


def score(questions, rows):
    metrics = dict(
        requests=len(rows), errors=0, filter_violations=0, explore_directions=0,
        explore_at_least_two=0, explore_empty=0, explore_items=0, explore_unlabeled_items=0,
        explore_unmatched_titles=0, explore_accepted_titles_without_evidence=0, specific_first_hits=0,
        specific_cases=0, negative_false_positives=0, negative_cases=0, exact_correct=0,
        exact_cases=0, clarify_correct=0, clarify_cases=0, explicitly_forbidden_items=0,
    )
    review = []
    for question, row in zip(questions, rows, strict=True):
        if row["status"] != 200:
            metrics["errors"] += 1
        if row["filterViolation"]:
            metrics["filter_violations"] += 1
        items = row["items"]
        titles = [item["title"] for item in items]
        forbidden = question.get("forbidden", [])
        metrics["explicitly_forbidden_items"] += sum("*" in forbidden or title in forbidden for title in titles)
        kind = question["kind"]
        if kind == "explore":
            acceptable = {title for books in question["directions"].values() for title in books}
            evidenced = {item["title"] for item in items if direction_evidence(item)}
            covered = [label for label, books in question["directions"].items() if evidenced.intersection(books)]
            unmatched = [title for title in titles if title not in acceptable]
            metrics["explore_directions"] += len(covered)
            metrics["explore_at_least_two"] += len(covered) >= 2
            metrics["explore_empty"] += not items
            metrics["explore_items"] += len(items)
            metrics["explore_unlabeled_items"] += sum(not item.get("direction") for item in items)
            metrics["explore_unmatched_titles"] += len(unmatched)
            metrics["explore_accepted_titles_without_evidence"] += sum(
                item["title"] in acceptable and not direction_evidence(item) for item in items
            )
            review.append({"id": question["id"], "covered": covered, "unmatched": unmatched})
        elif kind in {"specific", "regression"}:
            metrics["specific_cases"] += 1
            metrics["specific_first_hits"] += bool(titles and titles[0] in question["targets"])
        elif kind == "negative":
            metrics["negative_cases"] += 1
            metrics["negative_false_positives"] += bool(titles)
        elif kind in {"exact", "bareTitle"}:
            metrics["exact_cases"] += 1
            metrics["exact_correct"] += row["matchMode"] == "EXACT_TITLE" and titles == question["targets"]
        elif kind == "clarify":
            metrics["clarify_cases"] += 1
            metrics["clarify_correct"] += row["matchMode"] == "CLARIFY" and not titles
    metrics["all_latency"] = latency(rows)
    metrics["explore_latency"] = latency([row for row in rows if row["kind"] == "explore"])
    return {"metrics": metrics, "direction_review": review}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("results", type=Path)
    parser.add_argument("--fixture", type=Path, default=Path(__file__).parent / "fixtures/catalog-broad-holdout.json")
    args = parser.parse_args()
    questions = json.loads(args.fixture.read_text(encoding="utf-8-sig"))
    results = read_results(args.results)
    report = {}
    for mode in ("VECTOR_ONLY", "CHAT_ASSISTED"):
        missing = [question["id"] for question in questions if (question["id"], mode) not in results]
        if missing:
            parser.error(f"{mode}: missing {', '.join(missing)}")
        report[mode] = score(questions, [results[question["id"], mode] for question in questions])
    vector = {row["id"]: row for row in report["VECTOR_ONLY"]["direction_review"]}
    paired = []
    for chat in report["CHAT_ASSISTED"]["direction_review"]:
        local = vector[chat["id"]]
        lost = [direction for direction in local["covered"] if direction not in chat["covered"]]
        gained = [direction for direction in chat["covered"] if direction not in local["covered"]]
        added_unmatched = [title for title in chat["unmatched"] if title not in local["unmatched"]]
        paired.append({"id": chat["id"], "gained": gained, "lost": lost, "added_unmatched": added_unmatched})
    report["paired"] = {
        "more_directions": sum(len(row["gained"]) > len(row["lost"]) for row in paired),
        "fewer_directions": sum(len(row["gained"]) < len(row["lost"]) for row in paired),
        "lost_any_direction": sum(bool(row["lost"]) for row in paired),
        "added_unmatched_titles": sum(len(row["added_unmatched"]) for row in paired),
        "details": paired,
    }
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
