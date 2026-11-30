"""Read Android release metadata and extract a section of the shared changelog."""

import argparse
import re
from pathlib import Path

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--tag")
parser.add_argument("--notes", type=Path)
args = parser.parse_args()

gradle = (root / "app/build.gradle.kts").read_text(encoding="utf-8")
version = re.search(r'^\s*versionName\s*=\s*"(\d+\.\d+\.\d+)"\s*$', gradle, re.MULTILINE)
code = re.search(r"^\s*versionCode\s*=\s*([1-9]\d*)\s*$", gradle, re.MULTILINE)
if not version or not code:
    parser.error("Expected an Android version name X.Y.Z and a positive version code")
name = version[1]
if args.tag is not None and args.tag != f"v{name}":
    parser.error(f"Tag {args.tag} does not match v{name}")

changelog = (root / "changelog.md").read_text(encoding="utf-8")
sections = re.split(r"^##\s+", changelog, flags=re.MULTILINE)
matches = []
for section in sections[1:]:
    heading, _, body = section.partition("\n")
    if heading.strip() == name:
        matches.append(body.strip())
if len(matches) != 1 or not matches[0]:
    parser.error(f"Expected exactly one non-empty changelog section for {name}")
if args.notes is not None:
    args.notes.write_text(matches[0] + "\n", encoding="utf-8")
print(f"version={name}")
print(f"version_code={code[1]}")
