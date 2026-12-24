"""pretend podcast site for the tests: many redirects, a connection that drops, a missing episode, a page instead of the sound, a slow one"""
import http.server, socketserver, subprocess, time, hashlib
subprocess.check_call("ffmpeg -v error -y -f lavfi -i sine=frequency=440:duration=60 -b:a 128k /tmp/pod.mp3", shell=True)
B = open("/tmp/pod.mp3", "rb").read(); print("SITE", len(B), hashlib.md5(B).hexdigest(), flush=True)
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): print(self.path, self.headers.get("Range"), a[1:], flush=True)
    def do_GET(self):
        p = self.path
        if p.startswith("/ok.mp3"): return self.go("/r/8")
        if p.startswith("/r/"):
            n = int(p[3:]); return self.go(f"/r/{n-1}" if n > 1 else "/audio.mp3")
        if p == "/404.mp3": self.send_response(404); self.send_header("Content-Length", "0"); self.end_headers(); return
        if p == "/html.mp3":
            self.send_response(200); self.send_header("Content-Type", "text/html"); self.send_header("Content-Length", "4"); self.end_headers(); self.wfile.write(b"<p/>"); return
        a = 0; r = self.headers.get("Range")
        if r and self.headers.get("If-Range") == '"v1"': a = int(r[6:-1])
        self.send_response(206 if a else 200); self.send_header("Content-Type", "audio/mpeg"); self.send_header("ETag", '"v1"'); self.send_header("Content-Length", str(len(B) - a))
        if a: self.send_header("Content-Range", f"bytes {a}-{len(B)-1}/{len(B)}")
        self.end_headers(); b = B[a:]
        if p == "/cai.mp3" and a < len(B) * .6: b = b[:len(B) // 3]
        for i in range(0, len(b), 16384):
            self.wfile.write(b[i:i+16384]); self.wfile.flush()
            if p == "/lento.mp3": time.sleep(.55)
        self.close_connection = True
    def go(self, to): self.send_response(302); self.send_header("Location", to); self.send_header("Content-Length", "0"); self.end_headers()
class S(socketserver.ThreadingMixIn, http.server.HTTPServer): daemon_threads = True; allow_reuse_address = True
S(("0.0.0.0", 8077), H).serve_forever()
