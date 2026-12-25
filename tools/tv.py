"""VIBE (TV): walks through the app with the keys of the remote control, with pretend content. Run by .github/workflows/prints-tv.yml"""
import subprocess, time, os
PKG = "app.lumen.tube.tv.debug"; OUT = "prints"; os.makedirs(OUT, exist_ok=True); log = open(f"{OUT}/log.txt", "w")
def sh(c, t=60):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t).stdout
    except Exception as e: return f"?{e}"[:80]
def say(*a): print(*a, flush=True); print(*a, file=log, flush=True)
K = dict(u=19, d=20, l=21, r=22, o=23, b=4, m=82, p=85, n=87)
def k(s, w=.55):
    for c in s.split(): sh(f"input keyevent {K[c]}"); time.sleep(w)
def shot(n):
    time.sleep(.5)
    with open(f"{OUT}/{n}.png", "wb") as f: f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=40).stdout)
    say("print", n, "vivo" if sh(f"pidof {PKG}").strip() else "MORREU")
def start(d="cheio", w=9): sh(f"am force-stop {PKG}"); say(sh(f"am start -n {PKG}/com.github.libretube.tv.TvActivity --es tubio_demo {d}").strip()); time.sleep(w)
def do(name, f):
    say("==", name)
    try: f()
    except Exception as e: say("ERRO", name, repr(e)[:200])
    c = subprocess.run(["adb", "logcat", "-d", "-b", "crash"], capture_output=True, text=True).stdout; open(f"{OUT}/crash-{name}.txt", "w").write(c[-9000:]); subprocess.run(["adb", "logcat", "-b", "crash", "-c"])
sh("settings put global hide_error_dialogs 1"); time.sleep(20)
def home():
    start(); shot("a0-abriu"); k("d"); shot("a1-continuar"); k("r r"); shot("a2-direita"); k("d"); shot("a3-pravoce"); k("r r r r r"); shot("a4-pravoce-longe"); k("d d"); shot("a5-embaixo"); k("b"); shot("a6-topo")
    k("r o", 1.5); shot("b0-musica"); k("d d"); shot("b1-musica-linha2"); k("u u u", .4); k("r o", 2); shot("b2-podcast"); k("d d"); shot("b3-podcast"); k("b"); k("m"); shot("c0-menu"); k("d d d d"); shot("c1-menu"); k("b")
def video():
    start(); k("d"); k("o", 4); shot("d0-video"); k("u"); shot("d1-linha"); k("r r r", .3); shot("d2-andou"); time.sleep(6); shot("d3-escondido"); k("o"); shot("d4-pausou"); k("r r r r", .3); shot("d5-botoes"); k("o"); shot("d6-velocidade"); k("b"); k("r r", .3); k("o"); shot("d7-qualidade"); k("b"); k("r", .3); k("o", 1.5); shot("d8-aseguir"); k("d d o", 2); shot("d9-outro"); k("b b", 1.5); shot("d10-voltou")
def som():
    start(); k("r o", 2); k("d o", 4); shot("e0-musica"); time.sleep(8); shot("e1-musica-letra"); k("u u"); shot("e2-topo"); k("r o", 5); shot("e3-clipe"); time.sleep(6); shot("e4-clipe-limpo"); k("o"); k("d d r r r r r o", .6); shot("e5-fila"); k("b b", 1.5); shot("e6-tocando-fundo"); k("u r o", 1.5); k("d o", 1); time.sleep(2); shot("e7-programa"); k("d o", 4); shot("e7-podcast"); k("r r r r o"); shot("e8-timer")
def resto():
    start(); k("r r r o", 1.5); shot("f0-buscar"); k("r r r o", .5); k("l l l o"); time.sleep(5); shot("f1-digitou"); k("b", 1.5); k("m d d d d d d", .4); shot("f2-menu-fim"); k("o", 1.5); shot("f3-config"); k("d d d d d", .3); shot("f4-config"); k("d d d d d", .3); k("o", 2); shot("f5-motivo"); k("b b", 1); k("m u u o", 1.2); shot("f6-quem"); k("r"); shot("f7-quem"); k("b", 1); k("m d o", 2.5); shot("f8-inscricoes"); k("d d d"); shot("f9-inscricoes")
    k("b", 1); k("d d"); sh("input keyevent --longpress 23"); time.sleep(1); shot("g0-segurar"); k("o", 3); shot("g1-canal")
def novo(): sh(f"pm clear {PKG}"); say(sh(f"am start -n {PKG}/com.github.libretube.tv.TvActivity").strip()); time.sleep(12); shot("h0-primeira"); k("o", 6); shot("h1-codigo"); k("b", 1); k("l o", 9); shot("h2-convidado")
def pronto():
    R = "app.lumen.tube.tv"; say(sh(f"am start -n {R}/com.github.libretube.tv.TvActivity").strip()); time.sleep(12); shot("i0-pronto"); say("PRONTO", "ok" if sh(f"pidof {R}").strip() else "MORREU"); k("l o", 8); shot("i1-pronto"); k("m d d d d d d o", 1); k("d d d d d d o", 1); time.sleep(6); shot("i1-ligar"); say("LINK", sh("logcat -d -s VibeTV")[-600:]); k("b b", 1); k("u u r o", 2); time.sleep(12); shot("i1-musica"); k("r o", 2); time.sleep(10); shot("i1-podcast"); say("PRONTO", "ok" if sh(f"pidof {R}").strip() else "MORREU"); say(sh(f"monkey -p {R} -s 9 --pct-syskeys 0 --pct-nav 60 --pct-majornav 40 --throttle 120 400", 120)[-300:]); shot("i2-macaco"); say("MACACO", "ok" if sh(f"pidof {R}").strip() else "MORREU")
for n, f in dict(home=home, video=video, som=som, resto=resto, novo=novo, pronto=pronto).items():
    if not os.environ.get("PASSOS") or n in os.environ["PASSOS"].split(): do(n, f)
