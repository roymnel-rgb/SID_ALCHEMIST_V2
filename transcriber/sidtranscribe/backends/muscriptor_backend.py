"""MuScriptor (Kyutai x Mirelo, 2026): code MIT, weights CC BY-NC 4.0, gated on Hugging Face.

The model transcribes 5-second chunks into notes per instrument group. Passing `instruments`
both conditions the model on them and forbids every other group, which the MuScriptor paper
reports steadies the instrument choice from chunk to chunk.
"""
from __future__ import annotations

import numpy as np

from ..audio import MODEL_SR
from ..notes import DRUMS, Note

SIZES = ("small", "medium", "large")
# Graphics memory needed in float16 (weights, cache and working space).
GPU_GB = {"small": 0.8, "medium": 1.4, "large": 4.0}
# Main memory needed in float32 on the processor.
CPU_GB = {"small": 1.0, "medium": 2.0, "large": 7.0}


def move_device_attributes(model, device) -> None:
    """MuScriptor's conditioners remember the device they were built on; point them at the new one."""
    import torch
    model._device = device
    for module in model._model.modules():
        if isinstance(getattr(module, "device", None), (torch.device, str)):
            module.device = device


class MuScriptor:
    def __init__(self, size: str = "large", device: str = "cpu", weights: str | None = None):
        if size not in SIZES and weights is None:
            raise ValueError(f"MuScriptor size must be one of {SIZES}")
        import torch
        from muscriptor.transcription_model import TranscriptionModel

        self.size = size
        self.device = device
        self.weights = weights
        if device.startswith("cuda"):
            # MuScriptor loads float32 weights straight onto the device before halving them, which
            # needs twice the memory a 2 GB card has. Load and halve on the processor, then move.
            model = TranscriptionModel.load_model(weights or size, device="cpu", dtype=torch.float16)
            model._model.to(device)
            model._model.condition_provider.float()
            move_device_attributes(model, torch.device(device))
            self.model = model
        else:
            self.model = TranscriptionModel.load_model(weights or size, device=device, dtype=torch.float32)

    def to_cpu(self) -> None:
        """Fall back to the processor (after the graphics card ran out of memory)."""
        import torch
        from muscriptor.transcription_model import TranscriptionModel
        del self.model
        torch.cuda.empty_cache()
        self.device = "cpu"
        self.model = TranscriptionModel.load_model(self.weights or self.size, device="cpu", dtype=torch.float32)

    def transcribe(self, audio16k: np.ndarray, instruments: list[str] | None = None, beam: int = 1,
                   lead_in: float = 0.0, progress=None, label: str = "") -> list[Note]:
        """Notes of mono 16 kHz audio. `lead_in` seconds of silence shift the chunk grid."""
        import torch
        from muscriptor.events import NoteEndEvent, NoteStartEvent, ProgressEvent

        x = audio16k
        if lead_in > 0:
            x = np.concatenate([np.zeros(int(lead_in * MODEL_SR), np.float32), x])
        wav = torch.from_numpy(np.ascontiguousarray(x, dtype=np.float32))[None]
        open_notes: dict[int, tuple[float, int, str]] = {}
        notes: list[Note] = []
        source = label or f"muscriptor-{self.size}"
        try:
            events = list(self.model.transcribe((wav, MODEL_SR), instruments=instruments or None, beam_size=beam))
        except RuntimeError as exc:
            if not self.device.startswith("cuda"):
                raise
            import sys
            print(f"Graphics card failed ({str(exc).splitlines()[0][:120]}); continuing on the processor.",
                  file=sys.stderr, flush=True)
            self.to_cpu()
            events = list(self.model.transcribe((wav, MODEL_SR), instruments=instruments or None, beam_size=beam))
        for ev in events:
            if isinstance(ev, NoteStartEvent):
                open_notes[ev.index] = (ev.start_time, ev.pitch, ev.instrument)
            elif isinstance(ev, NoteEndEvent):
                start = open_notes.pop(ev.start_event_index, None)
                if start:
                    notes.append(_note(start, ev.end_time, source))
            elif isinstance(ev, ProgressEvent) and progress and ev.total:
                progress(ev.completed / ev.total)
        for start in open_notes.values():                       # still sounding at the end
            notes.append(_note(start, start[0] + 0.25, source))
        if lead_in > 0:
            notes = [n.shifted(-lead_in) for n in notes]
            notes = [n for n in notes if n.end > 0]
            for n in notes:
                n.start = max(0.0, n.start)
        return notes


def _note(start: tuple[float, int, str], end: float, source: str) -> Note:
    t0, pitch, instrument = start
    if instrument == DRUMS:
        end = t0 + 0.05
    elif instrument.startswith("program_"):
        instrument = "other"
    return Note(t0, max(end, t0 + 0.01), pitch, instrument, sources={source})
