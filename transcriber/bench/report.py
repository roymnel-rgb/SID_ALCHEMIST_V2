"""Score saved benchmark outputs against the references and write a Markdown report.

    python -m bench.report RESULTS_DIR CLIPS_DIR > report.md
"""
from __future__ import annotations

import json
import sys
from collections import defaultdict
from pathlib import Path

import numpy as np

from sidtranscribe import postprocess
from sidtranscribe.engine import PREFER
from sidtranscribe.notes import FAMILY, Note

from .datasets import load_reference, window
from .metrics import evaluate, summarize

STEM_COVERS = {"stem:vocals": {"vocals"}, "stem:bass": {"bass"}, "stem:drums": {"drums"}}
FAMILIES = ["vocals", "bass", "keys", "guitar", "strings", "brass_winds", "synth", "drums"]


def _notes(rows: list) -> list[Note]:
    return [Note(s, e, p, i, sources=set()) for s, e, p, i in rows]


def _covers(passes: dict[str, list[Note]]) -> dict[str, set[str]]:
    out = {}
    for name, notes in passes.items():
        if name in STEM_COVERS:
            out[name] = STEM_COVERS[name]
        elif name == "stem:other":
            out[name] = set(FAMILY.values()) - {"vocals", "bass", "drums"}
        elif name == "mix:conditioned":
            out[name] = {FAMILY.get(n.instrument, "other") for n in notes} or set(FAMILY.values())
        else:
            out[name] = set(FAMILY.values())
    return out


def variants(record: dict) -> dict[str, list[Note]]:
    """Every way of using one method's saved passes that the report compares."""
    raw = {k: _notes(v) for k, v in record["passes"].items()}
    passes = {k: postprocess.drop_runaways(v) for k, v in raw.items()}
    delay = record["info"].get("onset_delay_mix") or 0.0
    shifted = {k: [n.shifted(-delay) for n in v] for k, v in passes.items()}
    out = {}
    if record["method"].startswith("muscriptor"):
        out["mix (raw model output)"] = [n.shifted(-delay) for n in raw["mix"]]
        out["mix (no lag fix)"] = passes["mix"]
        out["mix"] = shifted["mix"]
        if "mix:conditioned" in shifted:
            out["mix + conditioning"] = shifted["mix:conditioned"]
        stems = {k: v for k, v in shifted.items() if k.startswith("stem:")}
        if stems:
            out["stems"] = postprocess.combine(stems, covers=_covers(stems), prefer=PREFER)
        mixes = {k: v for k, v in shifted.items() if k.startswith("mix")}
        if len(mixes) == 2:
            both = postprocess.combine(mixes, covers=_covers(mixes))
            out["mix 2 passes, agreed"] = postprocess.keep_confident(both, 1.0)
        if stems:
            fused = postprocess.combine(shifted, covers=_covers(shifted), prefer=PREFER)
            for t in (0.0, 0.34, 0.5, 0.67, 1.0):
                out[f"fusion, confidence >= {t:.2f}"] = postprocess.keep_confident(fused, t)
    else:
        out["mix"] = passes["mix"]
    base = list(out.items())
    for name, notes in base:
        if "no lag fix" in name or "raw" in name:
            continue
        out[f"{name} + clean-up"] = postprocess.cleanup([n.shifted(0) for n in notes], harmonics=False)
        out[f"{name} + clean-up + overtones"] = postprocess.cleanup([n.shifted(0) for n in notes], harmonics=True)
    return out


def crepe_variants(record: dict) -> dict[str, list[Note]]:
    from sidtranscribe.backends.pitchtrack import simplify
    p = {k: _notes(v) for k, v in record["passes"].items()}
    voc, bass = p.get("pitch:vocals", []), p.get("pitch:bass", [])
    return {"vocals + bass (as tracked)": voc + bass,
            "vocals + bass (ornaments folded)": simplify([n.shifted(0) for n in voc]) + simplify([n.shifted(0) for n in bass])}


def combined_variants(ms: dict, crepe: dict) -> dict[str, list[Note]]:
    """MuScriptor's best combinations with CREPE's vocal and bass lines swapped in or added."""
    from sidtranscribe.backends.pitchtrack import simplify
    base = variants(ms)
    c = {k: _notes(v) for k, v in crepe["passes"].items()}
    voc = simplify(c.get("pitch:vocals", []))
    bass = simplify(c.get("pitch:bass", []))
    out = {}
    for name in ("mix", "stems", "fusion, confidence >= 0.50", "fusion, confidence >= 0.34"):
        if name not in base:
            continue
        notes = base[name]
        keep = [n for n in notes if FAMILY.get(n.instrument) not in ("vocals",)]
        out[f"{name}, CREPE vocals"] = keep + [n.shifted(0) for n in voc]
        keep2 = [n for n in keep if FAMILY.get(n.instrument) != "bass"]
        out[f"{name}, CREPE vocals and bass"] = keep2 + [n.shifted(0) for n in voc] + [n.shifted(0) for n in bass]
        merged = postprocess.combine({"ms": notes, "crepe": voc + bass},
                                     covers={"ms": set(FAMILY.values()), "crepe": {"vocals", "bass"}})
        out[f"{name}, CREPE agreement"] = merged
    return out


def score(results: Path, clips: Path) -> tuple[dict, dict]:
    per: dict[str, list[dict]] = defaultdict(list)
    seconds: dict[str, list[float]] = defaultdict(list)
    records = [json.loads(p.read_text()) for p in sorted(results.glob("*__*.json"))]
    by_clip: dict[str, dict[str, dict]] = defaultdict(dict)
    for r in records:
        by_clip[r["clip"]][r["method"]] = r
    for clip, methods in sorted(by_clip.items()):
        ref = load_reference(clips / f"{clip}.flac")
        for method, record in methods.items():
            vs = crepe_variants(record) if method == "crepe-stems" else variants(record)
            for name, notes in vs.items():
                per[f"{method} | {name}"].append(evaluate(ref, notes, window()))
            for k, v in record["info"].get("seconds", {}).items():
                seconds[f"{method} | {k}"].append(v)
        if "crepe-stems" in methods:
            for method, record in methods.items():
                if method.startswith("muscriptor"):
                    for name, notes in combined_variants(record, methods["crepe-stems"]).items():
                        per[f"{method} | {name}"].append(evaluate(ref, notes, window()))
    return {k: summarize(v) for k, v in per.items()}, {k: float(np.mean(v)) for k, v in seconds.items()}


def _pct(x) -> str:
    return "" if x is None else f"{100 * x:.1f}"


def markdown(summary: dict, seconds: dict) -> str:
    lines = ["| Method | Variant | Clips | Onset F1 | Offset F1 | Frame F1 | Drums F1 | Multi F1 | Multi onset F1 |"
             " Onset error ms (median) | Duration within 20% |", "|" + "---|" * 11]
    for key, s in sorted(summary.items()):
        method, variant = key.split(" | ", 1)
        g = lambda k: s.get(k, {}).get("f1_mean")
        err = s.get("onset_error_ms", {}).get("median_abs")
        lines.append(f"| {method} | {variant} | {s['clips']} | {_pct(g('onset'))} | {_pct(g('offset'))} | "
                     f"{_pct(g('frame'))} | {_pct(g('drums'))} | {_pct(g('multi'))} | {_pct(g('multi_onset'))} | "
                     f"{'' if err is None else f'{err:.0f}'} | {_pct(s.get('duration_within_20pct'))} |")
    lines += ["", "Onset F1 by instrument family (pooled over clips; instrument family must match):", "",
              "| Method | Variant | " + " | ".join(FAMILIES) + " |", "|" + "---|" * (2 + len(FAMILIES))]
    for key, s in sorted(summary.items()):
        method, variant = key.split(" | ", 1)
        fam = s.get("family_onset_f1", {})
        lines.append(f"| {method} | {variant} | " + " | ".join(_pct(fam.get(f)) for f in FAMILIES) + " |")
    lines += ["", "Average seconds per 30-second clip, per pass (GitHub's 4-core runners, no graphics card):", "",
              "| Method | Pass | Seconds |", "|---|---|---|"]
    for key, v in sorted(seconds.items()):
        method, part = key.split(" | ", 1)
        lines.append(f"| {method} | {part} | {v:.0f} |")
    return "\n".join(lines) + "\n"


def main() -> None:
    results, clips = Path(sys.argv[1]), Path(sys.argv[2])
    summary, seconds = score(results, clips)
    (results / "summary.json").write_text(json.dumps({"summary": summary, "seconds": seconds}, indent=1))
    sys.stdout.write(markdown(summary, seconds))


if __name__ == "__main__":
    main()
