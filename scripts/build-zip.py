#!/usr/bin/env python3
"""arrows M08 Smoothness Tuner の KernelSU モジュール ZIP と SHA256SUMS.txt を生成する。"""

from hashlib import sha256
from pathlib import Path
import zipfile

UPDATE_BINARY = """#!/sbin/sh
umask 022
ui_print() { echo "$1"; }
OUTFD=$2
ZIPFILE=$3
ui_print "- Installing arrows M08 Smoothness Tuner"
"""

UPDATER_SCRIPT = "#MAGISK\n"


def read_prop(prop_path: Path, key: str) -> str:
    """module.prop から指定キーの値を取得する。"""
    for line in prop_path.read_text(encoding="utf-8").splitlines():
        if line.startswith(f"{key}="):
            return line.split("=", 1)[1].strip()
    raise SystemExit(f"missing {key} in {prop_path}")


def main() -> None:
    root = Path(__file__).resolve().parents[1]
    mod_dir = root / "module"
    dist_dir = root / "dist"
    dist_dir.mkdir(exist_ok=True)

    version = read_prop(mod_dir / "module.prop", "version")
    zip_name = f"arrows-m08-smoothness-tuner-{version}.zip"
    zip_path = dist_dir / zip_name

    # 決定論的なタイムスタンプで ZIP を生成する
    fixed_time = (2026, 12, 6, 0, 0, 0)

    def add_bytes(zf: zipfile.ZipFile, arcname: str, data: bytes, mode: int = 0o644) -> None:
        info = zipfile.ZipInfo(arcname, date_time=fixed_time)
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = (mode & 0xFFFF) << 16
        zf.writestr(info, data)

    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        add_bytes(zf, "META-INF/com/google/android/update-binary", UPDATE_BINARY.encode("utf-8"), 0o755)
        add_bytes(zf, "META-INF/com/google/android/updater-script", UPDATER_SCRIPT.encode("utf-8"), 0o644)
        for path in sorted(mod_dir.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(mod_dir).as_posix()
            mode = 0o755 if path.suffix == ".sh" else 0o644
            add_bytes(zf, rel, path.read_bytes(), mode)

    digest = sha256(zip_path.read_bytes()).hexdigest()
    checksum_path = dist_dir / "SHA256SUMS.txt"
    checksum_path.write_text(f"{digest}  {zip_name}\n", encoding="utf-8")
    print(f"ZIP: {zip_path} {digest}")


if __name__ == "__main__":
    main()
