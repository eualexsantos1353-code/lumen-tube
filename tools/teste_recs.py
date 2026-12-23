#!/usr/bin/env python3
"""Lumen Tubio: mostra o que o YouTube recomenda para a conta (inicio, historico, "a seguir"), por prateleira.
So LE a conta, nao muda nada. Precisa do teste.py (teste_sabr.py) na mesma pasta. Uso: python recs.py"""
import collections, re, sys
import teste as t

GENERIC = re.compile(r"(?i)(em alta|trending|populares|mais assistid|shorts|ao vivo agora|live now|not[ií]cias|news|"
                     r"esportes|sports|filmes|movies|jogos em alta|gaming|lan[cç]amentos|novidades do youtube|destaques)")


def text(o):
    if isinstance(o, str): return o
    if not isinstance(o, dict): return ""
    return o.get("simpleText") or o.get("content") or "".join(r.get("text", "") for r in o.get("runs", []) if isinstance(r, dict))


def walk(n, key):
    """every value of [key], in order, at any depth"""
    if isinstance(n, dict):
        for k, v in n.items():
            if k == key: yield v
            yield from walk(v, key)
    elif isinstance(n, list):
        for v in n: yield from walk(v, key)


def api(token, path, extra):
    client = {"clientName": "TVHTML5", "clientVersion": t.VER, "hl": "pt", "gl": "BR", "userAgent": t.UA, "clientScreen": "WATCH",
              "tvAppInfo": {"appQuality": "TV_APP_QUALITY_FULL_ANIMATION", "zylonLeftNav": True},
              "webpSupport": False, "animatedWebpSupport": True}
    c, d = t.http(t.YT + "/youtubei/v1/" + path, dict({"context": {"client": client}}, **extra), {"Authorization": "Bearer " + token})
    try: return t.json.loads(d)
    except ValueError: return {"erro": c}


def videos(node):
    out = []
    for r in walk(node, "tileRenderer"):
        m = (r.get("metadata") or {}).get("tileMetadataRenderer") or {}
        v = ((r.get("onSelectCommand") or {}).get("watchEndpoint") or {}).get("videoId")
        ln = [text(i.get("lineItemRenderer", {}).get("text")) for l in m.get("lines", []) for i in l.get("lineRenderer", {}).get("items", [])]
        if v: out.append((v, text(m.get("title")), next((x for x in ln if x.strip()), "")))
    for r in walk(node, "lockupViewModel"):
        m = (r.get("metadata") or {}).get("lockupMetadataViewModel") or {}
        parts = [text(p.get("text")) for p in walk(m, "metadataParts") for p in p]
        if len(r.get("contentId", "")) == 11: out.append((r["contentId"], text(m.get("title")), next((x for x in parts if x.strip()), "")))
    return out


def shelf_title(s):
    h = s.get("headerRenderer") or s.get("header") or {}
    names = [text(x) for x in walk(h, "title")] + [text(s.get("title"))]
    return next((n for n in names if n.strip()), "")


def conts(node):
    return [x.get("continuation") for x in walk(node, "nextContinuationData") if x.get("continuation")] + \
           [x.get("token") for x in walk(node, "continuationCommand") if x.get("token")]


def show(res, seen, n0=0):
    shelves = list(walk(res, "shelfRenderer"))
    for i, s in enumerate(shelves, n0 + 1):
        vs, ti = videos(s), shelf_title(s)
        print("\n[%d] %s | %d videos%s%s" % (i, ti or "(sem nome)", len(vs), " | O APP JOGA FORA" if ti and GENERIC.search(ti) else "",
              " | tem mais" if conts(s) else ""))
        for v, a, c in vs[:4]: print("    - %s  (%s)" % (a[:60], c[:30]))
        seen.extend(vs)
    if not shelves:
        vs = videos(res)
        print("  sem prateleiras, %d videos soltos" % len(vs))
        for v, a, c in vs[:6]: print("    - %s  (%s)" % (a[:60], c[:30]))
        seen.extend(vs)
    return n0 + len(shelves)


def main():
    token = t.login(t.http(t.YT + "/tv")[1].decode("utf8", "ignore"))
    print("===== RECS: copie daqui ate o FIM")
    h = videos(api(token, "browse", {"browseId": "FEhistory"}))
    print("\nHISTORICO da conta: %d videos na 1a pagina. Canais mais vistos:" % len(h))
    for c, n in collections.Counter(c for _, _, c in h).most_common(8): print("    %dx %s" % (n, c[:40]))
    print("  ultimos:")
    for v, a, c in h[:5]: print("    - %s  (%s)" % (a[:60], c[:30]))

    print("\nINICIO (o que o app usa):")
    res = api(token, "browse", {"browseId": "default"})
    if "erro" in res or "error" in res: print("  erro:", res.get("erro") or res["error"].get("message"))
    seen = []
    n = show(res, seen)
    root = next(walk(res, "sectionListRenderer"), {})
    more = [x for c in root.get("continuations", []) for x in conts(c)]
    print("\n  pagina seguinte do inicio:", "sim" if more else "nao", "| 1a continuacao que o app usa e a certa:", bool(more) and conts(res)[:1] == more[:1])
    if more: show(api(token, "browse", {"continuation": more[0]}), seen, n)
    print("\nTOTAL no inicio: %d videos" % len(seen))

    if h:
        r = api(token, "next", {"videoId": h[0][0]})
        rel = videos(r)
        print("\nA SEGUIR do ultimo video visto (%s): %d videos" % (h[0][1][:40], len(rel)))
        for v, a, c in rel[:8]: print("    - %s  (%s)" % (a[:60], c[:30]))
    print("\nFIM")


if __name__ == "__main__":
    main()
