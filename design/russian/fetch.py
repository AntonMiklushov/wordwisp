"""Fetch the pinned Russian sources and prepare the ignored tools inputs."""
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
from urllib.request import urlopen

from build import INPUT_SHA, build
from ngrams import DATA, aggregate
from quality import NOUNS_SHA, NOUNS_URL, SUBTITLES_SHA, SUBTITLES_URL, file_sha
import yo

URLS = {
    "opencorpora.whl": "https://files.pythonhosted.org/packages/3a/79/bea0021eeb7eeefde22ef9e96badf174068a2dd20264b9a378f2be1cdd9e/pymorphy2_dicts_ru-2.4.417127.4579844-py2.py3-none-any.whl",
    "dawg.whl": "https://files.pythonhosted.org/packages/6a/84/ff1ce2071d4c650ec85745766c0047ccc3b5036f1d03559fd46bb38b5eeb/DAWG_Python-0.7.2-py2.py3-none-any.whl",
    "ldnoobw-ru": "https://raw.githubusercontent.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words/9a0c3d25120275e97e6974a8abb86caf3fb5fbd1/ru",
}
SURFACES_SHA = "8b8dca740edab62e537e8b727ded9547d5f3ed868cc0e7ea3ae75f4c9097458e"


def fetch(path, url, expected):
    if path.is_file() and file_sha(path) == expected:
        return
    with TemporaryDirectory(dir=path.parent) as tmp:
        part = Path(tmp) / path.name
        with urlopen(url, timeout=60) as response, part.open("wb") as out:
            shutil.copyfileobj(response, out)
        if file_sha(part) != expected:
            raise ValueError(f"Wrong SHA-256 for {path.name}")
        part.replace(path)


def main():
    DATA.mkdir(exist_ok=True)
    for name, url in URLS.items():
        fetch(DATA / name, url, INPUT_SHA[name])
    fetch(DATA / "subtitles-full.txt", SUBTITLES_URL, SUBTITLES_SHA)
    fetch(DATA / "openrussian-nouns.csv", NOUNS_URL, NOUNS_SHA)
    cache = DATA / "surface-counts.tsv.gz"
    paths = [cache]
    if not cache.is_file() or file_sha(cache) != SURFACES_SHA:
        for part in (0, 1):
            aggregate(part)
        paths = [DATA / f"counts-{part}.tsv.gz" for part in (0, 1)]
    build(paths)
    yo.main()


if __name__ == "__main__":
    main()
