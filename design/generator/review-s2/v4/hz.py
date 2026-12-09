"""S2 v4 hazard probe: drop-in sorted/min/max that behave exactly like the
builtins (keys computed once, in list order, stable) and record, per call
site: float operands of sum() (Python 3.12+ compensates float sums;
Kotlin would not); key ties between distinct elements (order then rests on stability or
on min/max returning the first), float zeros of both signs in keys at one
site, and NaN. Output: dump() to a JSON file named by HZ_OUT at exit."""
import atexit, builtins, collections, json, math, os, sys
_s, _mn, _mx, _sum = builtins.sorted, builtins.min, builtins.max, builtins.sum
ST = collections.defaultdict(collections.Counter)


def _site():
    f = sys._getframe(2)
    return f"{os.path.basename(f.f_code.co_filename)}:{f.f_lineno}"


def _floats(k, out):
    if isinstance(k, float):
        out.append(k)
    elif isinstance(k, tuple):
        for x in k:
            _floats(x, out)


def _scan(site, ks, items):
    st = ST[site]
    st["calls"] += 1
    fl = []
    for k in ks:
        _floats(k, fl)
    if any(x != x for x in fl):
        st["nan"] += 1
    z = {math.copysign(1, x) for x in fl if x == 0.0}
    if z:
        st["zero"] += 1
    if len(z) == 2:
        st["BOTH SIGNED ZEROS in one call"] += 1
    seen = {}
    for k, it in zip(ks, items):
        try:
            h = k
            hash(h)
        except TypeError:
            h = repr(k)
        if h in seen and seen[h] != it:
            st["tie between distinct elements"] += 1
            break
        seen.setdefault(h, it)


def sorted(it, key=None, reverse=False):
    items = list(it)
    ks = [key(x) for x in items] if key else items
    _scan(_site(), ks, items)
    idx = _s(range(len(items)), key=ks.__getitem__, reverse=reverse)
    return [items[i] for i in idx]


def _pick(f, args, key, default, has_default):
    items = list(args[0]) if len(args) == 1 else list(args)
    if not items:
        if has_default:
            return default
        return f(items)
    ks = [key(x) for x in items] if key else items
    _scan(_site_up(), ks, items)
    i = f(range(len(items)), key=ks.__getitem__)
    return items[i]


def _site_up():
    f = sys._getframe(3)
    return f"{os.path.basename(f.f_code.co_filename)}:{f.f_lineno}"


_N = object()


def min(*args, key=None, default=_N):
    return _pick(_mn, args, key, default, default is not _N)


def max(*args, key=None, default=_N):
    return _pick(_mx, args, key, default, default is not _N)


def sum(it, start=0):
    items = list(it)
    st = ST[_site()]
    st["sum calls"] += 1
    if isinstance(start, float) or any(isinstance(x, float) for x in items):
        st["FLOAT SUM"] += 1
    return _sum(items, start)


@atexit.register
def dump():
    p = os.environ.get("HZ_OUT")
    if p:
        with open(f"{p}.{os.getpid()}.json", "w") as f:
            json.dump({k: dict(v) for k, v in ST.items()}, f)
