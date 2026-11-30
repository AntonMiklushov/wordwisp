"""Measure deflated bonus assets and exact membership in a front-coded list."""
from bisect import bisect_right
import hashlib
import json
from statistics import median
from struct import pack, Struct
import zlib

from measure import DATA, HERE, gen

BLOCK = 32
HIDDEN = 128
ALPHABET = {ord("а") + i: i for i in range(32)}
HEADER = Struct("<II")


def deflater():
    return zlib.compressobj(level=9, wbits=-15)


class Asset:
    def __init__(self):
        self.rows = self.hidden = self.plain_bytes = self.plain_deflated_bytes = 0
        self.plain = deflater()
        self.body = bytearray()
        self.offsets = []
        self.previous = b""
        self.digest = hashlib.sha256()

    def add(self, word, plain, hidden):
        self.plain_bytes += len(plain)
        self.plain_deflated_bytes += len(self.plain.compress(plain))
        if self.rows % BLOCK == 0:
            self.offsets.append(len(self.body))
            self.previous = b""
        prefix = 0
        for a, b in zip(self.previous, word):
            if a != b:
                break
            prefix += 1
        self.body.extend((prefix, (len(word) - prefix) | hidden))
        self.body.extend(word[prefix:])
        self.previous = word
        self.rows += 1
        self.hidden += bool(hidden)
        self.digest.update(bytes([len(word) | hidden]) + word)

    def measure(self):
        raw = HEADER.pack(self.rows, BLOCK) + pack(f"<{len(self.offsets)}I", *self.offsets) + self.body
        compressed = deflater()
        size = len(compressed.compress(raw)) + len(compressed.flush())
        self.plain_deflated_bytes += len(self.plain.flush())
        decoded = FrontCoded(raw)
        digest = hashlib.sha256()
        hits, misses = [], []
        missing_words = set()
        stride = max(1, (self.rows + 4095) // 4096)
        for i, (word, flag) in enumerate(decoded.entries()):
            digest.update(bytes([len(word) | flag]) + word)
            if i % stride == 0:
                found, scanned = decoded.lookup(word)
                assert found == flag
                hits.append(scanned)
                for delta in range(1, 32):
                    miss = word[:-1] + bytes([(word[-1] + delta) % 32])
                    found, scanned = decoded.lookup(miss)
                    if found is None:
                        misses.append(scanned)
                        missing_words.add(miss)
                        break
        assert digest.digest() == self.digest.digest()
        assert all(word not in missing_words for word, _ in decoded.entries())
        return dict(
            forms=self.rows, hidden=self.hidden,
            plain_bytes=self.plain_bytes, plain_deflated_bytes=self.plain_deflated_bytes,
            front_bytes=len(raw), front_deflated_bytes=size,
            block_size=BLOCK, blocks=len(self.offsets), max_restart_comparisons=len(self.offsets).bit_length(),
            hit_scan=scan_summary(hits), miss_scan=scan_summary(misses),
        )


class FrontCoded:
    def __init__(self, raw):
        self.rows, self.block_size = HEADER.unpack_from(raw)
        blocks = (self.rows + self.block_size - 1) // self.block_size
        self.offsets = Struct(f"<{blocks}I").unpack_from(raw, HEADER.size)
        self.body = memoryview(raw)[HEADER.size + 4 * blocks:]
        self.restarts = [self.record(offset, b"")[0] for offset in self.offsets]

    def record(self, offset, previous):
        prefix, suffix = self.body[offset:offset + 2]
        end = offset + 2 + (suffix & 127)
        assert prefix <= len(previous) and end <= len(self.body)
        word = previous[:prefix] + bytes(self.body[offset + 2:end])
        return word, suffix & HIDDEN, end

    def entries(self):
        prev = b""
        offset = 0
        for _ in range(self.rows):
            word, flag, offset = self.record(offset, prev)
            assert word > prev
            yield word, flag
            prev = word
        assert offset == len(self.body)

    def lookup(self, query):
        block = bisect_right(self.restarts, query) - 1
        if block < 0:
            return None, 0
        offset = self.offsets[block]
        word = b""
        limit = min(self.block_size, self.rows - block * self.block_size)
        for scanned in range(1, limit + 1):
            word, flag, offset = self.record(offset, word)
            if word >= query:
                return (flag if word == query else None), scanned
        return None, limit


def scan_summary(counts):
    values = sorted(counts)
    assert values and values[-1] <= BLOCK
    return dict(queries=len(values), median=median(values), p95=values[len(values) * 95 // 100], max=values[-1])


def main():
    cap = max(t["wheel"][1] for t in gen.TIERS.values())
    wheels = {gen.key(root) for tier in gen.TIERS for root in gen.viable(tier)}
    subkeys = {key for wheel in wheels for key in gen.sub_keys(wheel, 3)}
    all_forms, bounded, certified = Asset(), Asset(), Asset()
    previous = ""
    with (DATA / "bonus.tsv").open(encoding="utf-8") as source:
        for line in source:
            word, _, flag = line.split()
            key = word.translate(ALPHABET).encode("ascii")
            assert previous < word and 0 < len(key) < 128 and max(key) < 32 and flag in {"B", "H"}
            previous = word
            plain = f"{word}\t{flag}\n".encode("utf-8")
            hidden = HIDDEN if flag == "H" else 0
            all_forms.add(key, plain, hidden)
            if 3 <= len(word) <= cap:
                bounded.add(key, plain, hidden)
                if gen.key(word) in subkeys:
                    certified.add(key, plain, hidden)

    projection = hashlib.sha256()
    with (DATA / "lexicon.tsv").open(encoding="utf-8") as source:
        for word, _, _, _, flags in map(str.split, source):
            key = word.translate(ALPHABET).encode("ascii")
            assert "B" in flags or "H" in flags
            projection.update(bytes([len(key) | (HIDDEN if "H" in flags else 0)]) + key)
    assert projection.digest() == bounded.digest.digest()
    full = all_forms.measure()
    length_only = bounded.measure()
    wheel_only = certified.measure()
    assert 0 < certified.rows < bounded.rows < all_forms.rows
    result = dict(deflate_level=9, zlib=zlib.ZLIB_RUNTIME_VERSION,
                  max_wheel=cap, distinct_certified_wheels=len(wheels), spellable_subkeys=len(subkeys),
                  all_forms=full, length_3_to_max=length_only, certified_wheels=wheel_only)
    (HERE / "bonus-assets.json").write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
