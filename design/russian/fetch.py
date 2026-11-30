"""Fetch the pinned Russian sources and prepare the ignored tools inputs."""
import hashlib
from urllib.request import urlopen

from build import INPUT_SHA, build
from ngrams import DATA, aggregate

URLS = {
    "opencorpora.whl": "https://files.pythonhosted.org/packages/3a/79/bea0021eeb7eeefde22ef9e96badf174068a2dd20264b9a378f2be1cdd9e/pymorphy2_dicts_ru-2.4.417127.4579844-py2.py3-none-any.whl",
    "dawg.whl": "https://files.pythonhosted.org/packages/6a/84/ff1ce2071d4c650ec85745766c0047ccc3b5036f1d03559fd46bb38b5eeb/DAWG_Python-0.7.2-py2.py3-none-any.whl",
    "ldnoobw-ru": "https://raw.githubusercontent.com/LDNOOBW/List-of-Dirty-Naughty-Obscene-and-Otherwise-Bad-Words/9a0c3d25120275e97e6974a8abb86caf3fb5fbd1/ru",
}
SURFACES_SHA = "8b8dca740edab62e537e8b727ded9547d5f3ed868cc0e7ea3ae75f4c9097458e"


def sha(contents):
    return hashlib.sha256(contents).hexdigest()


def main():
    DATA.mkdir(exist_ok=True)
    for name, url in URLS.items():
        path = DATA / name
        if not path.is_file() or sha(path.read_bytes()) != INPUT_SHA[name]:
            with urlopen(url, timeout=60) as response:
                contents = response.read()
            if sha(contents) != INPUT_SHA[name]:
                raise ValueError(f"Wrong SHA-256 for {name}")
            part = path.with_name(name + ".part")
            part.write_bytes(contents)
            part.replace(path)
    cache = DATA / "surface-counts.tsv.gz"
    paths = [cache]
    if not cache.is_file() or sha(cache.read_bytes()) != SURFACES_SHA:
        for part in (0, 1):
            aggregate(part)
        paths = [DATA / f"counts-{part}.tsv.gz" for part in (0, 1)]
    build(paths)


if __name__ == "__main__":
    main()
