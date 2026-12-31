"""Comprueba los artefactos generados por uv en la etapa de pruebas de Docker."""

import tarfile
from pathlib import Path, PurePosixPath
from zipfile import ZipFile


def check():
    dist = Path("dist")
    (source,) = dist.glob("*.tar.gz")
    (wheel,) = dist.glob("*.whl")
    with tarfile.open(source) as archive, ZipFile(wheel) as package:
        files = {path.partition("/")[2] for path in archive.getnames()}
        installed = set(package.namelist())
        license_text = Path("LICENSE").read_bytes()
        (source_license,) = [p for p in archive.getnames() if p.partition("/")[2] == "LICENSE"]
        (wheel_license,) = [p for p in installed if p.endswith(".dist-info/licenses/LICENSE")]
        assert (
            archive.extractfile(source_license).read()
            == package.read(wheel_license)
            == license_text
        )
    assert not any(PurePosixPath(path).name.startswith(".env") for path in files | installed)
    assert {"alembic.ini", "migrations/env.py", "migrations/script.py.mako", "uv.lock"} <= files
    assert {path.as_posix() for path in Path("migrations/versions").glob("*.py")} <= files
    modules = {path.relative_to("src").as_posix() for path in Path("src").rglob("*.py")}
    assert "urban_context_service/main.py" in modules
    assert modules <= installed
    assert {"src/" + path for path in modules} <= files


if __name__ == "__main__":
    check()
