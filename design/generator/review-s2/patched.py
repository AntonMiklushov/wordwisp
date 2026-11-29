"""Load S1's final-proto/gen.py with text patches, registered as module `gen`
so that oracle.py and bloom.py use the patched code. S1's files are read only.
Patches are (old, new) string pairs; each must match exactly once."""
import os, sys, types
FP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "final-proto")
sys.path.insert(0, FP)


def load(patches=(), name="gen"):
    path = os.path.join(FP, name + ".py")
    src = open(path).read()
    for old, new in patches:
        assert src.count(old) == 1, ("patch does not match once", old)
        src = src.replace(old, new)
    m = types.ModuleType(name)
    m.__file__ = path
    sys.modules[name] = m
    exec(compile(src, path, "exec"), m.__dict__)
    return m


# Size-aware pick: rank gated candidates by score + LAMBDA * neff. The pick
# consumes no RNG, so the search path and the certified lists do not change.
def pick(lam):
    return [("sc2 = score(mm)", f"sc2 = score(mm) + {lam} * mm['neff']")]


# 3-letter answers need SCOWL <= 35 in every tier (binds Hard, Expert).
GLUE35 = [('return self.rank[w] <= (rank_cap or t["rank"]) and self.scowl[w] <= t["scowl"]',
           'return self.rank[w] <= (rank_cap or t["rank"]) and self.scowl[w] <= (min(35, t["scowl"]) if len(w) == 3 else t["scowl"])')]


# Fixed orientation (Bloom: frozen cells cannot be transposed): rows <= BOX_H, cols <= BOX_W.
ORIENT = [("if max(h, wd) > BOX_W or min(h, wd) > BOX_H:", "if h > BOX_H or wd > BOX_W:")]


def spec(s):
    """'none' | parts joined by '+': 'pick:LAMBDA', 'glue35'."""
    out = []
    for part in s.split("+"):
        if part.startswith("pick:"):
            out += pick(float(part[5:]))
        elif part == "glue35":
            out += GLUE35
        elif part == "orient":
            out += ORIENT
        elif part.startswith("dissolve7"):
            out += []
    return out
