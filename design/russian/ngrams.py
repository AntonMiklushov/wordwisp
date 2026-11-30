"""Stream the pinned Russian 1-grams and aggregate untagged surface counts."""
import gzip
import hashlib
from pathlib import Path
import re
import sys
from urllib.request import urlopen

DATA = Path(__file__).resolve().parent / "data"
BASE = "https://storage.googleapis.com/books/ngrams/books/20200217/rus"
SHARDS = (
    (840316801, "984c77b7cc0c420ef6e61c5173a90871",
     "2cf713c61444ec1a26b7aa6998bcb03832dd41e32014ce8f23ab9fe1144b8349"),
    (1441632930, "a0553d1679d7c4c351626da555bf5ed5",
     "966d2f3379d1c72ba5355046b1462cba0a697d5de79721e7e83ce872a6591573"),
)
YEARS = re.compile(rb"\t(?:19[5-9][0-9]|20[01][0-9]),(\d+),")
RUSSIAN = re.compile(r"[а-яё]+", re.IGNORECASE)


def normalize(word):
    return word.lower().replace("ё", "е")


def fold_counts(lines):
    counts = {}
    for line in lines:
        token, sep, yearly = line.partition(b"\t")
        if not sep:
            raise ValueError("Expected a token and its year-count triples")
        word = token.decode("utf-8")
        if RUSSIAN.fullmatch(word):
            count = sum(map(int, YEARS.findall(b"\t" + yearly)))
            if count:
                word = normalize(word)
                counts[word] = counts.get(word, 0) + count
    return counts


class HashedStream:
    def __init__(self, stream):
        self.stream = stream
        self.size = 0
        self.md5 = hashlib.md5()
        self.sha = hashlib.sha256()

    def read(self, size):
        block = self.stream.read(size)
        self.size += len(block)
        self.md5.update(block)
        self.sha.update(block)
        return block


def aggregate(part):
    DATA.mkdir(exist_ok=True)
    url = f"{BASE}/1-{part:05d}-of-00002.gz"
    with urlopen(url, timeout=60) as response:
        raw = HashedStream(response)
        with gzip.GzipFile(fileobj=raw) as gz:
            counts = fold_counts(gz)
    identity = raw.size, raw.md5.hexdigest(), raw.sha.hexdigest()
    if identity != SHARDS[part]:
        raise ValueError(f"Unexpected corpus size or hashes: {identity}")
    with (DATA / f"counts-{part}.tsv.gz").open("wb") as out:
        with gzip.GzipFile(fileobj=out, filename="", mode="wb", mtime=0, compresslevel=4) as compressed:
            for word, count in sorted(counts.items()):
                compressed.write(f"{word}\t{count}\n".encode())
    print(f"{url} {raw.size} bytes SHA-256 {raw.sha.hexdigest()} {len(counts)} surfaces", flush=True)


if __name__ == "__main__":
    assert fold_counts([
        "Ёж\t1949,999,1\t1950,11,2\t2019,2,1\t2020,999,1\n".encode(),
        "еж\t2010,7,1\n".encode(), "ёж_NOUN\t2010,999,1\n".encode(),
    ]) == {"еж": 20}
    aggregate(int(sys.argv[1]))
