"""pretend live stream for the tests: answers like YouTube's SABR server (2 s pieces, one track per request)"""
import http.server, subprocess, struct, time, socketserver, sys
FF = "ffmpeg -v error -y "
def make():
    for n, sz in ((136, "1280x720"), (134, "640x360")):
        subprocess.check_call(FF + f"-f lavfi -i testsrc2=size={sz}:rate=30:duration=600 -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 60 -keyint_min 60 -sc_threshold 0 -movflags frag_keyframe+empty_moov+default_base_moof /tmp/l{n}.mp4", shell=True)
    subprocess.check_call(FF + "-f lavfi -i sine=frequency=440:duration=600 -c:a aac -b:a 96k -movflags empty_moov+default_base_moof -frag_duration 2000000 /tmp/l140.mp4", shell=True)
def cut(n):
    b = open(f"/tmp/l{n}.mp4", "rb").read(); i = 0; init = b""; seg = []
    while i + 8 <= len(b):
        k = struct.unpack(">I", b[i:i+4])[0]; t = b[i+4:i+8]
        if t in (b"ftyp", b"moov"): init += b[i:i+k]
        elif t == b"moof": seg.append(b[i:i+k])
        elif t == b"mdat": seg[-1] += b[i:i+k]
        i += k
    return init, seg
def vi(n):
    o = b""
    while True:
        o += bytes([n & 127 | (128 if n > 127 else 0)]); n >>= 7
        if not n: return o
def pb(*f):
    o = b""
    for k, v in f: o += vi(k << 3 | 2) + vi(len(v)) + v if isinstance(v, bytes) else vi(k << 3) + vi(v)
    return o
def rd(b):
    i = 0; o = []
    def v():
        nonlocal i
        r = s = 0
        while True:
            c = b[i]; i += 1; r |= (c & 127) << s; s += 7
            if c < 128: return r
    while i < len(b):
        k = v(); w = k & 7
        if w == 0: x = v()
        elif w == 2: n = v(); x = b[i:i+n]; i += n
        elif w == 5: x = b[i:i+4]; i += 4
        else: x = b[i:i+8]; i += 8
        o.append((k >> 3, x))
    return o
def uv(n): return bytes([n]) if n < 128 else bytes([240]) + struct.pack("<I", n)
def part(t, d): return uv(t) + uv(len(d)) + d
FAULTS = len(sys.argv) > 1; T1 = None; born = {}
make(); D = {n: cut(n) for n in (136, 134, 140)}; T0 = time.time() - 60; print({k: len(v[1]) for k, v in D.items()}, flush=True)
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a): pass
    def do_POST(self):
        x = int((self.path.split("x=") + ["0"])[1].split("&")[0]); global T1; now0 = time.time(); T1 = T1 or now0; born.setdefault(x, now0); t = now0 - T1; age = now0 - born[x]; fault = None
        if FAULTS:
            if 150 < t < 270: fault = "morto"
            elif x == 1 and age > 25: fault = "prova"
            elif x == 2 and age > 25: fault = "mudo"
            elif x == 3 and age > 20: fault = "roda"
        q = rd(self.rfile.read(int(self.headers["Content-Length"]))); g = lambda n, l: [x for k, x in l if k == n]
        st = g(1, q)[0]; at = (g(28, rd(st)) or [0])[0]; kind = (g(40, rd(st)) or [0])[0]
        itag = g(1, rd(g(17 if kind == 2 else 16, q)[0]))[0]; now = int((time.time() - T0) * 1000); head = now // 2000 - 1
        if fault: print("FALHA", fault, "x", x, "t", int(t), flush=True)
        if fault == "morto": self.send_response(500); self.send_header("Content-Length", "0"); self.end_headers(); return
        if fault == "mudo": time.sleep(40); return
        if fault == "prova": o = part(58, pb((1, 3))); self.send_response(200); self.send_header("Content-Length", str(len(o))); self.end_headers(); self.wfile.write(o); return
        if fault == "roda": o = part(45, pb((1, at), (2, 1000))); self.send_response(200); self.send_header("Content-Length", str(len(o))); self.end_headers(); self.wfile.write(o); return
        o = part(31, pb((3, head), (4, head * 2000), (12, 0), (13, 1000))); init, seg = D[itag]; sent = []
        if at:
            n = at // 2000 + (1 if at % 2000 > 1000 else 0)
            for j in range(n, min(n + 2, head + 1)):
                h = pb((1, j % 100), (3, itag), (9, j), (11, j * 2000), (13, pb((1, itag)))); emsg = struct.pack(">I", 16) + b"emsg12345678"
                body = init + emsg + seg[j]; o += part(20, h)
                for a in range(0, len(body), 60000): o += part(21, uv(j % 100) + body[a:a+60000])
                o += part(22, uv(j % 100)); sent.append(j)
        o += part(35, pb((4, 0 if sent else 400))); print(kind, itag, at, head, sent, flush=True)
        self.send_response(200); self.send_header("Content-Length", str(len(o))); self.end_headers(); self.wfile.write(o)
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True
S(("0.0.0.0", 8099), H).serve_forever()
