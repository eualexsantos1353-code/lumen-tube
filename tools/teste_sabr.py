#!/usr/bin/env python3
"""Lumen Tubio: testa no proprio celular o caminho "tocar pela conta" (SABR), sem gerar APK.
Nao mostra token, link nem codigo secreto na tela. O login fica so em ~/.lumen_teste (apague no fim).
Uso: python teste_sabr.py [ID_DO_VIDEO]      apagar o login: python teste_sabr.py apagar
"""
import base64, json, os, re, subprocess, sys, time, urllib.error, urllib.parse, urllib.request, uuid

YT = os.environ.get("LUMEN_YT", "https://www.youtube.com")
UA = ("Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold "
      "(unlike Gecko) v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) "
      "com.amazon.firetv.youtube/22.3.r2.v66.0")
VER = "7.20260901.15.00"
FILE = os.path.expanduser("~/.lumen_teste")


def http(url, body=None, headers=None):
    h = {"User-Agent": UA}
    h.update(headers or {})
    if isinstance(body, dict):
        body = json.dumps(body).encode()
        h["Content-Type"] = "application/json"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data=body, headers=h), timeout=40) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read() or b""


def js(url, body):
    code, data = http(url, body)
    try:
        return json.loads(data)
    except ValueError:
        return {"error": "HTTP %s" % code}


# ---- login ----
def keys(page):
    m = re.search(r'id="base-js" src="(.*?)"', page) or re.search(r"\.src = '(.*?m=base)'", page)
    src = m.group(1)
    code = http(src if src.startswith("http") else YT + src)[1].decode("utf8", "ignore")
    return re.search(r'clientId:"([-\w]+\.apps\.googleusercontent\.com)",\n?[$\w]+:"(\w+)"', code).groups()


def login(page):
    if os.path.exists(FILE):
        s = json.load(open(FILE))
    else:
        cid, sec = keys(page)
        d = js(YT + "/o/oauth2/device/code", {"client_id": cid, "device_id": str(uuid.uuid4()), "model_name": "ytlr::",
               "scope": "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"})
        print("\n>>> Abra %s e digite: %s\n    (esperando voce entrar...)" % (d["verification_url"], d["user_code"]), flush=True)
        end = time.time() + int(d.get("expires_in", 900))
        while True:
            time.sleep(int(d.get("interval", 5)))
            r = js(YT + "/o/oauth2/token", {"client_id": cid, "client_secret": sec, "code": d["device_code"],
                   "grant_type": "http://oauth.net/grant_type/device/1.0"})
            if r.get("refresh_token"):
                break
            if r.get("error") not in ("authorization_pending", "slow_down") or time.time() > end:
                sys.exit("login nao concluido: %s" % r.get("error"))
        s = {"id": cid, "sec": sec, "r": r["refresh_token"]}
        with os.fdopen(os.open(FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as f:
            json.dump(s, f)
    r = js(YT + "/o/oauth2/token", {"client_id": s["id"], "client_secret": s["sec"], "refresh_token": s["r"],
           "grant_type": "refresh_token"})
    if not r.get("access_token"):
        sys.exit("login recusado: %s" % r.get("error"))
    return r["access_token"]


# ---- player script ----
def tv_players(page):
    ids = list(dict.fromkeys(re.findall(r"/s/player/([0-9a-f]{8})/", page)))
    if not ids:
        cfg = http(YT + "/tv_config?action_get_config=true&client=lb4&theme=cl", None)[1].decode("utf8", "ignore")
        ids = list(dict.fromkeys(re.findall(r"player\\?/([0-9a-f]{8})\\?/", cfg)))
    print("players da TV:", ids or "NENHUM")
    for pid in ids:
        for v in ("tv-player-ias-tcl", "tv-player-es6-tcl", "tv-player-ias", "tv-player-es6"):
            code, data = http("%s/s/player/%s/%s.vflset/%s.js" % (YT, pid, v, v))
            if code == 200 and len(data) > 100000:
                text = data.decode("utf8", "ignore")
                m = re.search(r"(?:signatureTimestamp|sts)[=:](\d{5,})", text)
                yield "%s/%s" % (pid, v), text, int(m.group(1)) if m else None


def solve(player, n):
    import yt_dlp_ejs.yt.solver as solver
    req = {"type": "player", "player": player, "output_preprocessed": False,
           "requests": [{"type": "n", "challenges": [n]}]}
    bundle = solver.lib() + "\nglobalThis.require = (k) => (lib.lib || lib)[k];\n" + solver.core()
    # vm: no escopo global, o "require" do pacote aponta para as bibliotecas que ja vem dentro dele
    code = "require('vm').runInThisContext(" + json.dumps(bundle) + ");\n" + \
        "process.stdout.write(JSON.stringify((jsc.default || jsc)(JSON.parse(require('fs').readFileSync(0,'utf8')))));"
    path = os.path.join(os.path.dirname(FILE), ".lumen_n.js")
    open(path, "w").write(code)
    p = subprocess.run(["node", path], input=json.dumps(req).encode(), capture_output=True)
    os.remove(path)
    try:
        out = json.loads(p.stdout)
        r = out["responses"][0]
        return (r["data"][n], None) if r["type"] == "result" else (None, r["error"][:150])
    except Exception:
        lines = [l for l in p.stderr.decode().splitlines() if re.match(r"\w*Error|unexpected|FATAL", l)]
        return None, (" ".join(lines)[:200] or "node saiu com codigo %s" % p.returncode)


# ---- protobuf / UMP ----
def vi(v):
    o = b""
    while v > 127:
        o += bytes([v & 127 | 128])
        v >>= 7
    return o + bytes([v])


def fv(n, v): return vi(n << 3) + vi(v)
def fb(n, v):
    v = v.encode() if isinstance(v, str) else v
    return vi(n << 3 | 2) + vi(len(v)) + v


def fid(f):
    return fv(1, f["itag"]) + fv(2, int(f["lastModified"])) + (fb(3, f["xtags"]) if f.get("xtags") else b"")


def abr(cfg, a, v):
    state = fv(18, 1920) + fv(19, 1080) + fv(21, 0) + fv(28, 0) + fv(40, 1)
    info = fv(16, 7) + fb(17, VER)
    return fb(1, state) + fv(4, 0) + fb(5, cfg) + fb(16, fid(a)) + fb(17, fid(v)) + fb(19, fb(1, info))


def uv(d, p):
    b = d[p]
    k = 1 if b < 128 else 2 if b < 192 else 3 if b < 224 else 4 if b < 240 else 5
    if k == 1: return b, p + 1
    if k == 5: return int.from_bytes(d[p + 1:p + 5], "little"), p + 5
    bits = 8 - k
    return (b & (1 << bits) - 1) + (int.from_bytes(d[p + 1:p + k], "little") << bits), p + k


def describe(d):
    names, media, p = {}, 0, 0
    label = {20: "cabecalho", 42: "formato", 43: "redirect", 44: "SABR_ERROR", 46: "RELOAD", 58: "protecao"}
    extra = ""
    while p < len(d):
        k, p = uv(d, p); s, p = uv(d, p)
        part = d[p:p + s]; p += s
        if k == 21: media += len(part)
        elif k in label: names[label[k]] = names.get(label[k], 0) + 1
        if k == 58 and len(part) > 1: extra += " protecao=%d" % part[1]
        if k == 44: extra += " " + re.sub(rb"[^ -~]", b"", part).decode()[:80]
    return "midia=%d bytes %s%s" % (media, names, extra)


def with_n(url, n):
    return re.sub(r"([?&]n=)[^&]+", lambda m: m.group(1) + n, url)


def main():
    vid = sys.argv[1] if len(sys.argv) > 1 else "aqz-KE-bpKQ"
    if vid == "apagar":
        if os.path.exists(FILE): os.remove(FILE)
        return print("login de teste apagado")
    page = http(YT + "/tv")[1].decode("utf8", "ignore")
    token = login(page)
    print("login: ok")
    found = 0
    for name, code, sts in tv_players(page):
        found += 1
        print("\n== player %s sts=%s (%d digitos)" % (name, sts, len(str(sts or ""))))
        client = {"clientName": "TVHTML5", "clientVersion": VER, "hl": "pt", "gl": "BR", "userAgent": UA, "clientScreen": "WATCH",
                  "tvAppInfo": {"appQuality": "TV_APP_QUALITY_FULL_ANIMATION", "zylonLeftNav": True}}
        body = {"context": {"client": client}, "videoId": vid, "racyCheckOk": True, "contentCheckOk": True}
        if sts:
            body["playbackContext"] = {"contentPlaybackContext": {"signatureTimestamp": sts, "html5Preference": "HTML5_PREF_WANTS"}}
        c, raw = http(YT + "/youtubei/v1/player", body, {"Authorization": "Bearer " + token})
        try: res = json.loads(raw)
        except ValueError: print("  /player HTTP", c); continue
        st = res.get("playabilityStatus", {})
        sd = res.get("streamingData", {})
        fm = sd.get("adaptiveFormats", [])
        url = sd.get("serverAbrStreamingUrl", "")
        print("  /player: %s %s | formatos=%d com link=%d | sabr=%s | drm=%s" % (st.get("status", c), (st.get("reason") or "")[:60],
              len(fm), sum(1 for f in fm if f.get("url") or f.get("signatureCipher")), bool(url),
              any(f.get("drmFamilies") for f in fm)))
        if not url or not fm: continue
        m = re.search(r"[?&]n=([^&]+)", url)
        n = urllib.parse.unquote(m.group(1)) if m else None
        cfg = res.get("playerConfig", {}).get("mediaCommonConfig", {}).get("mediaUstreamerRequestConfig", {}).get("videoPlaybackUstreamerConfig", "")
        cfg = base64.urlsafe_b64decode(cfg.replace("+", "-").replace("/", "_") + "=" * (-len(cfg) % 4))
        t0 = time.time()
        good, err = solve(code, n) if n else (None, "link sem n")
        print("  n: tamanho %s -> %s (%.1fs)" % (len(n or ""), "resolvido, tamanho %d" % len(good) if good else "FALHOU: %s" % err, time.time() - t0))
        audio = next((f for f in fm if f["itag"] in (140, 251)), None) or next(f for f in fm if f["mimeType"].startswith("audio"))
        video = min((f for f in fm if f["mimeType"].startswith("video")), key=lambda f: f.get("bitrate", 0))
        req = abr(cfg, audio, video)
        tests = [("n sem resolver", url, False)]
        if good:
            q = urllib.parse.quote(good, safe="-_.~")
            tests += [("n RESOLVIDO", with_n(url, q), False), ("n RESOLVIDO + conta", with_n(url, q), True)]
        ok = False
        for label, u, auth in tests:
            h = {"Content-Type": "application/x-protobuf", "Accept-Encoding": "identity", "Accept": "application/vnd.yt-ump", "Origin": "https://www.youtube.com"}
            if auth: h["Authorization"] = "Bearer " + token
            c, d = http(u + "&rn=0&ump=1&srfvp=1&alr=yes", req, h)
            try: info = describe(d) if c == 200 else "%d bytes" % len(d)
            except Exception as e: info = "resposta estranha: %r" % e
            print("  %-22s HTTP %s | %s" % (label, c, info), flush=True)
            ok = ok or (c == 200 and "midia=0" not in info and "midia" in info)
        if ok:
            print("\n*** FUNCIONOU com", name, "***")
            break
    if not found: print("nenhum player de TV baixado")
    print("\nFIM - copie tudo a partir de 'players da TV'")


if __name__ == "__main__":
    main()
