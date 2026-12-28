"""アプリの「ライセンス」に出す一覧(assets/licenses.json)を作る。ライブラリを変えたら、作り直す。

使い方: python tools/make_licenses.py(JAVA_HOME と cargo が要る)
"""
import glob
import json
import os
import re
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).parent.parent
MODULES = Path.home() / ".gradle/caches/modules-2/files-2.1"
APACHE, MIT = "Apache License 2.0", "MIT License"
SDK_LICENSE = "Android Software Development Kit License\n\nhttps://developer.android.com/studio/terms.html"
# 名前の始まりと、一覧に出す名前。どれも Apache License 2.0。
FAMILIES = {
    "androidx.": "AndroidX",
    "org.jetbrains": "Kotlin",
    "com.google.android.datatransport": "Google DataTransport",
    "com.google.firebase": "Firebase encoders",
    "com.google.guava": "Guava ListenableFuture",
    "javax.inject": "javax.inject",
    "org.jspecify": "JSpecify",
}

texts, items = [], []


def add(name, license_name, text):
    text = text.replace("\r\n", "\n").strip("\n")
    if text not in texts:
        texts.append(text)
    item = {"name": name, "license": license_name, "text": texts.index(text)}
    if item not in items:
        items.append(item)


def run(*command, folder=ROOT):
    return subprocess.run(command, cwd=folder, capture_output=True, encoding="utf-8", errors="replace", check=True).stdout


def crates():
    """アプリに入る Rust のライブラリ。ビルドの時だけ動くものは除く。"""
    data = json.loads(run("cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform", "aarch64-linux-android", folder=ROOT / "rust"))
    packages = {p["id"]: p for p in data["packages"]}
    nodes = {n["id"]: n for n in data["resolve"]["nodes"]}
    waiting, seen = [i for i, p in packages.items() if p["name"] == "engine-android"], set()
    while waiting:
        current = waiting.pop()
        if current in seen or any("proc-macro" in t["kind"] for t in packages[current]["targets"]):
            continue
        seen.add(current)
        waiting += [d["pkg"] for d in nodes[current]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
    return sorted((packages[i] for i in seen if packages[i]["source"]), key=lambda p: p["name"])


def modules():
    """アプリに入る Android のライブラリ。実際に使う版にそろえる。"""
    gradle = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    tree = run(gradle, "-q", ":app:dependencies", "--configuration", "releaseRuntimeClasspath")
    found = re.findall(r"--- ([\w.-]+):([\w.-]+)(?::([\w.-]+))?(?: -> ([\w.-]+))?", tree)
    return sorted({(group, name, newer or version) for group, name, version, newer in found})


def third_party(group, name, version):
    """Google のライブラリが中に含む、ほかの作者のもの。"""
    for path in glob.glob(str(MODULES / group / name / version / "*" / "*.aar")):
        with zipfile.ZipFile(path) as archive:
            if "third_party_licenses.json" not in archive.namelist():
                continue
            body = archive.read("third_party_licenses.txt")
            for part, at in json.loads(archive.read("third_party_licenses.json")).items():
                yield part, body[at["start"] : at["start"] + at["length"]].decode("utf-8", "replace")


readme = (ROOT / "README.md").read_text(encoding="utf-8").split("## License\n", 1)[1]
readme = re.sub(r"\[(\w+)]\(\w+\)", r"the full text below", readme).replace("### ", "")
add("KLEDOTRON", "GPL-3.0", readme + "\n\n" + (ROOT / "LICENSE").read_text(encoding="utf-8"))

rust = crates()
folders = {p["name"]: Path(p["manifest_path"]).parent for p in rust}
apache = (folders["serde"] / "LICENSE-APACHE").read_text(encoding="utf-8")

inside = {}
for module in modules():
    family = next((shown for start, shown in FAMILIES.items() if module[0].startswith(start)), None)
    if module[0] == "com.google.android.gms":
        add("Google Play services", "Android SDK License", SDK_LICENSE)
        for part, text in third_party(*module):
            inside[part, text] = None
    elif family:
        add(family, APACHE, apache)
    else:
        raise SystemExit(f"ライセンスを確かめる: {module}")
add("Rust standard library", APACHE, apache)
for package in rust:
    # どちらかを選べるものは、Apache License 2.0 で使う。
    if "Apache-2.0" in package["license"]:
        add(package["name"], APACHE, apache)
    elif "MIT" in package["license"]:
        add(package["name"], MIT, (folders[package["name"]] / "LICENSE-MIT").read_text(encoding="utf-8"))
    else:
        raise SystemExit(f"ライセンスを確かめる: {package['name']} {package['license']}")
for part, text in sorted(inside, key=lambda i: i[0].lower()):
    add(part, "Google Play services", text)

output = ROOT / "app/src/main/assets/licenses.json"
output.write_text(json.dumps({"items": items, "texts": texts}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8", newline="\n")
print(len(items), len(texts), output.stat().st_size)
