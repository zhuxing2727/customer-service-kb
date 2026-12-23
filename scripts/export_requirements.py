"""Export exact package versions and distribution hashes from uv.lock."""
from pathlib import Path
import tomllib
root = Path(__file__).resolve().parents[1]
lock = tomllib.loads((root / "apps/ai-service/uv.lock").read_text(encoding="utf-8"))
lines = ["# Pinned transitive dependencies exported from uv.lock. Regenerate with scripts/export_requirements.py."]
for package in lock["package"]:
    if package["name"] == "cskb-ai":
        continue
    hashes = {a["hash"] for a in package.get("wheels", [])}
    if "sdist" in package:
        hashes.add(package["sdist"]["hash"])
    lines.append(package["name"] + "==" + package["version"] + " " + " ".join("--hash=" + h for h in sorted(hashes)))
(root / "apps/ai-service/requirements.lock").write_text("\n".join(lines) + "\n", encoding="utf-8")
