#!/usr/bin/env python3
"""Compile and package only the independent TownyPolitics plugin."""
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parent
PLUGIN_ROOT = ROOT / "tmp" / "towny-politics"
SOURCE_ROOT = PLUGIN_ROOT / "src" / "main" / "java"
RESOURCE_ROOT = PLUGIN_ROOT / "src" / "main" / "resources"
LIB_ROOT = ROOT / "tmp" / "minecraft-build-v2" / "lib"
BIN_ROOT = PLUGIN_ROOT / "bin"
VERSION = "1.0.0"
JAR_NAME = f"TownyPolitics-{VERSION}.jar"
BUNDLE_NAME = f"TownyPolitics-v{VERSION}-bundle.zip"

javac = shutil.which("javac")
if not javac:
    raise SystemExit("TownyPolitics build aborted: javac is required; refusing to create a source-only JAR")
for name in ("Towny.jar", "paper-api.jar"):
    if not (LIB_ROOT / name).is_file():
        raise SystemExit(f"TownyPolitics build aborted: missing {name} in {LIB_ROOT}")

shutil.rmtree(BIN_ROOT, ignore_errors=True)
BIN_ROOT.mkdir(parents=True, exist_ok=True)
java_files = sorted(SOURCE_ROOT.rglob("*.java"))
if not java_files:
    raise SystemExit("TownyPolitics build aborted: no Java sources found")
subprocess.run([
    javac, "-encoding", "UTF-8", "-source", "17", "-target", "17",
    "-cp", str(LIB_ROOT / "*"), "-d", str(BIN_ROOT), *map(str, java_files)
], check=True, cwd=ROOT)

for resource in RESOURCE_ROOT.iterdir():
    if resource.is_file():
        shutil.copy2(resource, BIN_ROOT / resource.name)

jar_path = ROOT / "dist" / JAR_NAME
public_jar = ROOT / "public" / JAR_NAME
jar_path.parent.mkdir(parents=True, exist_ok=True)
public_jar.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(jar_path, "w", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nCreated-By: TownyPolitics Build\r\n\r\n")
    for file in sorted(BIN_ROOT.rglob("*")):
        if file.is_file():
            jar.write(file, file.relative_to(BIN_ROOT).as_posix())
shutil.copy2(jar_path, public_jar)

bundle_path = ROOT / "public" / BUNDLE_NAME
with zipfile.ZipFile(bundle_path, "w", zipfile.ZIP_DEFLATED) as bundle:
    bundle.write(jar_path, JAR_NAME)
    bundle.write(RESOURCE_ROOT / "config.yml", "config.yml")
    bundle.write(PLUGIN_ROOT / "README.md", "README.md")
print(f"Built {public_jar.relative_to(ROOT)} and {bundle_path.relative_to(ROOT)}")
