"""Create a source-only GitHub archive, including required dotfiles."""
import argparse
from datetime import datetime
from pathlib import Path
import zipfile


def main():
    root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    output = args.output or root.parent / ("customer-service-kb-" + datetime.now().strftime("%Y%m%d-%H%M%S") + ".zip")
    excluded = {".git", ".venv", "node_modules", "target", "dist", "__pycache__", ".pytest_cache", ".idea", ".vscode", ".bootstrap"}
    count = 0
    with zipfile.ZipFile(output, "x", compression=zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(root.rglob("*")):
            relative = path.relative_to(root)
            if not path.is_file() or path.is_symlink() or excluded.intersection(relative.parts):
                continue
            if path.name != ".env.example" and (path.name == ".env" or path.name.startswith(".env.")):
                continue
            if path.suffix.lower() in {".iml", ".log", ".zip", ".pyc"} or path.name in {".DS_Store", "Thumbs.db"}:
                continue
            archive.write(path, "customer-service-kb/" + relative.as_posix())
            count += 1
    print(f"Created {output.resolve()} ({count} files, {output.stat().st_size:,} bytes)")


if __name__ == "__main__":
    main()
