"""What this computer can run, and where each model should go."""
from __future__ import annotations

import os
import platform
from dataclasses import dataclass


@dataclass
class Hardware:
    cpu: str
    threads: int
    ram_gb: float
    gpu: str | None = None
    vram_gb: float = 0.0
    vram_free_gb: float = 0.0
    capability: str = ""
    torch: str = ""
    cuda_note: str = ""


def _cpu_name() -> str:
    try:
        with open("/proc/cpuinfo") as f:
            for line in f:
                if line.startswith("model name"):
                    return line.split(":", 1)[1].strip()
    except OSError:
        pass
    return platform.processor() or "unknown processor"


def _ram_gb() -> float:
    try:
        with open("/proc/meminfo") as f:
            for line in f:
                if line.startswith("MemTotal"):
                    return int(line.split()[1]) / 2**20
    except OSError:
        pass
    return 0.0


def detect() -> Hardware:
    hw = Hardware(_cpu_name(), os.cpu_count() or 1, round(_ram_gb(), 1))
    try:
        import torch
        hw.torch = torch.__version__
        if torch.cuda.is_available():
            props = torch.cuda.get_device_properties(0)
            free, total = torch.cuda.mem_get_info(0)
            hw.gpu = props.name
            hw.vram_gb = round(total / 2**30, 2)
            hw.vram_free_gb = round(free / 2**30, 2)
            hw.capability = f"{props.major}.{props.minor}"
        elif torch.version.cuda is None:
            hw.cuda_note = "PyTorch was installed without CUDA support"
        else:
            hw.cuda_note = "no CUDA graphics card is available to PyTorch (driver missing or not loaded?)"
    except ImportError:
        hw.cuda_note = "PyTorch is not installed"
    return hw


def device_for(hw: Hardware, gpu_gb: float, requested: str = "auto") -> str:
    """'cuda' when the card has room for a model needing `gpu_gb`, else 'cpu'."""
    if requested != "auto":
        return requested
    if hw.gpu and hw.vram_free_gb >= gpu_gb:
        return "cuda"
    return "cpu"


def describe(hw: Hardware) -> list[str]:
    lines = [f"Processor: {hw.cpu} ({hw.threads} threads)", f"Memory: {hw.ram_gb:.1f} GB"]
    if hw.gpu:
        lines.append(f"Graphics: {hw.gpu}, {hw.vram_gb:.1f} GB ({hw.vram_free_gb:.1f} GB free), "
                     f"CUDA compute {hw.capability}")
    else:
        lines.append(f"Graphics: not used ({hw.cuda_note})")
    if hw.torch:
        lines.append(f"PyTorch: {hw.torch}")
    return lines
