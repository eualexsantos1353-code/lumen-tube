"""pretend music server for the tests: gives a 120 s song in pieces like YouTube's SABR and fails in the ways that stop a song"""
import http.server, subprocess, struct, time, socketserver, re
src = open("tools/live.py").read(); exec(src[src.index("def vi(n):"):src.index("FAULTS =")])
subprocess.check_call("ffmpeg -v error -y -f lavfi -i sine=frequency=330:duration=120 -c:a aac -b:a 96k -movflags +dash+delay_moov+global_sidx -frag_duration 5000000 /tmp/mus.mp4", shell=True)
b = open("/tmp/mus.mp4", "rb").read(); i = 0; init = b""; seg = []
while i + 8 <= len(b):
    k = struct.unpack(">I", b[i:i+4])[0]; t = b[i+4:i+8]
    if t in (b"ftyp", b"moov", b"sidx"): init += b[i:i+k]
    elif t == b"moof": seg.append(b[i:i+k])
    elif t == b"mdat": seg[-1] += b[i:i+k]
    i += k
print("PEDACOS", len(seg), len(init), flush=True)
given = {}; empty = {}; dead = [0]
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def out(self, o, c=200): self.send_response(c); self.send_header("Content-Length", str(len(o))); self.end_headers(); self.wfile.write(o)
    def do_POST(self):
        x = int(re.search(r"x=(\d+)", self.path)[1]); q = rd(self.rfile.read(int(self.headers["Content-Length"]))); g = lambda n, l: [v for k, v in l if k == n]
        at = (g(28, rd(g(1, q)[0])) or [0])[0]; has = set()
        for r in g(3, q): r = rd(r); has |= set(range((g(4, r) or [0])[0], g(5, r)[0] + 1))
        n = given.get(x, 0); step = x % 6 if x < 7 else 6
        if time.time() < dead[0]: print("CAIU", x, at, flush=True); self.connection.close(); return
        if step == 1 and n >= 4: print("PROVA", x, at, flush=True); self.out(part(58, pb((1, 3)))); return
        if step == 2 and n >= 3 and empty.get(x, 0) < 3: empty[x] = empty.get(x, 0) + 1; print("VAZIO", x, at, flush=True); self.out(part(35, pb((4, 1500)))); return
        if step == 2 and n >= 6: print("403", x, at, flush=True); self.out(b"", 403); return
        if step == 3 and n >= 3: print("REINICIA", x, at, flush=True); self.out(part(46, b"")); return
        if step == 4 and n >= 3: dead[0] = time.time() + 40; print("MORTE 40s", x, at, flush=True); self.connection.close(); return
        fid = pb((1, 140), (2, 1)); o = b""; V = re.search(r"v=(\w+)", self.path)[1].encode()
        if step == 1: o += part(58, pb((1, 1)))
        if not g(2, q) or not has: o += part(42, pb((2, fid), (3, 120000), (4, len(seg)))) + part(20, pb((1, 0), (2, V), (3, 140), (4, 1), (8, 1), (9, 0), (12, 0), (13, fid), (14, len(init)))) + part(21, uv(0) + init) + part(22, uv(0))
        first = at // 5000 + 1; todo = [k for k in range(first, len(seg) + 1) if k not in has][:2]
        for k in todo: o += part(20, pb((1, k), (2, V), (3, 140), (4, 1), (9, k), (11, (k - 1) * 5000), (12, 5000), (13, fid), (14, len(seg[k-1])))) + part(21, uv(k) + seg[k-1]) + part(22, uv(k))
        given[x] = n + len(todo); print("SESSAO", x, "em", at, "manda", todo, flush=True); self.out(o)
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True
S(("0.0.0.0", 8098), H).serve_forever()
