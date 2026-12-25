"""Build MangaBinder for Windows: desktop/bin/MangaBinder-Desktop.exe (needs Go).

    python desktop/build.py

The version comes from src/mangabinder/__init__.py. Accounts need a Firebase project, given by
MANGABINDER_FIREBASE_API_KEY and MANGABINDER_FIREBASE_PROJECT_ID or by firebase.properties next to
the README; without one the app is built without account features.
"""
import json
import os
import re
import subprocess
from pathlib import Path

DESKTOP = Path(__file__).resolve().parent
ROOT = DESKTOP.parent
EXE = DESKTOP / "bin" / "MangaBinder-Desktop.exe"


def firebase():
    file = ROOT / "firebase.properties"
    saved = dict(line.split("=", 1) for line in file.read_text("utf-8").splitlines() if "=" in line) if file.exists() else {}
    return (os.environ.get("MANGABINDER_FIREBASE_API_KEY", saved.get("apiKey", "")).strip(),
            os.environ.get("MANGABINDER_FIREBASE_PROJECT_ID", saved.get("projectId", "")).strip())


def main():
    version = re.search(r'__version__ = "([^"]+)"', (ROOT / "src/mangabinder/__init__.py").read_text("utf-8")).group(1)
    key, project = firebase()

    # Icon, manifest and version details of the exe
    res = json.loads((DESKTOP / "winres/winres.json").read_text("utf-8"))
    quad = f"{version}.0"
    res["RT_MANIFEST"]["#1"]["0409"]["identity"]["version"] = quad
    info = res["RT_VERSION"]["#1"]["0000"]
    info["fixed"] = {"file_version": quad, "product_version": quad}
    info["info"]["0409"].update(FileVersion=version, ProductVersion=version)
    generated = DESKTOP / "winres/winres.gen.json"
    generated.write_text(json.dumps(res, indent=2), "utf-8")
    subprocess.run(["go", "run", "github.com/tc-hib/go-winres@v0.3.3", "make", "--in", str(generated), "--arch", "amd64"], cwd=DESKTOP, check=True)

    flags = f"-s -w -H windowsgui -X main.version={version} -X main.firebaseKey={key} -X main.firebaseProject={project}"
    subprocess.run(["go", "build", "-trimpath", "-ldflags", flags, "-o", str(EXE), "."], cwd=DESKTOP, check=True,
                   env={**os.environ, "CGO_ENABLED": "0", "GOOS": "windows", "GOARCH": "amd64"})
    print(f"{EXE} ({EXE.stat().st_size / 1048576:.1f} MB), version {version}, accounts {'on' if key and project else 'off'}")


if __name__ == "__main__":
    main()
