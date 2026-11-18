"""Regenerate the report figure: uv run --with matplotlib plot-memory.py."""

from pathlib import Path
import re

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt

root = Path(__file__).parent
log = (root / "evidence/present.log").read_text()
data = {}
for phase, rss, heap in re.findall(
    r"SPIKE MEMORY ([\w-]+) VmRSS:\s+(\d+) kB heap-used-MiB=([\d.]+)", log
):
    # Restart runs repeat before-native; the figure describes the first start.
    data.setdefault(phase, (int(rss) / 1024, float(heap)))
phases = ["before-child", "before-native", "after-model", "after-50", "after-stop"]
labels = ["Before child", "Before native", "Model loaded", "50 inferences", "Server stopped"]
fig, ax = plt.subplots(figsize=(9, 4.5), layout="constrained")
positions = list(range(len(phases)))
rss = [data[phase][0] for phase in phases]
heap = [data[phase][1] for phase in phases]
ax.barh([i - 0.17 for i in positions], rss, height=0.30, color="#3574ad", label="Process RSS")
ax.barh([i + 0.17 for i in positions], heap, height=0.30, color="#ce7b22", label="Live Java heap (included in RSS)")
for i, (resident, live) in enumerate(zip(rss, heap)):
    ax.text(resident + 12, i - 0.17, f"{resident:,.1f}", va="center", fontsize=10)
    ax.text(live + 12, i + 0.17, f"{live:.1f}", va="center", fontsize=10)
ax.set_yticks(positions, labels)
ax.invert_yaxis()
ax.set_xlim(0, 1250)
ax.set_xlabel("Memory (MiB)")
ax.set_title("One embedded classifier: RSS grows far beyond the heap", loc="left", pad=42)
ax.spines[["top", "right", "left"]].set_visible(False)
ax.set_axisbelow(True)
ax.xaxis.grid(True, alpha=0.15)
ax.tick_params(axis="y", length=0)
ax.legend(loc="lower left", bbox_to_anchor=(0, 1.01), ncol=2, frameon=False)
fig.savefig(root / "evidence/memory.png", dpi=150)
