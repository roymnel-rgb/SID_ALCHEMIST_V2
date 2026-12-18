"""Notes and instrument families shared by the engine, the MIDI writer and the benchmark."""
from __future__ import annotations

from dataclasses import dataclass, field, replace

DRUMS = "drums"

# MuScriptor's instrument groups (MT3_FULL_PLUS) with the General MIDI program written for each
# and the track name shown in SID Alchemist. The order is the order of tracks in the MIDI file.
GROUPS: dict[str, tuple[int, str]] = {
    "voice": (53, "Vocals"),
    "electric_bass": (33, "Bass"),
    "acoustic_bass": (32, "Acoustic bass"),
    "contrabass": (43, "Contrabass"),
    "acoustic_piano": (0, "Piano"),
    "electric_piano": (4, "Electric piano"),
    "organ": (16, "Organ"),
    "chromatic_percussion": (11, "Mallets"),
    "acoustic_guitar": (24, "Acoustic guitar"),
    "clean_electric_guitar": (27, "Clean guitar"),
    "distorted_electric_guitar": (30, "Distorted guitar"),
    "violin": (40, "Violin"),
    "viola": (41, "Viola"),
    "cello": (42, "Cello"),
    "orchestral_harp": (46, "Harp"),
    "timpani": (47, "Timpani"),
    "string_ensemble": (48, "Strings"),
    "synth_strings": (50, "Synth strings"),
    "orchestra_hit": (55, "Orchestra hit"),
    "trumpet": (56, "Trumpet"),
    "trombone": (57, "Trombone"),
    "tuba": (58, "Tuba"),
    "french_horn": (60, "French horn"),
    "brass_section": (61, "Brass"),
    "soprano_and_alto_sax": (65, "Alto sax"),
    "tenor_sax": (66, "Tenor sax"),
    "baritone_sax": (67, "Baritone sax"),
    "oboe": (68, "Oboe"),
    "english_horn": (69, "English horn"),
    "bassoon": (70, "Bassoon"),
    "clarinet": (71, "Clarinet"),
    "flutes": (73, "Flute"),
    "synth_lead": (80, "Synth lead"),
    "synth_pad": (88, "Synth pad"),
    "other": (81, "Other"),
    DRUMS: (0, "Drums"),
}

# Coarse families for reports and for checking which instruments a stem may contain.
FAMILY: dict[str, str] = {
    "voice": "vocals",
    "electric_bass": "bass", "acoustic_bass": "bass", "contrabass": "bass",
    "acoustic_piano": "keys", "electric_piano": "keys", "organ": "keys", "chromatic_percussion": "keys",
    "acoustic_guitar": "guitar", "clean_electric_guitar": "guitar", "distorted_electric_guitar": "guitar",
    "violin": "strings", "viola": "strings", "cello": "strings", "orchestral_harp": "strings",
    "string_ensemble": "strings", "synth_strings": "strings",
    "trumpet": "brass_winds", "trombone": "brass_winds", "tuba": "brass_winds", "french_horn": "brass_winds",
    "brass_section": "brass_winds", "soprano_and_alto_sax": "brass_winds", "tenor_sax": "brass_winds",
    "baritone_sax": "brass_winds", "oboe": "brass_winds", "english_horn": "brass_winds",
    "bassoon": "brass_winds", "clarinet": "brass_winds", "flutes": "brass_winds",
    "synth_lead": "synth", "synth_pad": "synth", "orchestra_hit": "synth", "timpani": "other", "other": "other",
    DRUMS: "drums",
}

# General MIDI program -> instrument group, following MT3_FULL_PLUS (the taxonomy MuScriptor and
# YourMT3+ predict). Used to read reference MIDI files and other transcribers' output.
_PROGRAM_GROUPS = [
    ("acoustic_piano", [0, 1, 3, 6, 7]), ("electric_piano", [2, 4, 5]),
    ("chromatic_percussion", range(8, 16)), ("organ", range(16, 24)), ("acoustic_guitar", [24, 25]),
    ("clean_electric_guitar", [26, 27, 28]), ("distorted_electric_guitar", [29, 30, 31]),
    ("acoustic_bass", [32, 35]), ("electric_bass", [33, 34, 36, 37, 38, 39]), ("violin", [40]),
    ("viola", [41]), ("cello", [42]), ("contrabass", [43]), ("orchestral_harp", [46]), ("timpani", [47]),
    ("string_ensemble", [48, 49, 44, 45]), ("synth_strings", [50, 51]), ("voice", [52, 53, 54]),
    ("orchestra_hit", [55]), ("trumpet", [56, 59]), ("trombone", [57]), ("tuba", [58]),
    ("french_horn", [60]), ("brass_section", [61, 62, 63]), ("soprano_and_alto_sax", [64, 65]),
    ("tenor_sax", [66]), ("baritone_sax", [67]), ("oboe", [68]), ("english_horn", [69]),
    ("bassoon", [70]), ("clarinet", [71]), ("flutes", range(72, 80)), ("synth_lead", range(80, 88)),
    ("synth_pad", range(88, 96)), ("voice", [100, 101]),
]
PROGRAM_TO_GROUP: dict[int, str] = {}
for _name, _programs in _PROGRAM_GROUPS:
    for _p in _programs:
        PROGRAM_TO_GROUP.setdefault(_p, _name)


def group_for_program(program: int, is_drum: bool = False) -> str:
    if is_drum:
        return DRUMS
    return PROGRAM_TO_GROUP.get(program, "other")


# General MIDI drum notes reduced to the classes drum transcription is judged on.
DRUM_CLASS: dict[int, int] = {}
for _cls, _notes in enumerate([
        [35, 36],                              # kick
        [37, 38, 39, 40],                      # snare, rim, clap
        [42, 44, 22],                          # closed and pedal hi-hat
        [46, 26],                              # open hi-hat
        [41, 43, 45, 47, 48, 50, 58],          # toms
        [49, 52, 55, 57],                      # crash, china, splash
        [51, 53, 59],                          # ride
]):
    for _n in _notes:
        DRUM_CLASS[_n] = _cls
OTHER_DRUM = 7


def drum_class(pitch: int) -> int:
    return DRUM_CLASS.get(pitch, OTHER_DRUM)


@dataclass
class Note:
    start: float
    end: float
    pitch: int
    instrument: str = "acoustic_piano"
    velocity: int = 90
    confidence: float = 1.0
    sources: set[str] = field(default_factory=set)

    @property
    def is_drum(self) -> bool:
        return self.instrument == DRUMS

    @property
    def duration(self) -> float:
        return self.end - self.start

    def shifted(self, seconds: float) -> "Note":
        return replace(self, start=self.start + seconds, end=self.end + seconds, sources=set(self.sources))


def sort_notes(notes: list[Note]) -> list[Note]:
    return sorted(notes, key=lambda n: (n.start, n.instrument, n.pitch))
