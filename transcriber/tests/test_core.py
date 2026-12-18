"""Tests that need no models: metrics, combining passes, clean-up, MIDI writing, references."""
import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from bench import datasets  # noqa: E402
from bench.metrics import evaluate, f1, summarize  # noqa: E402
from sidtranscribe import engine, midi_out, postprocess  # noqa: E402
from sidtranscribe.notes import Note, group_for_program  # noqa: E402


def song():
    notes = []
    for k in range(16):                                   # a melody, a bass line and drums
        t = 0.5 * k
        notes.append(Note(t, t + 0.45, 60 + (k % 5), "voice"))
        notes.append(Note(t, t + 0.4, 36 + (k % 3), "electric_bass"))
        notes.append(Note(t, t + 0.05, 36 if k % 2 == 0 else 38, "drums"))
    return notes


def test_perfect_transcription_scores_one():
    r = evaluate(song(), song())
    for key in ("onset", "offset", "frame", "drums", "multi", "multi_onset"):
        assert f1(r[key])[2] == pytest.approx(1.0), key
    assert all(abs(e) < 1e-6 for e in r["onset_errors_ms"])


def test_onsets_outside_tolerance_do_not_count():
    late = [n.shifted(0.08) for n in song()]
    r = evaluate(song(), late)
    assert f1(r["onset"])[2] == 0.0 and f1(r["drums"])[2] == 0.0
    near = [n.shifted(0.03) for n in song()]
    assert f1(evaluate(song(), near)["onset"])[2] == pytest.approx(1.0)


def test_wrong_instrument_only_hurts_multi():
    wrong = [Note(n.start, n.end, n.pitch, "acoustic_piano" if n.instrument == "voice" else n.instrument)
             for n in song()]
    r = evaluate(song(), wrong)
    assert f1(r["onset"])[2] == pytest.approx(1.0)
    assert f1(r["multi"])[2] < 0.75


def test_drum_classes_not_pitches():
    ref = [Note(1.0, 1.05, 42, "drums")]                 # closed hi-hat
    assert f1(evaluate(ref, [Note(1.0, 1.05, 44, "drums")])["drums"])[2] == 1.0    # pedal hi-hat: same class
    assert f1(evaluate(ref, [Note(1.0, 1.05, 38, "drums")])["drums"])[2] == 0.0    # snare: not


def test_window_and_summary():
    s = summarize([evaluate(song(), song(), window=(1.0, 6.0))])
    assert s["onset"]["f1_mean"] == pytest.approx(1.0)
    assert s["family_onset_f1"]["vocals"] == 1.0


def test_combine_gives_confidence_by_agreement():
    a = [Note(1.0, 1.5, 60, "voice"), Note(2.0, 2.5, 64, "voice"), Note(1.0, 1.5, 60, "acoustic_piano")]
    b = [Note(1.02, 1.4, 60, "voice"), Note(3.0, 3.5, 67, "voice")]
    out = postprocess.combine({"a": a, "b": b})
    voice = {n.pitch: n for n in out if n.instrument == "voice"}
    assert voice[60].confidence == 1.0 and voice[60].start == 1.0
    assert voice[64].confidence == 0.5 and voice[67].confidence == 0.5
    piano = [n for n in out if n.instrument == "acoustic_piano"]
    assert len(piano) == 1 and piano[0].confidence == 0.5        # a doubling in another family stays its own note
    assert len(postprocess.keep_confident(out, 1.0)) == 1


def test_combine_counts_only_passes_that_can_hear_a_family():
    stem = [Note(1.0, 1.5, 60, "voice")]
    other = [Note(1.0, 1.5, 48, "acoustic_piano")]
    out = postprocess.combine({"stem:vocals": stem, "stem:other": other},
                              covers={"stem:vocals": {"vocals"}, "stem:other": {"keys"}})
    assert all(n.confidence == 1.0 for n in out)


def test_cleanup_merges_fragments_and_drops_overtones():
    notes = [Note(0.0, 0.5, 60, "voice", confidence=1.0), Note(0.51, 1.0, 60, "voice", confidence=1.0),
             Note(0.0, 1.0, 48, "acoustic_piano", confidence=1.0), Note(0.01, 1.0, 60, "acoustic_piano", confidence=0.5),
             Note(2.0, 2.02, 70, "voice", confidence=0.5)]
    out = postprocess.cleanup(notes, merge=True)
    voice = [n for n in out if n.instrument == "voice"]
    assert len(voice) == 1 and voice[0].end == 1.0              # joined, and the 20 ms note is gone
    assert [n.pitch for n in out if n.instrument == "acoustic_piano"] == [48]


def test_lead_line_takes_the_top_voice():
    chord = [Note(0, 1, 60, "voice"), Note(0, 1, 64, "voice"), Note(0, 1, 67, "voice"), Note(1, 2, 69, "voice")]
    lead, backing = postprocess.lead_line(chord)
    assert [n.pitch for n in lead] == [67, 69] and sorted(n.pitch for n in backing) == [60, 64]


def test_midi_round_trip_keeps_times(tmp_path):
    notes = song()
    for n in notes:
        n.velocity = 80
    beats = [0.2 + 0.52 * k for k in range(20)]                  # a tempo map, starting late
    path = midi_out.write(notes, tmp_path / "x.mid", beats=beats, split_vocals=False)
    back = midi_out.read(path)
    assert len(back) == len(notes)
    for a, b in zip(sorted(notes, key=lambda n: (n.start, n.pitch)), back):
        assert abs(a.start - b.start) < 0.003 and a.pitch == b.pitch
    assert {n.instrument for n in back} == {"voice", "electric_bass", "drums"}


def test_midi_splits_lead_and_backing_vocals(tmp_path):
    import pretty_midi
    chord = [Note(0, 1, 60, "voice"), Note(0, 1, 67, "voice")]
    pm = pretty_midi.PrettyMIDI(str(midi_out.write(chord, tmp_path / "v.mid")))
    names = {i.name: [n.pitch for n in i.notes] for i in pm.instruments}
    assert names == {"Lead vocal": [67], "Backing vocals": [60]}


def test_quantize_snaps_to_sixteenths():
    beats = [0.5 * k for k in range(16)]
    out = engine.quantize([Note(0.51, 0.74, 60, "voice")], beats, grid=4)
    assert out[0].start == pytest.approx(0.5) and out[0].end == pytest.approx(0.75)


def test_present_instruments_ignores_strays():
    notes = [Note(k, k + 1, 60, "voice") for k in range(40)] + [Note(0, 1, 40, "tuba")]
    assert engine.present_instruments(notes) == ["voice"]


def test_program_groups():
    assert group_for_program(33) == "electric_bass" and group_for_program(0, True) == "drums"
    assert group_for_program(52) == "voice" and group_for_program(120) == "other"


def test_rwc_reference_takes_off_the_melody_offset(tmp_path):
    import pretty_midi
    base = tmp_path / "01_annotations_preprocessed/MIDI_aligned"
    (base / "RWC-P").mkdir(parents=True)
    (base / "metadata_mapping_vocals.csv").write_text(
        "RWCID;MIDITrackNo;MIDITrackName;SemitoneOffset;comment\nRWC_P005;2;MELODY;12;\n")
    pm = pretty_midi.PrettyMIDI()
    mel = pretty_midi.Instrument(73, name="MELODY")
    mel.notes.append(pretty_midi.Note(100, 84, 61.0, 61.5))
    bass = pretty_midi.Instrument(33, name="BASS")
    bass.notes.append(pretty_midi.Note(100, 40, 61.0, 61.5))
    bass.notes.append(pretty_midi.Note(100, 40, 10.0, 10.5))          # outside the clip
    pm.instruments += [mel, bass]
    pm.write(str(base / "RWC-P/RWC_P005.mid"))
    ref = datasets.reference("RWC_P005", tmp_path)
    assert [(round(n.start, 3), n.pitch, n.instrument) for n in ref] == [(1.0, 40, "electric_bass"), (1.0, 72, "voice")]


def test_report_variants_from_saved_passes():
    from bench.report import variants
    rows = [[n.start, n.end, n.pitch, n.instrument] for n in song()]
    record = {"method": "muscriptor-small", "passes": {"mix": rows, "mix:conditioned": rows, "stem:vocals":
              [r for r in rows if r[3] == "voice"]}, "info": {"onset_delay_mix": 0.01}}
    v = variants(record)
    assert "fusion, confidence >= 1.00" in v and "mix + clean-up" in v
    full = {n.pitch for n in v["fusion, confidence >= 1.00"] if n.instrument == "voice"}
    assert full == {60, 61, 62, 63, 64}
    json.dumps({k: len(x) for k, x in v.items()})


def test_runaway_chunks_are_removed():
    good = [Note(0.25 * k, 0.25 * k + 0.05, 42, "drums") for k in range(40)]          # 4 per second
    stuck = [Note(5.0 + 0.004 * k, 5.01 + 0.004 * k, 44, "drums") for k in range(700)]
    melody = [Note(5.0 + 0.5 * k, 5.4 + 0.5 * k, 60, "voice") for k in range(8)]
    out = postprocess.drop_runaways(good + stuck + melody)
    assert len([n for n in out if n.is_drum and n.start < 5]) == 20       # the chunk before is kept
    assert not [n for n in out if n.is_drum and n.start >= 5]              # the stuck chunk's drums go
    assert len([n for n in out if n.instrument == "voice"]) == 8           # other instruments stay
