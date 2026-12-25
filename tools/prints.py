"""LUMEN TUBIO: takes the parity screenshots on an emulator (example content, no account). Run by .github/workflows/prints.yml"""
import re, subprocess, sys, time, os, html
_run = subprocess.run
def _safe(*a, **k):
    k.setdefault("timeout", 40)
    return _run(*a, **k)
subprocess.run = _safe  # nothing may hang the whole round
PKG = "app.lumen.tube.debug"
OUT = "prints"; os.makedirs(OUT, exist_ok=True)
log = open(f"{OUT}/log.txt", "w")
def sh(c, **k): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=60, **k).stdout
def say(*a): print(*a, flush=True); print(*a, file=log, flush=True)
def nodes():
    for _ in range(3):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml") or ''
        if "<node" in x: break
        time.sleep(1)
    out = []
    for m in re.finditer(r"<node ([^>]*)>", x):
        a = {k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', m[1])}
        b = [int(n) for n in re.findall(r"\d+", a.get("bounds", ""))]
        if len(b) == 4: out.append((a.get("text", ""), a.get("content-desc", ""), b))
    return out
def nodes_fast():
    """what is on screen by label; the controls hide by themselves, so they are asked right after showing up"""
    return {(d or t): b for t, d, b in nodes() if d or t}
def find(t, exact=True, n=0):
    l = [b for tx, d, b in nodes() if (t in (tx, d) if exact else t in tx or t in d)]
    if not l or len(l) <= n: (t != "Wait") and say("  NAO ACHEI:", t); return None
    return l[n]
def tap(t, exact=True, n=0, wait=1.5, hold=0):
    b = find(t, exact, n)
    if not b: return False
    x, y = (b[0]+b[2])//2, (b[1]+b[3])//2
    sh(f"input swipe {x} {y} {x} {y} {hold}" if hold else f"input tap {x} {y}"); time.sleep(wait); return True
def shot(name):
    if "splash" not in name: time.sleep(.4)
    with open(f"{OUT}/{name}.png", "wb") as f: f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    say("print", name)
def swipe(dy, x=540, y=1500): sh(f"input swipe {x} {y} {x} {y-dy} 500"); time.sleep(1)
def back(): sh("input keyevent 4"); time.sleep(1.2)
def start(mode, wait=6):
    if find("Wait"): tap("Wait")
    sh(f"am force-stop {PKG}"); act = (sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {PKG}").strip().splitlines() or [f"{PKG}/com.github.libretube.Default"])[-1]
    say("abrindo", act, sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n {act} --es tubio_demo {mode}")); time.sleep(wait)
size = sh("wm size"); say(size)
sh("settings put global hide_error_dialogs 1"); sh("settings put secure anr_show_background 0"); time.sleep(25)
steps = []
def step(f): steps.append(f); return f
@step
def vazio():
    start("vazio", .1)
    for i in range(12): shot(f"01-splash-{i}")
    time.sleep(6); shot("02-inicio")
    tap("Downloads", n=-1); shot("12-baixados-vazio")
    tap("Eu", n=-1); shot("11-eu-sem-dados")
    tap("Vídeos curtidos"); shot("11-curtidos-vazio"); back()
    tap("Inscrições", n=-1, wait=3); shot("30-inscricoes-vazia")
    tap("Explorar", n=-1, wait=3); sh("input swipe 900 640 200 640 400"); time.sleep(1); tap("Podcasts", wait=3); shot("30-explorar-vazio")
@step
def inicio():
    start("cheio", 7); shot("02-inicio")
    for i in range(5): swipe(1300); shot(f"02-inicio-rolagem-{i+1}")
    for i in range(7): swipe(-1700, y=500)
    tap("Jogos"); shot("02-inicio-jogos"); tap("Tudo", wait=2)
@step
def menu():
    start("cheio", 7); swipe(900)
    tap("Assistir ", exact=False, wait=2, hold=900); shot("05-menu-1")
    tap("Salvar em Assistir mais tarde", wait=1); shot("05-menu-salvo")
    swipe(900); time.sleep(2); shot("05-menu-2"); back(); shot("05-menu-fechado")
@step
def video():
    start("cheio", 7); swipe(700)
    tap("Assistir ", exact=False, wait=3); shot("06-video-capa")
    swipe(900); shot("06-video-capa-2"); swipe(900); shot("06-video-capa-3"); swipe(-2500, y=400); time.sleep(1)
    tap("Assistir", wait=4); shot("06-video-assistindo")
    sh("input tap 540 420"); time.sleep(.6); shot("06-video-controles"); time.sleep(4)
    swipe(700, y=1900); shot("06-video-assistindo-2")
    swipe(-1200, y=1000); tap("Ajustes do vídeo", wait=1.5); shot("11-ajustes-do-video"); back()
    swipe(1300, y=1900); shot("06-a-seguir"); tap("Assistir ", exact=False, wait=2); shot("06-proximo-video"); tap("Cancelar")
    back(); time.sleep(2); shot("14-mini-player"); tap("Explorar", n=-1); shot("14-mini-explorar")
@step
def telas():
    start("cheio", 7)
    tap("Inscrições", n=-1, wait=3); shot("07-inscricoes")
    tap("Vídeos de Rito Riba", wait=2); shot("07-inscricoes-canal"); tap("Vídeos de Todos")
    for i in range(12): swipe(1700, y=2000)
    shot("07-inscricoes-canais"); tap("Inscrito", n=1); shot("07-inscricoes-cancelar")
    tap("Explorar", n=-1, wait=3); shot("08-explorar"); swipe(1300); swipe(900); shot("08-explorar-2"); swipe(-3000, y=400); swipe(-3000, y=400)
    tap("Jogos", wait=.1); shot("08-explorar-esqueleto"); time.sleep(4); shot("08-explorar-jogos"); tap("Em alta", wait=2)
    b = find("Pesquisar no Lumen…")
    if b: sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(1); sh("input text dai"); time.sleep(3); shot("08-busca"); sh("input text xyzw"); time.sleep(3); shot("08-busca-vazia"); back(); tap("Limpar e ver em alta", wait=2)
    tap("Eu", n=-1, wait=2); shot("09-eu"); tap("Histórico", wait=2); shot("09-historico"); back()
    tap("Suas playlists", wait=2); shot("09-playlists"); back(); tap("Seu tempo de tela", wait=2); shot("09-tempo"); back()
    swipe(500); tap("Ajustes", wait=1.5); shot("11-ajustes"); tap("Qualidade do vídeo", wait=.8); shot("11-ajustes-toast"); back()
    tap("Início", n=-1, wait=2); tap("Notificações", wait=1.5); shot("11-notificacoes"); back(); shot("11-sino-lido")
@step
def provas():
    start("cheio", 8)
    for i in range(3): swipe(1300)
    for i in range(6):
        b = find("Shorts")
        if b and 300 < b[1] < 1300: break
        swipe(-400 if not b or b[1] < 300 else 400, y=900)
    shot("31-shorts-titulo")
    for i in range(12): swipe(1800, y=2050)
    shot("31-fim-inicio")
    tap("Explorar", n=-1, wait=3)
    for i in range(9): swipe(1800, y=2050)
    shot("31-fim-explorar")
    tap("Inscrições", n=-1, wait=3)
    for i in range(12): swipe(1800, y=2050)
    shot("31-fim-inscricoes")
    tap("Downloads", n=-1, wait=3); shot("32-baixados-item")
    tap("Eu", n=-1, wait=2); tap("Vídeos curtidos", wait=2); shot("32-curtidos"); back()
    # video (parado enquanto procura os textos: com o video andando o Android nao entrega a lista)
    PAUSE = "input tap 260 1262"
    tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=4); shot("34-tempo"); sh(PAUSE); time.sleep(1)
    tap("…mais", exact=False, wait=1.5); swipe(500, y=1700); shot("34-descricao-aberta"); tap("Mostrar menos", exact=False); swipe(-900, y=1000)
    for i in range(6): swipe(1300, y=2000)
    shot("34-comentarios-fim")
    for i in range(6): swipe(-1000, y=950)
    sh("input tap 250 260"); time.sleep(.7); shot("35-controles"); sh("input tap 420 604"); time.sleep(2); shot("35-capitulos"); back(); time.sleep(1)
    shot("35-depois"); tap("Ajustes do vídeo", wait=1.5); tap("Velocidade", wait=2); shot("35-velocidade"); back(); time.sleep(1)
@step
def gestos():
    start("cheio", 8); swipe(700)
    rec = subprocess.Popen(["adb", "shell", "screenrecord --size 540x1200 --bit-rate 2500000 --time-limit 45 /sdcard/g.mp4"]); time.sleep(2)
    b = find("Assistir Rito Riba — sessão acústica")
    if b:
        x, y = (b[0]+b[2])//2, (b[1]+b[3])//2
        sh(f"input swipe {x} {y} {x} {y} 900"); time.sleep(2); tap("Salvar em Assistir mais tarde", wait=1.5)
        sh("input swipe 540 420 540 1500 350"); time.sleep(1.5)
        sh(f"input tap {x} {y}"); time.sleep(2.5); tap("Assistir", wait=3); back(); time.sleep(2)
    rec.wait(timeout=60); subprocess.run(["adb", "pull", "/sdcard/g.mp4", f"{OUT}/gestos.mp4"])
@step
def final():
    """the shrunk version, with real public content (no account)"""
    P = "app.lumen.tube"
    sh(f"am force-stop {PKG}")
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {P}").strip().splitlines()[-1]
    say("abrindo", act, sh(f"am start -n {act}")); time.sleep(8); shot("20-final-0")
    sh("input tap 930 2300"); time.sleep(12)
    time.sleep(8); shot("20-final-inicio")
    if tap("Assistir ", exact=False, wait=12): shot("20-final-capa"); tap("Assistir", wait=10); shot("20-final-video"); back()
    for t in ("Inscrições", "Downloads", "Explorar", "Eu"): tap(t, n=-1, wait=5); shot("20-final-" + t.lower().replace("ç", "c").replace("õ", "o"))
    tap("Ajustes"); shot("20-final-ajustes"); tap("Avançado", wait=3); shot("20-final-avancado"); back()
    tap("Explorar", n=-1, wait=2); tap("Pesquisar no Lumen…"); sh("input text musica"); time.sleep(8); shot("20-final-busca")
    say("processo vivo:", sh(f"pidof {P}").strip() or "NAO")
@step
def provas2():
    start("cheio"); PAUSE = "input tap 260 1262"
    tap("Explorar", n=-1, wait=2); tap("Pesquisar no Lumen…", wait=1); sh("input text game"); time.sleep(3); sh("input text play"); time.sleep(3); shot("33-busca-digitando")
    sh("input keyevent 66"); time.sleep(3); shot("33-busca-lista")
    tap("Limpar busca", wait=2); shot("33-busca-historico"); back(); time.sleep(1)
    tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=4)
    sh(PAUSE); time.sleep(1)
    rec = subprocess.Popen(["adb", "shell", "screenrecord --bit-rate 3000000 --time-limit 32 /sdcard/f.mp4"]); time.sleep(1)
    sh("input tap 250 260"); time.sleep(.4); sh("input tap 972 604"); time.sleep(4); shot("36-tela-cheia")
    sh("(input tap 1900 540 &); sleep 0.12; input tap 1900 540"); shot("36-dois-toques"); time.sleep(2)
    subprocess.Popen(["adb", "shell", "input swipe 500 850 500 300 2500"]); time.sleep(1.6); shot("36-brilho"); time.sleep(3)
    subprocess.Popen(["adb", "shell", "input swipe 1900 850 1900 300 2500"]); time.sleep(1.6); shot("36-volume"); time.sleep(3)
    rec.wait(timeout=60); subprocess.run(["adb", "pull", "/sdcard/f.mp4", f"{OUT}/tela-cheia.mp4"])
    back(); time.sleep(3); shot("36-voltou"); sh(PAUSE); time.sleep(1)
    tap("Ajustes do vídeo", wait=1.5); tap("Janela flutuante", wait=4); shot("37-pip"); sh("input keyevent 3"); time.sleep(3); shot("37-pip-inicio")

@step
def barra():
    start("cheio"); tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=4); sh("input tap 260 1262"); time.sleep(1)
    sh("input tap 250 260"); time.sleep(.7); shot("50-uma-barra"); sh("input tap 972 645"); time.sleep(3); shot("50-tela-cheia"); sh("input tap 1100 300"); time.sleep(.8); shot("50-tela-cheia-controles")
@step
def listas():
    start("cheio"); tap("Eu", n=-1, wait=2); tap("Suas playlists", wait=.4); shot("51-playlists-buscando"); time.sleep(2); shot("51-playlists"); tap("Louvores", wait=2); shot("51-playlist-aberta")
def big(name):
    """the picture must reach the right side of the 16:9 area"""
    from PIL import Image
    shot(name); im = Image.open(f"{OUT}/{name}.png").convert("RGB")
    pts = [im.getpixel((x, y)) for x in (60, 540, 1000) for y in (260, 640)]
    say("IMAGEM GRANDE", name, "ok" if all(max(p) > 45 for p in pts) else f"PEQUENA {pts}")
@step
def tamanho():
    start("cheio"); tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=5); big("52-antes")
    for i, w in enumerate((.3, .8, 1.5, .15, 2.5, .5)):
        sh("input keyevent 4"); time.sleep(w + .5)
        if i == 2: shot("52-mini")
        sh("input tap 500 2000"); time.sleep(2.2); big(f"52-volta-{i}")
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {PKG}").strip().splitlines()[-1]
    for i, w in enumerate((3, 1.2, 5)):
        sh("input keyevent 3"); time.sleep(w)
        if i == 0: shot("52-flutuante")
        sh(f"am start -n {act}"); time.sleep(3); big(f"52-pip-{i}")
    for i in range(2):
        sh("input tap 250 260"); time.sleep(.5); sh("input tap 972 645"); time.sleep(3); sh("input keyevent 4"); time.sleep(3); big(f"52-cheia-{i}")
@step
def novas():
    start("cheio"); tap("Mandar pra TV", wait=2.5); shot("60-tv-vazio"); sh("input text 12345"); time.sleep(1); shot("60-tv-digitando"); sh("input text 6789012"); time.sleep(4); shot("60-tv-erro"); back(); time.sleep(.6); back(); time.sleep(1)
    tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=4); sh("input tap 260 1262"); time.sleep(1)
    sh("input tap 250 260"); time.sleep(.7); shot("61-pagina"); time.sleep(3.5); sh("input tap 250 260"); time.sleep(.5); sh("input tap 994 607"); time.sleep(5); shot("61-cheia-limpa")
    show = lambda: (sh("input tap 1100 200"), time.sleep(.5))
    show(); shot("61-cheia"); time.sleep(4)
    sizes = {"velocidade": (0, 0)}
    show(); d = nodes_fast(); 
    for name, label in (("velocidade", "Velocidade"), ("opcoes", "Opções do player"), ("fila", "Fila")):
        b = d.get(label)
        if not b: say("  SEM", label, list(d)[:20]); continue
        time.sleep(3.5); show(); sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(1.6); shot("61-" + name); back(); time.sleep(.6)
    b = d.get("Travar a tela")
    if b: show(); sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(.6); shot("61-travada"); sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(.6)
    back(); time.sleep(2.5); shot("61-voltou"); sh("input tap 250 260"); time.sleep(.5); sh("input tap 130 607"); time.sleep(1.6); shot("62-capitulos"); back()
@step
def volta():
    """Android closes the screen while the user is away and builds it again on the way back"""
    start("cheio"); tap("Início", n=-1, wait=2); swipe(700); tap("Assistir ", exact=False, wait=4); tap("Assistir", wait=4); sh("input tap 260 1262"); time.sleep(1)
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {PKG}").strip().splitlines()[-1]
    sh("settings put global always_finish_activities 1"); time.sleep(1)
    sh("input keyevent 3"); time.sleep(3); sh(f"am start -n {act} --es tubio_demo cheio"); time.sleep(5); shot("73-volta-pagina")
    sh("input keyevent 4"); time.sleep(1.5); shot("73-mini-antes"); tap("Inscrições", n=-1, wait=2)
    sh("input keyevent 3"); time.sleep(3); sh(f"am start -n {act} --es tubio_demo cheio"); time.sleep(5); shot("73-volta-mini")
    sh("input tap 500 2000"); time.sleep(2); shot("73-volta-abre")
    sh("settings put global always_finish_activities 0")
@step
def shorts():
    start("cheio"); 
    for i in range(6):
        b = find("Shorts")
        if b and 300 < b[1] < 1500: break
        swipe(700)
    b = find("Shorts"); sh(f"input tap 250 {b[3]+300}"); time.sleep(1.2); shot("70-shorts-abrindo"); time.sleep(3.5); shot("70-shorts-tocando")
    sh("input tap 976 1302"); time.sleep(.6); shot("70-shorts-curtir"); sh("input tap 450 1000"); time.sleep(.8); shot("70-shorts-pausado"); sh("input tap 450 1000"); time.sleep(.5)
    open("prints/shorts-log.txt", "w").close(); lg = subprocess.Popen("adb logcat -v time > prints/shorts-log.txt", shell=True); time.sleep(1)
    for i in range(2): sh("input swipe 500 1700 500 900 300"); time.sleep(3.5); shot(f"70-shorts-{i+2}")
    sh("input swipe 500 700 500 1500 300"); time.sleep(3); shot("70-shorts-voltou")
    for i in range(5): sh("input swipe 500 1700 500 700 250"); time.sleep(1.5)
    shot("70-shorts-fim"); sh("input tap 104 216"); time.sleep(2.5); shot("70-shorts-saiu")
@step
def folhas():
    start("cheio"); tap("Eu", n=-1, wait=2); tap("Vídeos curtidos", wait=2); shot("71-curtidos"); back(); tap("Suas playlists", wait=3); shot("71-assistir-depois"); tap("Louvores", wait=2); shot("71-playlist"); tap("Tocar tudo", exact=False, wait=5); shot("71-tocar-tudo"); swipe(500, y=1700); shot("71-a-seguir"); back()
    tap("Eu", n=-1, wait=2); tap("Ajustes", wait=1.5); tap("Avançado", wait=3); shot("72-avancado")
    names = ("Appearance", "Player", "Audio and video", "Account", "General", "Backup and restore", "SponsorBlock", "Notifications")
    for n in names:
        if tap(n, wait=2): shot("72-" + n.lower().replace(" ", "-")); 
        if n == "Player": swipe(900); shot("72-player-2")
        if n == "Audio and video":
            b = find("Default resolution", exact=False)
        back()
def run_tabs(pkg, extra="", rounds=6):
    """leaves every screen in the middle of loading (tab positions are fixed on this emulator)"""
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {pkg}").strip().splitlines()[-1]
    xs = [207, 371, 535, 700, 898]; dead = 0
    for k in range(rounds):
        sh(f"am force-stop {pkg}"); sh(f"am start -n {act} {extra}"); time.sleep(1.6 + k * .35); pid = sh(f"pidof {pkg}").strip()
        for t in (1, 0, 3, 0, 4, 0, 2, 3, 1, 0): sh(f"input tap {xs[t]} 2213"); time.sleep(.12 + .2 * (k % 4))
        time.sleep(3); now = sh(f"pidof {pkg}").strip()
        if not pid or now != pid: dead += 1
    say("TROCA DE ABAS", pkg, "quedas:", dead)
def run_monkey(pkg, extra=""):
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {pkg}").strip().splitlines()[-1]
    for seed in (7, 23, 55):
        sh(f"am force-stop {pkg}"); sh(f"am start -n {act} {extra}"); time.sleep(5)
        r = subprocess.run(["adb", "shell", f"monkey -p {pkg} -s {seed} --throttle 90 --pct-syskeys 0 --pct-appswitch 2 --pct-touch 55 --pct-motion 30 --ignore-timeouts -v 700"], capture_output=True, text=True, timeout=150)
        t = r.stdout + r.stderr; say("MACACO", pkg, seed, "QUEDA" if "CRASH" in t else "ok", (re.findall(r"// Long Msg.*", t) or [""])[0])
@step
def abas(): run_tabs(PKG, "--es tubio_demo cheio"); shot("40-abas")
@step
def macaco(): run_monkey(PKG, "--es tubio_demo cheio"); shot("40-macaco")
@step
def abasfinal():
    P = "app.lumen.tube"; sh(f"am force-stop {PKG}")
    act = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {P}").strip().splitlines()[-1]
    sh(f"am start -n {act}"); time.sleep(8); sh("input tap 930 2300"); time.sleep(4)
    run_tabs(P); shot("41-abas-final"); run_monkey(P); shot("41-macaco-final")

@step
def proxima():
    start("cheio", 8)
    if not find("Início da Música"): pill(-320); time.sleep(3)
    tap("Rito Riba — sessão acústica", wait=4); tap("Próxima", wait=3); shot("95-proxima"); sh("input tap 640 230"); time.sleep(1.5); shot("95-clipe"); sh("input tap 965 2085"); time.sleep(3); shot("95-deitado"); back(); time.sleep(2); shot("95-em-pe")
    sh("input keyevent 4"); time.sleep(1.5); shot("95-mini"); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("95-notificacao"); sh("cmd statusbar collapse")
@step
def canal():
    start("cheio", 8)
    if find("Início da Música"): pill(-320); time.sleep(3)
    tap("Inscrições", n=-1, wait=3)
    for i in range(10): swipe(1700, y=2000)
    tap("Play DMF", wait=3); shot("91-canal"); swipe(1300); shot("91-canal-2")
def pill(dx): sh(f"input swipe {420 if dx < 0 else 200} 2213 {420 + dx if dx < 0 else 200 + dx} 2213 260")
@step
def musica():
    start("cheio", 8); shot("80-video"); pill(-320); time.sleep(.5); shot("80-troca"); time.sleep(2.5); shot("80-inicio")
    for i in range(4): swipe(1200); shot(f"80-inicio-{i+2}")
    for i in range(6): swipe(-1700, y=500)
    tap("Rito Riba — sessão acústica", wait=4); shot("81-player"); tap("Letra", wait=5); shot("81-letra"); tap("Letra", wait=1)
    tap("Curtir neste celular", wait=1); shot("81-curtida"); tap("Mais opções", wait=1.5); shot("81-opcoes"); back()
    tap("Clipe", wait=1.2); shot("82-clipe"); time.sleep(4); shot("82-clipe-limpo"); sh("input tap 540 900"); time.sleep(.6); shot("82-clipe-volta"); sh("input tap 540 900"); time.sleep(.4); sh("input tap 540 900"); time.sleep(.3); sh("input tap 965 2085"); time.sleep(2.5); shot("82-clipe-deitado"); back(); time.sleep(1.5)
    sh("input tap 540 900"); time.sleep(.4); sh("input tap 440 230"); time.sleep(1.5); shot("82-de-volta")
    tap("Fila", wait=1.5); shot("83-fila"); tap("Adicionar música à fila…", wait=1); sh("input text dai"); time.sleep(3); shot("83-fila-busca"); back(); back(); time.sleep(1)
    swipe(1500, y=2250); tap("Fechar a fila", wait=1)
    tap("Aleatório", wait=.8); tap("Repetir", wait=.5); tap("Repetir", wait=.8); shot("81-aleatorio"); tap("Fechar o player", wait=1.5); shot("84-mini")
@step
def telasmusica():
    start("cheio", 8); shot("85-abriu-no-modo"); tap("Buscar música", n=-1, wait=2); shot("85-buscar"); tap("Músicas, álbuns, artistas…", wait=1); sh("input text tips"); time.sleep(3); shot("85-busca"); back()
    tap("Tips Official", wait=2.5); shot("86-artista"); swipe(1200); shot("86-artista-2"); swipe(1200); shot("86-artista-3"); tap("Seguir", wait=1); back()
    tap("Biblioteca", n=-1, wait=2.5); shot("87-biblioteca"); swipe(1500); shot("87-biblioteca-2"); swipe(1800); swipe(1800); shot("87-biblioteca-ajustes"); swipe(-3000, y=500); swipe(-3000, y=500); swipe(-3000, y=500)
    tap("Pagodin", exact=False, wait=2.5); shot("88-playlist"); swipe(1300); shot("88-playlist-2"); back()
    tap("Álbuns", wait=1.5); tap("Abrir ", exact=False, wait=2.5); shot("88-album"); swipe(1000); shot("88-album-2"); tap("Tocar", wait=3); shot("88-album-tocando"); back(); time.sleep(1); shot("88-album-mini"); back()
    tap("Nova playlist", wait=1.5); shot("89-nova-playlist"); sh("input text Treino"); tap("Salvar", wait=1.5); shot("89-criada")
    pill(-320); time.sleep(3); shot("89-voltou-video"); pill(-320); time.sleep(3); shot("89-voltou-musica")
@step
def regressao():
    start("cheio", 8); modo(0)
    shot("90-inicio"); swipe(900); tap("Assistir ", exact=False, wait=3); shot("90-video"); back(); time.sleep(1.5); tap("Eu, sua conta", n=-1, wait=2); shot("90-eu")
    tap("Suas playlists", wait=3); shot("90-playlists"); tap("Assistir depois", n=0, wait=3); shot("90-assistir-depois"); back(); tap("Ajustes", wait=1.5); shot("90-ajustes"); tap("Configurações do Vibe", wait=2); shot("90-config"); back()
    tap("Downloads", n=-1, wait=2); shot("90-baixados")
    tap("Inscrições", n=-1, wait=3)
    for i in range(10): swipe(1700, y=2000)
    tap("Play DMF", wait=3); shot("91-canal"); swipe(1300); shot("91-canal-2"); swipe(1200); shot("91-canal-3")

def modo(i):
    """0 Vídeo, 1 Música, 2 Podcast"""
    for _ in range(4):
        l = nodes(); t = [x for x, d, b in l]; ds = [d for x, d, b in l]
        now = 0 if "Inscrições" in ds else 1 if any(x in t for x in ("Boa tarde", "Bom dia", "Boa noite")) else 2
        if now == i: return
        pill(-320); time.sleep(3)
    say("  MODO ERRADO", i)
@step
def vmusica():
    start("cheio", 8); shot("a0-video"); pill(-320); time.sleep(3); shot("a1-inicio")
    for i in range(3): swipe(1200); shot(f"a1-inicio-{i+2}")
    for i in range(6): swipe(-1700, y=500)
    tap("Lançamentos dos artistas que você segue", wait=1.5); shot("a1-sino"); tap("Lançamentos dos artistas que você segue", wait=1)
    tap("Explorar", n=-1, wait=2); shot("a2-explorar"); tap("Festa", wait=2.5); shot("a2-clima"); back()
    tap("Biblioteca", n=-1, wait=2.5); shot("a3-biblioteca"); swipe(1200); shot("a3-biblioteca-2"); swipe(1200); shot("a3-biblioteca-3")
    for i in range(3): swipe(-1700, y=500)
    tap("Abrir sua retrospectiva", wait=2); shot("a4-retro"); back(); tap("Downloads", wait=2.5); shot("a4-downloads"); back()
    tap("Pesquisar", n=-1, wait=2); shot("a5-pesquisar"); tap("Buscar qualquer música", wait=1); sh("input text tips"); time.sleep(3); shot("a5-busca"); back(); time.sleep(1); tap("Tips Official", wait=2.5); shot("a6-artista"); tap("Seguir", wait=1.5); shot("a6-seguindo"); swipe(1200); shot("a6-artista-2"); back()
@step
def vplayer():
    start("cheio", 8); modo(1); swipe(500)
    tap("Rito Riba — sessão acústica", exact=False, wait=5); shot("b1-player"); tap("Mais opções do player", wait=1.5); shot("b1-menu"); tap("Letra", wait=6); shot("b1-letra"); back()
    tap("Mais opções do player", wait=1.5); tap("A seguir", wait=2); shot("b2-fila"); sh("input swipe 540 2000 540 1500 400"); time.sleep(1); shot("b2-fila-2"); back(); time.sleep(1)
    sh("input tap 540 700"); time.sleep(1); shot("b3-so-a-arte"); sh("input tap 540 700"); time.sleep(1)
    sh("input swipe 800 700 250 700 200"); time.sleep(3); shot("b4-deslizou"); tap("Curtir neste celular", wait=1); tap("Repetir: desligado", wait=1)
    tap("Clipe", wait=2.5); shot("b5-clipe"); tap("Girar o clipe", wait=3); shot("b5-deitado"); back(); time.sleep(2); shot("b5-em-pe"); tap("Tocar ou pausar", wait=1); tap("Fechar o player", wait=2); shot("b6-mini")
    sh("cmd statusbar expand-notifications"); time.sleep(2); shot("b6-notificacao"); sh("cmd statusbar collapse"); time.sleep(1)
    tap("Eu, sua conta", wait=2); shot("b7-conta"); tap("Configurações", n=-1, wait=2); shot("b8-config"); swipe(1300); shot("b8-config-2"); swipe(1300); shot("b8-config-3")
    for i in range(3): swipe(-1700, y=500)
    tap("Equalizador", wait=2); shot("b9-eq"); tap("Grave forte", wait=1); shot("b9-eq-2"); back(); back(); tap("Widget na tela inicial", wait=2); shot("b9-widget"); tap("Colocar na tela inicial", wait=3); shot("b9-widget-2"); back()
@step
def vpod():
    start("cheio", 8); modo(2); shot("c1-inicio"); swipe(1100); shot("c1-inicio-2")
    for i in range(3): swipe(-1700, y=500)
    tap("Explorar", n=-1, wait=2); shot("c2-explorar"); tap("Comédia", wait=3); shot("c2-categoria"); tap("Abrir Conversa Aberta", wait=3); shot("c3-programa"); tap("Seguir", wait=1.5); swipe(700); shot("c3-seguindo"); swipe(-900, y=700)
    tap("Ouvir o mais novo", wait=4); shot("c4-player"); tap("1,5x", wait=1); tap("Ver os capítulos", wait=1); tap("Dormir", wait=1); swipe(1000); shot("c4-player-2"); back(); time.sleep(1.5); shot("c4-mini")
    tap("Biblioteca", n=-1, wait=2.5); shot("c5-biblioteca"); swipe(1300); shot("c5-biblioteca-2"); tap("Pesquisar", n=-1, wait=2); shot("c6-pesquisar")
@step
def vbranca():
    start("cheio", 8); modo(1); tap("Mudar para o tema branco", wait=7); shot("d1-inicio"); swipe(700); tap("Tocar ", exact=False, n=2, wait=4); shot("d2-player"); sh("input tap 540 2044"); time.sleep(1.5); tap("Mais opções do player", wait=1.5); shot("d2-menu"); back(); back(); time.sleep(1.5)
    tap("Biblioteca", n=-1, wait=2.5); shot("d3-biblioteca"); pill(-320); time.sleep(3); shot("d4-podcast"); pill(-320); time.sleep(3); shot("d5-video"); swipe(900); shot("d5-video-2"); tap("Assistir ", exact=False, wait=3); shot("d6-tela-video"); tap("Assistir", wait=4); shot("d6-tocando"); swipe(700, y=1900); shot("d6-tocando-2"); back(); time.sleep(1.5); shot("d7-mini"); tap("Eu, sua conta", wait=2); shot("d8-eu"); tap("Ajustes", wait=1.5); shot("d8-ajustes"); tap("Avançado", wait=3); shot("d8-avancado"); back(); time.sleep(1); tap("Downloads", n=-1, wait=2.5); shot("d9-downloads"); tap("Início", n=-1, wait=2); tap("Mudar para o tema AMOLED", wait=6); shot("d9-voltou")

def link(t): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{t}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(5)
def vivo(o):
    p = sh(f"pidof {PKG}").strip(); f = sh("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -1"); say("VIVO", o, "ok" if p and PKG in f else "SAIU " + f)
@step
def navega():
    """the way that froze it: Música, back to Vídeo, Eu, Configurações, voltar, Início"""
    start("cheio", 8); modo(1); modo(0)
    tap("Eu, sua conta", wait=2); shot("e1-eu"); tap("Ajustes", wait=1.5); tap("Configurações do Vibe", wait=2); shot("e1-config"); back(); shot("e1-voltou"); vivo("voltou")
    tap("Início", n=-1, wait=2); shot("e1-inicio"); vivo("inicio video")
    for m in (1, 2, 0):
        modo(m)
        for t in ("Explorar", "Início", "Início", "Biblioteca" if m else "Downloads", "Início", "Pesquisar" if m else "Inscrições", "Início"): tap(t, n=-1, wait=1)
        vivo(f"modo {m}"); shot(f"e2-inicio-{m}")
        tap("Eu, sua conta", wait=1.5); tap("Início", n=-1, wait=1.5); shot(f"e2-da-conta-{m}"); vivo(f"conta {m}")
@step
def novo():
    start("cheio", 9); shot("f1-video"); swipe(1100); shot("f1-video-2"); 
    for i in range(9): swipe(1800, y=1900)
    shot("f1-video-fim")
    tap("Explorar", n=-1, wait=3); shot("f2-explorar"); b = find("Vídeo, música ou podcast…")
    if b: sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(1); sh("input text a"); time.sleep(1); sh("input text i"); time.sleep(4); shot("f2-busca"); back(); swipe(1300); shot("f2-busca-2")
    modo(1); shot("f3-musica"); tap("Pesquisar", n=-1, wait=2); tap("Música, vídeo ou podcast", wait=1); sh("input text ti"); time.sleep(4); back(); swipe(1000); shot("f3-busca")
    link("https://music.youtube.com/watch?v=demom000001"); sh("input keyevent 127"); time.sleep(1.5)
    tap("Mais opções do player", wait=1.5); tap("Letra", wait=2.5); shot("f4-letra"); tap("Traduzir a letra", wait=3); shot("f4-traduzindo"); time.sleep(45); shot("f4-traduzida"); sh("input keyevent 126"); time.sleep(6); shot("f4-traduzida-2"); sh("input keyevent 127"); time.sleep(1)
    back(); back(); time.sleep(1.5); shot("f5-mini"); modo(1); tap("Baixar", n=0, wait=1); shot("f5-baixar"); modo(2); shot("f5-podcast")
    for i in range(3): swipe(500); shot(f"f5-podcast-{i+2}")
    for i in range(9): swipe(1800, y=1900)
    shot("f5-fim"); tap("Pesquisar", n=-1, wait=2); shot("f5-pesquisar")
@step
def extras():
    start("cheio", 9); modo(1); tap("Eu, sua conta", wait=2); shot("g1-conta"); tap("Modo carro", wait=2); shot("g2-carro"); tap("Recentes", wait=3); shot("g2-carro-toca")
    subprocess.run(["adb", "emu", "sensor", "set", "acceleration", "9.8:0:0"]); sh("settings put system accelerometer_rotation 1"); time.sleep(3); shot("g2-carro-deitado"); subprocess.run(["adb", "emu", "sensor", "set", "acceleration", "0:9.8:0"]); time.sleep(3); tap("Sair do modo carro", wait=2); shot("g2-saiu"); sh("input keyevent 127"); time.sleep(1.5)
    tap("Configurações", n=-1, wait=2)
    for i in range(6):
        if find("Testar aviso") and find("Conferir com o app fechado"): break
        swipe(900)
    shot("g3-avisos"); tap("Testar aviso", wait=2); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("g3-notificacao"); sh("cmd statusbar collapse"); time.sleep(1); tap("Conferir com o app fechado", wait=1.5); shot("g3-segundo-plano"); back()
    sh(f"pm revoke {PKG} android.permission.POST_NOTIFICATIONS"); time.sleep(2); start("cheio", 8); shot("g4-abriu"); say([d or t for t, d, b in nodes()][:25]); modo(0); say([d or t for t, d, b in nodes()][:40]); tap("Notificações", wait=2); shot("g4-sino"); back(); time.sleep(1); shot("g4-pede"); tap("Permitir avisos", wait=2); shot("g4-sistema"); tap("Allow", wait=1); back()
    lk = lambda t: (sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{t}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"), time.sleep(5))
    lk("Olha isso https://music.youtube.com/watch?v=demom000001"); shot("g5-link-musica"); lk("https://youtu.be/demo0000003?si=x"); shot("g5-link-video"); lk("de novo https://music.youtube.com/watch?v=demom000001"); shot("g5-link-repetido"); vivo("links")

@step
def pac5():
    start("cheio", 12)
    lk = lambda t: (sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{t}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"), time.sleep(6))
    lk("https://youtu.be/demo0000099"); shot("j1-ingles"); time.sleep(60); shot("j1-traduzido"); sh("input tap 540 651"); time.sleep(1); sh("input tap 540 300"); time.sleep(1.2); sh("input tap 165 651"); time.sleep(2); shot("j1-capitulos"); back(); swipe(500, y=1900); shot("j1-descricao"); swipe(-900, y=1000); sh("input tap 400 860"); time.sleep(1); shot("j1-original"); back(); time.sleep(1)
    lk("https://music.youtube.com/watch?v=demom000001"); sh("input keyevent 127"); time.sleep(2); tap("Mais opções do player", wait=1.5); tap("Modo festa", wait=2); shot("j2-festa"); tap("Começar a festa", wait=3)
    l = next((t or d for t, d, b in nodes() if ":87" in (t or d)), ""); say("FESTA", l)
    if l:
        port = l.split(":")[1].split("/")[0]; subprocess.run(["adb", "forward", f"tcp:{port}", f"tcp:{port}"]); base = f"http://127.0.0.1:{port}/" + l.split("/")[1]
        import urllib.request as u, urllib.error, json
        def get(x, post=False, h={}):
            try: return u.urlopen(u.Request(x, data=b"" if post else None, headers=h), timeout=25).read().decode()
            except urllib.error.HTTPError as e: return f"HTTP {e.code}"
            except Exception as e: return repr(e)
        say("PAGINA", len(get(base))); say("SEM CHAVE", get(f"http://127.0.0.1:{port}/estado")); say("ESTADO", get(base + "/estado")[:500]); b = get(base + "/busca?q=tips"); say("BUSCA", b[:400])
        try: ident = json.loads(b)[0]["id"]
        except Exception: ident = ""
        say("INVENTADA", get(base + "/entrar?id=aaaaaaaaaaa&n=Ana", True)); time.sleep(2); say("OUTRO SITE", get(base + f"/entrar?id={ident}&n=Ana", True, {"Origin": "http://mau.example"})); time.sleep(2)
        say("ENTROU", get(base + f"/entrar?id={ident}&n=Ana", True)); shot("h4-entrou"); time.sleep(2); say("DE NOVO", get(base + f"/entrar?id={ident}&n=Ana", True)); say("ESTADO", get(base + "/estado")[:700]); time.sleep(3); shot("h4-quem")
        tap("Encerrar", wait=2); say("ENCERRADA", get(base)[:80])
    back(); modo(1); tap("Eu, sua conta", wait=2); shot("h5-conta"); tap("Configurações", n=-1, wait=2)
    for i in range(6):
        if find("Vídeos em português"): break
        swipe(900)
    shot("h5-traducao"); back(); modo(2); shot("h6-podcast"); vivo("fim")
@step
def real5():
    """public feed, without demo: real pictures of the channels, translated title, live error"""
    sh(f"am force-stop {PKG}"); sh(f"am start -n {PKG}/com.github.libretube.ui.activities.MainActivity"); time.sleep(25); shot("i1-feed"); swipe(1200); time.sleep(6); shot("i1-feed-2")
    sh(f"am start -a android.intent.action.VIEW -d 'https://www.youtube.com/watch?v=jNQXAC9IVRw' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(25); shot("i2-video"); time.sleep(20); shot("i2-video-2"); vivo("real")

@step
def pac6():
    """messy description in English and the live error with the hidden copy"""
    start("cheio", 10)
    lk = lambda t: (sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{t}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"), time.sleep(6))
    lk("https://youtu.be/demo0000099"); time.sleep(60); shot("k1-traduzido"); swipe(700, y=1900); shot("k1-desc"); sh("input tap 150 1690"); time.sleep(1.5); shot("k1-aberta"); sh("input tap 150 1750"); time.sleep(1.5); shot("k1-aberta-b"); swipe(600, y=1900); shot("k1-aberta-2")
    sh(f"am force-stop {PKG}"); time.sleep(1); sh(f"am start -n {PKG}/com.github.libretube.ui.activities.MainActivity"); time.sleep(20)
    sh(f"am start -a android.intent.action.VIEW -d 'https://www.youtube.com/watch?v=jNQXAC9IVRw' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(25); shot("k2-erro")
    sh("input swipe 540 560 540 560 1200"); time.sleep(1); shot("k2-copiado")
    vivo("pac6")

@step
def pac7():
    """live stream piece by piece from the pretend server; screen off and on; next one with the app hidden"""
    start("cheio", 10)
    lk = lambda t: (sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{t}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"), time.sleep(6))
    lk("https://youtu.be/demo0000098"); shot("l1-capa"); tap("Assistir", wait=6) if find("Assistir") else sh("input tap 390 1320"); time.sleep(8); shot("l1-toca"); time.sleep(6); shot("l1-toca-2"); time.sleep(40); shot("l1-1min")
    sh("input keyevent 26"); time.sleep(12); sh("input keyevent 26"); sh("wm dismiss-keyguard"); time.sleep(6); shot("l2-tela-voltou"); time.sleep(4); shot("l2-tela-voltou-2")
    sh("input keyevent 3"); time.sleep(8); sh(f"am start -n {PKG}/com.github.libretube.Default"); time.sleep(5); shot("l3-voltou")
    sh("input keyevent 127"); time.sleep(8); shot("l4-pausa"); sh("input keyevent 126"); time.sleep(6); shot("l4-continua"); vivo("ao vivo")
    print(open("/tmp/live.log").read()[-3500:], file=log, flush=True)

def cheia(nome):
    """is there anything on the screen above the bar?"""
    from PIL import Image
    import io
    b = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
    i = Image.open(io.BytesIO(b)).convert("L"); w, h = i.size; c = i.crop((0, int(h * .07), w, int(h * .75))).resize((60, 90)); lo, hi = c.getextrema()
    ok = hi - lo > 25
    if not ok: i.save(f"{OUT}/vazia-{nome}.png")
    return ok
def mexe(*m): sh("; ".join(f"input motionevent {k} {x} {y}; sleep 0.05" for k, x, y in m))
@step
def pac8():
    """back gestures finished, given up half way and interrupted by a tab, in the three modes; every screen must have something on it"""
    say(sh("getprop ro.build.version.sdk"), sh("cmd overlay enable com.android.internal.systemui.navbar.gestural; settings put secure navigation_mode 2; cmd overlay list | grep navbar | head"))
    time.sleep(3); start("cheio", 12); bad = 0; tot = 0
    TX = (183, 359, 535, 711, 922); Y = 2213
    def desiste(): mexe(("DOWN", 2, 1200), ("MOVE", 60, 1200), ("MOVE", 200, 1200), ("MOVE", 420, 1200), ("MOVE", 200, 1200), ("MOVE", 20, 1200), ("MOVE", 4, 1200), ("UP", 4, 1200))
    def volta(): mexe(("DOWN", 2, 1200), ("MOVE", 60, 1200), ("MOVE", 220, 1200), ("MOVE", 420, 1200), ("UP", 420, 1200))
    def aba(x): sh(f"input tap {x} {Y}")
    def olha(o):
        nonlocal bad, tot
        time.sleep(1.6); tot += 1
        if not cheia(f"{tot:02d}"): bad += 1; say("VAZIA", tot, o)
    for modo_ in range(3):
        for k in range(3):
            for x in TX[1:]:
                aba(x); time.sleep(.7); desiste(); olha(f"m{modo_} desiste {x}")
                volta(); olha(f"m{modo_} volta {x}")
                aba(x); time.sleep(.7)
                # a tab in the middle of the gesture
                sh(f"input motionevent DOWN 2 1200; input motionevent MOVE 80 1200; input motionevent MOVE 300 1200; input keyevent 4; input motionevent UP 300 1200"); olha(f"m{modo_} meio {x}")
                aba(TX[0]); olha(f"m{modo_} inicio")
                volta(); aba(x); olha(f"m{modo_} volta+aba {x}")
                f = sh("dumpsys activity activities | grep -E 'topResumedActivity' | head -1")
                if PKG not in f: sh(f"am start -n {PKG}/com.github.libretube.Default"); time.sleep(4); olha("reabriu")
        pill(-320); time.sleep(3)
    say("TELAS", tot, "VAZIAS", bad); shot("m-fim"); say(sh(f"dumpsys activity {PKG} | grep -E 'mTransitioningOp|Added Fragments|#[0-9]: .*Fragment|mStateSaved' | head -60"))

@step
def pac9():
    """the system closes the app behind and it comes back; and the screen built again by a change of the phone"""
    start("cheio", 12); tot = bad = 0
    TX = (183, 359, 535, 711, 922); Y = 2213
    def olha(o, w=5):
        nonlocal tot, bad
        time.sleep(w); tot += 1
        if not cheia(f"r{tot:02d}"):
            bad += 1; say("VAZIA", tot, o)
            if bad <= 3: say(sh(f"dumpsys activity {PKG} | grep -vE 'Looper|Message' | grep -E 'Fragment|mCurState|mView=|mContainer|visibility' | head -70")); say(subprocess.run(["adb", "logcat", "-d", "-t", "400"], capture_output=True, text=True).stdout[-3000:])
        else: say("ok", tot, o)
    def morre(o):
        sh("input keyevent 3"); time.sleep(3); a = sh(f"pidof {PKG}").strip(); sh(f"am kill {PKG}"); time.sleep(2); b = sh(f"pidof {PKG}").strip()
        if b: sh(f"run-as {PKG} kill -9 {b}"); time.sleep(1.5); b = sh(f"pidof {PKG}").strip()
        say("morreu" if not b else "NAO MORREU", a, b); sh(f"am start -n {PKG}/com.github.libretube.Default -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"); olha("volta " + o, 9)
        for x in TX[1:4] + (TX[0],): sh(f"input tap {x} {Y}"); olha(f"  aba {x} depois de {o}", 2)
    for m in range(3):
        for x in (TX[0], TX[1], TX[3], TX[4]): sh(f"input tap {x} {Y}"); time.sleep(2); morre(f"modo {m} aba {x}")
        pill(-320); time.sleep(3)
    modo(1); sh("input tap 200 1240"); time.sleep(6); morre("player da musica aberto"); sh("input keyevent 127")
    for n, on, off in (("tema do sistema", "cmd uimode night no", "cmd uimode night yes"), ("letra maior", "settings put system font_scale 1.15", "settings put system font_scale 1.0"), ("deitado", "settings put system accelerometer_rotation 0; settings put system user_rotation 1", "settings put system user_rotation 0"), ("densidade", "wm density 400", "wm density reset")):
        for m in range(3): sh(on); time.sleep(4); sh(off); olha(f"{n} {m}", 6); sh(f"input tap {TX[1]} {Y}"); olha(f"  aba depois de {n}", 2); sh("input keyevent 3"); time.sleep(1); sh(on); time.sleep(2); sh(off); time.sleep(1); sh(f"am start -n {PKG}/com.github.libretube.Default"); olha(f"{n} escondido {m}", 5); pill(-320); time.sleep(3)
    say("TELAS", tot, "VAZIAS", bad)

@step
def pac10():
    """random use for a long time, with the guard inside the app telling every time the screen is left empty"""
    start("cheio", 12); n = 0; t0 = time.time(); feitas = 0; falhas = 0
    def pega():
        x = sh(f"run-as {PKG} cat shared_prefs/{PKG}_preferences.xml | grep -A80 vibe_blank | head -90")
        return x if "tela vazia" in x else ""
    for r in range(80):
        if time.time() - t0 > 1500 or falhas > 5: break
        try:
            out = subprocess.run(["adb", "shell", f"monkey -p {PKG} -s {100 + r} --pct-touch 50 --pct-motion 30 --pct-nav 0 --pct-majornav 15 --pct-syskeys 0 --pct-appswitch 5 --pct-flip 0 --pct-anyevent 0 --pct-trackball 0 --pct-pinchzoom 0 --pct-rotation 0 --throttle 180 --ignore-timeouts -v 160"], capture_output=True, text=True, timeout=150).stdout
            if "CRASH" in out: say("QUEDA semente", 100 + r, [l for l in out.splitlines() if "CRASH" in l or "Msg" in l or "at com.github" in l][:6])
            sh("cmd statusbar collapse"); 
            if r % 3 == 2: sh("input keyevent 3"); time.sleep(2)
            f = sh("dumpsys activity activities | grep topResumedActivity | head -1")
            if "MainActivity" not in f and "Default" not in f: back(); sh(f"am start -n {PKG}/com.github.libretube.Default --es tubio_demo cheio")
            time.sleep(3.5); l = pega(); feitas += 1
            if l:
                n += 1; say("VAZIA semente", 100 + r); say(l[:7000] if n <= 4 else ""); shot(f"n-vazia-{r}"); sh(f"am force-stop {PKG}"); sh(f"run-as {PKG} sed -i '/name=.vibe_blank/,/<.string>/d' shared_prefs/{PKG}_preferences.xml"); start("cheio", 9)
                if n >= 5: break
        except Exception as e: falhas += 1; say("falhou rodada", r, repr(e)[:120]); time.sleep(8)
    say("RODADAS", feitas, "VAZIAS", n); shot("n-fim")

@step
def pac11():
    """the screen emptied on purpose, three ways, in the three modes: does it come back by itself?"""
    start("cheio", 12); bad = 0
    for m in range(3):
        for k in (1, 2, 3, 4):
            for x in (183, 359):
                sh(f"input tap {x} 2213"); time.sleep(2.5); sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_vazia {k}"); time.sleep(.6); a = cheia(f"q{m}{k}{x}"); time.sleep(9); b = cheia(f"z{m}{k}{x}")
                say("modo", m, "jeito", k, "aba", x, "logo depois:", "cheia" if a else "vazia", "| 9 s:", "CONSERTOU" if b else "CONTINUA VAZIA"); bad += not b
                for y in (359, 535, 183): sh(f"input tap {y} 2213"); time.sleep(1.8); bad += 0 if cheia(f"y{m}{k}{x}{y}") else (say("aba vazia depois", y) or 1)
        pill(-320); time.sleep(3)
    say("RUINS", bad); modo(1); sh("input tap 922 2213"); time.sleep(2); tap("Configurações", n=-1, wait=2.5); shot("q-config"); print(sh(f"run-as {PKG} cat shared_prefs/{PKG}_preferences.xml | grep -A60 vibe_blank | head -60"), file=log, flush=True); tap("A tela ficou vazia e o Vibe consertou", wait=1.5); shot("q-copiado")

@step
def pac12a():
    """the twenty screens of the approved drawing, in its order"""
    TX = (183, 359, 535, 711, 922)
    def aba(i, w=3): sh(f"input tap {TX[i]} 2213"); time.sleep(w)
    def rola(nome, n):
        for i in range(n): swipe(1200); shot(f"{nome}-{i+2}")
    start("cheio", 12)
    modo(0); aba(0); shot("n02-inicio"); rola("n02-inicio", 2)
    aba(1, 4); shot("n03-inscricoes")
    for i in range(9): swipe(1900, y=2000)
    shot("n03-inscricoes-2"); tap("Abrir Play DMF", wait=4) or tap("Abrir ", exact=False, wait=4); shot("n07-canal"); swipe(900); shot("n07-canal-2"); back()
    aba(2, 4); shot("n04-downloads"); tap("Vídeo, ", exact=False, wait=2); shot("n04-downloads-video")
    aba(3, 4); shot("n05-explorar"); rola("n05-explorar", 3)
    aba(0); swipe(700); tap("Assistir ", exact=False, wait=5); shot("n21-video"); tap("Mais opções", wait=2); shot("n21-video-mais"); back(); tap("Abrir descrição", wait=3); shot("n21-descricao"); back(); tap("Abrir comentários", wait=5); shot("n21-comentarios"); back(); swipe(1100); shot("n21-video-2"); swipe(-1100, y=700)
    tap("Assistir", wait=6); shot("n21-tocando"); back(); back(); time.sleep(2)

@step
def pac12c():
    TX = (183, 359, 535, 711, 922)
    def aba(i, w=3): sh(f"input tap {TX[i]} 2213"); time.sleep(w)
    def rola(nome, n):
        for i in range(n): swipe(1200); shot(f"{nome}-{i+2}")
    start("cheio", 10); modo(2); aba(0, 4); shot("n14-podcast-vazio"); aba(1); shot("n14-explorar"); tap("Comédia", wait=5); tap("Abrir Conversa Aberta", wait=4); shot("n15-programa"); tap("Seguir", wait=4)
    if find("Agora não"): tap("Agora não", wait=1)
    shot("n15-programa-2"); tap("Ouvir", wait=6); shot("n16-pplayer"); sh("input tap 540 1500"); time.sleep(1)
    b = find("Avançar 15 segundos")
    for i in range(8):
        if b: sh(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(.3)
    tap("Capítulos", wait=2); shot("n16-pplayer-2"); tap("Capítulos", wait=1); tap("Velocidade 1x", wait=1); tap("Timer", wait=2); shot("n16-timer"); back(); sh("input keyevent 127"); time.sleep(2); back(); time.sleep(1)
    aba(0, 4); shot("n14-podcast"); rola("n14-podcast", 2)
    aba(4, 4); shot("n17-eu"); swipe(1100); shot("n17-eu-2")
    tap("Histórico", wait=4); shot("n17-historico"); tap("Podcast", wait=2); shot("n17-historico-pod"); back(); swipe(-1500, y=600); tap("Configurações", wait=4); shot("n18-config"); rola("n18-config", 5); back()
    swipe(1100); tap("Extras", wait=4); shot("n19-extras"); tap("Grave", wait=2); swipe(700); shot("n19-extras-2"); tap("Timer pra dormir", wait=2); shot("n19-timer"); back(); back()
    swipe(-1500, y=600); tap("Avisos", wait=5); shot("n20-avisos"); tap("Agora não", wait=2); shot("n20-avisos-2"); tap("Marcar lidos", wait=2); shot("n20-avisos-3"); back()
    tap("Configurações", wait=3); tap("Tema Claro", wait=8); shot("b18-config"); back(); time.sleep(1); shot("b17-eu"); aba(0, 4); shot("b14-podcast"); modo(0); aba(0, 4); shot("b02-inicio"); swipe(700); tap("Assistir ", exact=False, wait=5); shot("b21-video"); back(); aba(2, 3); shot("b04-downloads"); modo(1); aba(2, 4); shot("b09-biblioteca")

@step
def pac12b():
    TX = (183, 359, 535, 711, 922)
    def aba(i, w=3): sh(f"input tap {TX[i]} 2213"); time.sleep(w)
    def rola(nome, n):
        for i in range(n): swipe(1200); shot(f"{nome}-{i+2}")
    start("cheio", 10); modo(1); aba(0, 4); shot("n08-musica"); rola("n08-musica", 2)
    aba(3, 4); shot("n06-busca"); sh("input tap 500 420"); time.sleep(1); sh("input text casa"); time.sleep(5); back(); shot("n06-busca-2"); swipe(1200); shot("n06-busca-3")
    aba(2, 4); shot("n09-biblioteca"); rola("n09-biblioteca", 2)
    for i in range(5): swipe(-1700, y=500)
    swipe(700); tap("Abrir Pagodin", wait=4); shot("n10-playlist"); back()
    tap("Abrir Sessão Acústica", wait=4); shot("n11-album"); swipe(1200); shot("n11-album-2"); back(); swipe(900); tap("Abrir Play DMF", wait=4) or tap("Abrir Rito Riba", wait=4); shot("n12-artista"); swipe(900); shot("n12-artista-2"); swipe(-1700, y=500); swipe(-1700, y=500)
    for t in ("Álbuns", "Clipes", "Sobre"): tap(t, wait=3); shot("n12-artista-" + t[:3].replace("Á", "A"))
    tap("Mais opções", wait=2); shot("n12-artista-mais"); back(); tap("Tocar", wait=5); shot("n13-mplayer"); tap("Clipe", wait=4); shot("n13-clipe"); tap("Música", wait=2); tap("Letra", wait=4); shot("n13-letra"); tap("Letra", wait=1); tap("A seguir", wait=3); shot("n13-fila"); tap("A seguir", wait=1); tap("Mais opções do player", wait=2); shot("n13-menu"); back(); sh("input keyevent 127"); time.sleep(2); back(); back(); aba(0, 4)

@step
def pac12d():
    """the light theme in the three modes, the bell row and the players"""
    TX = (183, 359, 535, 711, 922)
    def aba(i, w=3): sh(f"input tap {TX[i]} 2213"); time.sleep(w)
    start("cheio", 10); modo(0); aba(4, 4); shot("c17-eu-preto"); tap("Avisos", wait=4); shot("c20-avisos-preto"); back(); tap("Configurações", wait=4); tap("Tema Claro", wait=9); shot("c18-config")
    back(); time.sleep(1); shot("c17-eu"); aba(0, 4); shot("c02-inicio"); swipe(700); tap("Assistir ", exact=False, wait=5); shot("c21-video"); back(); aba(1, 3); shot("c03-inscricoes"); aba(2, 3); shot("c04-downloads"); aba(3, 3); shot("c05-explorar")
    aba(0); pill(-320); time.sleep(3); aba(0, 3); shot("c08-musica"); aba(2, 3); shot("c09-biblioteca"); swipe(700); tap("Abrir Pagodin", wait=4); shot("c10-playlist"); tap("Tocar tudo", wait=5); shot("c13-mplayer"); tap("Mais opções do player", wait=2); shot("c13-menu"); back(); tap("A seguir", wait=2); shot("c13-fila"); back(); sh("input keyevent 127"); time.sleep(1); back(); back()
    aba(0); pill(-320); time.sleep(3); aba(0, 3); shot("c14-podcast"); tap("Eu, sua conta", wait=3); swipe(1100); tap("Extras", wait=3); shot("c19-extras")

@step
def pod():
    """podcast downloads with the pretend site, starting from episodes left waiting by the phone's download manager"""
    import subprocess as sp
    log = open("/tmp/site.txt", "w"); sv = sp.Popen(["python3", "tools/podsite.py"], stdout=log, stderr=log); time.sleep(6)
    act = f"{PKG}/com.github.libretube.Default"; D = f"/sdcard/Android/data/{PKG}/files/podcasts"
    sh(f"am force-stop {PKG}"); sh(f"am start -n {act}"); time.sleep(12); tap("OK", wait=14); shot("p0"); sh(f"am start -n {act} --es vibe_pod http://10.0.2.2:8077"); time.sleep(2)
    sh("input tap 535 2213"); time.sleep(3); shot("p1"); time.sleep(12); shot("p2"); say(sh("dumpsys notification --noredact | grep -c 'Baixando podcast'"))
    sh("input keyevent 26"); time.sleep(75); say("TELA APAGADA", sh("dumpsys power | grep -m1 mWakefulness"), sh(f"md5sum {D}/*")); sh("input keyevent 82"); sh("wm dismiss-keyguard"); time.sleep(3); shot("p3")
    say("SERVICO", sh(f"dumpsys activity services {PKG} | grep -c PodService")); tap("Fora do ar", wait=3); shot("p4"); tap("Oito desvios", wait=6); shot("p5"); sv.kill()
    say(open("/tmp/site.txt").read()[-2500:])

@step
def pac13():
    """defects of 24/12: opens playing, titles, lock, comments with mobile data"""
    def lk(u, w=5): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{u}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(w)
    def toca(): return sh("dumpsys media_session | grep -m1 'state=PlaybackState'")[:60].strip()
    def onde(): return sh("dumpsys activity top | grep -c PlayerFragment").strip()
    start("cheio", 9); sh("input tap 540 900"); time.sleep(.5); shot("q0-abrindo"); time.sleep(4); shot("q1-aberto"); say("TOCANDO", toca())
    tap("Pausar", wait=1.5); shot("q2-pausado"); say("PAUSADO", toca()); tap("Assistir", wait=2); say("VOLTOU", toca()); sh("input keyevent 127")
    subprocess.run(["adb", "logcat", "-c"])
    # another card while the first one is small in the corner
    back(); time.sleep(1); sh("input tap 540 1300"); time.sleep(4); shot("q2-outro-cartao"); say("OUTRO", toca()); sh("input keyevent 127")
    lk("https://youtu.be/demo0000096", 8); sh("input keyevent 127"); shot("q3-selo"); tap("Traduzido", wait=1.5); shot("q3-original")
    lk("https://youtu.be/demo0000095", 8); sh("input keyevent 127"); shot("q4-sem-conferir")
    lk("https://youtu.be/demo0000094", 8); sh("input keyevent 127"); shot("q5-brasileiro")
    say("RECRIOU", sh("logcat -d -b events | grep -E 'relaunch|wm_on_create|wm_destroy|wm_on_destroy' | grep -i -E 'lumen' | tail -12"))
    # lock, in the full screen (fixed places: the controls hide by themselves)
    start("cheio", 9); sh("input tap 540 900"); time.sleep(5); sh("input tap 540 420; sleep 0.7; input tap 1010 640"); time.sleep(4); W, H = 2400, 1080
    sh("input tap 1200 300"); time.sleep(.8); shot("q6-cheia"); time.sleep(4)
    sh("screenrecord --time-limit 7 /sdcard/trava.mp4 & sleep 1.5; input tap 1200 300; sleep 1.2; input tap 1782 900; sleep 0.9; screencap -p /sdcard/t7.png; wait"); subprocess.run(["adb", "pull", "/sdcard/t7.png", f"{OUT}/q7-travada.png"], capture_output=True)
    subprocess.run(["adb", "pull", "/sdcard/trava.mp4", "/tmp/trava.mp4"], capture_output=True)
    for k in range(10): subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", f"{1+k*.1:.2f}", "-i", "/tmp/trava.mp4", "-frames:v", "1", f"{OUT}/q7-anim{k}.png"])
    say("TRAVADO antes", toca()); back(); shot("q8-voltar"); back(); back(); sh("input tap 1200 540"); time.sleep(.3); sh("input tap 1200 540; input tap 1200 540; input tap 1200 540"); time.sleep(1); sh("input swipe 600 720 600 270 300"); sh("input swipe 1800 270 1800 720 300"); sh("input keyevent 62"); time.sleep(1); shot("q8-toques"); say("TRAVADO depois", toca())
    time.sleep(4); sh("input tap 1200 540; sleep 0.6; input tap 2208 945"); time.sleep(1); shot("q9-destravada"); time.sleep(4)
    back(); time.sleep(1); shot("q9-saiu-da-cheia"); back(); shot("q9-pequeno")
    lk("https://youtu.be/demo0000003", 8); sh("input keyevent 127"); shot("q5-depois-do-link"); sh("input tap 330 1030"); time.sleep(5); shot("t1-canal")
    # comments with mobile data and no language package
    sh(f"pm clear {PKG}"); start("cheio", 12); sh("svc wifi disable"); time.sleep(6); say(sh("dumpsys connectivity | grep -m1 'Active default network'"), sh("dumpsys connectivity | grep -c NOT_METERED"))
    lk("https://youtu.be/demo0000097", 9); say("DADOS MOVEIS", toca()); sh("input keyevent 127"); shot("r1-dados"); tap("Descrição", exact=False, wait=2); shot("r2-descricao"); back(); tap("Abrir comentários", wait=3); shot("r3-comentarios")
    if tap("Traduzir", wait=2): shot("r4-pergunta"); tap("Baixar assim mesmo", wait=3); shot("r5-baixando"); time.sleep(50); shot("r6-traduzido")
    sh("svc wifi enable")

@step
def vivo13():
    """a live that fails in every way we know: proof asked, silence, sent around in circles, then dead for two minutes and alive again"""
    log = open("/tmp/live.txt", "w"); sv = subprocess.Popen(["python3", "tools/live.py", "falhas"], stdout=log, stderr=log); time.sleep(75)
    start("cheio", 12); shot("s0-inicio-lupa"); tap("Buscar vídeo, música ou podcast", wait=3); sh("input text 'esporte'"); sh("input keyevent 66"); time.sleep(6); back() if False else None; shot("s1-busca")
    sh("input tap 359 2213"); time.sleep(5); shot("s2-inscricoes")
    sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://youtu.be/demo0000098' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); t0 = time.time(); last = None; parado = 0; pior = 0; feito = set()
    while time.time() - t0 < 330:
        d = sh("dumpsys media_session | grep -m1 'state=PlaybackState'"); m = re.search(r"state=(\w+)\((\d+)\), position=(-?\d+)", d) or re.search(r"state=(\d+)(), position=(-?\d+)", d); a = int(time.time() - t0)
        s = m.group(0)[:60] if m else d[:80]; say("AO VIVO", a, s)
        for k in (12, 45, 80, 120, 165, 200, 235):
            if a >= k and k not in feito: feito.add(k); shot(f"s3-vivo-{k}"); break
        if a > 285 and "fim" not in feito: feito.add("fim"); shot("s4-antes"); tap("Tentar de novo", exact=False, wait=12); shot("s4-de-novo")
        time.sleep(4)
    shot("s5-fim"); sv.kill(); x = open("/tmp/live.txt").read().splitlines(); say("SERVIDOR", [l for l in x if "FALHA" in l][:40]); say(subprocess.run(["adb", "logcat", "-d", "-s", "VibeLive"], capture_output=True, text=True).stdout[-6000:])

@step
def canal13():
    """a channel opened from the video, back, other tabs: is any screen left empty?"""
    def lk(u, w=5): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{u}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(w)
    start("cheio", 10); bad = tot = 0
    def olha(o, w=1.2):
        nonlocal bad, tot
        time.sleep(w); tot += 1; ok = cheia(f"c{tot:02d}"); bad += not ok
        if not ok: say("VAZIA", tot, o)
    lk("https://youtu.be/demo0000003", 8); sh("input keyevent 127")
    for k in range(6):
        sh("input tap 330 1030"); time.sleep(3)
        if k == 0: shot("t1-canal")
        olha(f"canal {k}", .1); sh("input keyevent 4"); olha(f"volta {k}"); 
        if k == 0: shot("t3-volta")
        for x in (359, 711, 183): sh(f"input tap {x} 2213"); olha(f"aba {x} {k}")
        sh("input tap 400 2050"); time.sleep(2.5)
    say("TELAS", tot, "VAZIAS", bad); say(sh(f"run-as {PKG} cat shared_prefs/{PKG}_preferences.xml | grep -A40 vibe_blank | head -60"))

@step
def pacb13():
    """package B: parts, title of the community, dislikes, offline, cleaning, voice, timer, list of programs"""
    def lk(u, w=5): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{u}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(w)
    def onde(): return sh("dumpsys media_session | grep -m1 'state=PlaybackState'")[:75].strip()
    def aba(i, w=3): sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"); time.sleep(w)
    def rola(nm, n):
        for k in range(n): swipe(1300); shot(f"{nm}-{k}")
    start("cheio", 12); shot("a0-inicio")
    sh("input keyevent 4"); start("cheio", 9)
    lk("https://youtu.be/demo0000004", 3); fotos = 0
    for k in range(16):
        d = onde(); m = re.search(r"position=(\d+)", d); a = int(m[1]) if m else 0
        if a >= 59000: say("PULOU", d); shot("a1-pulou"); sh("input tap 960 625"); time.sleep(1.2); say("VOLTOU", onde()); shot("a1-voltou"); break
        time.sleep(1)
    back(); lk("https://youtu.be/demo0000002", 3); sh("input keyevent 3"); time.sleep(4); lk("https://youtu.be/demo0000004?t=95", 9); say("BOTAO", onde()); shot("a4-botao"); sh("input tap 930 625"); time.sleep(1.5); say("DEPOIS DO BOTAO", onde())
    tap("Da comunidade", exact=False, wait=1.5); shot("a2-original"); tap("Não gostei: estimativa", exact=False, wait=1.5); shot("a3-estimativa"); back(); tap("Não gostei, estimativa", exact=False, wait=.6); shot("a3-marcado")
    sh("input tap 540 420; sleep 0.7; input tap 1010 640"); time.sleep(4); sh("input tap 1200 300"); time.sleep(.8); shot("a5-cheia"); time.sleep(4); back(); back()
    # settings
    start("cheio", 10); aba(4); tap("Configurações", n=-1, wait=3); shot("b0-config"); rola("b0-config", 6)
    [swipe(-1500, y=600) for _ in range(9)]
    tap("Pular trechos", wait=2) or (swipe(500), tap("Pular trechos", wait=2)); shot("b1-trechos"); tap("Não fazer nada", wait=1); shot("b1-trechos-2"); swipe(900); shot("b1-trechos-3"); back()
    tap("Apagar depois de ver", wait=2) or (swipe(700), tap("Apagar depois de ver", wait=2)); shot("b2-apagar"); tap("Apagar sozinho", wait=1.2); tap("Menos: Vídeos guardados"); shot("b2-apagar-ligado"); back()
    # offline
    aba(2, 3); shot("c0-downloads"); tap("Modo sem internet, desligado", wait=3); shot("c1-ligado"); aba(0); shot("c2-inicio"); aba(3); shot("c3-busca"); tap("Buscar nos seus downloads", wait=1); sh("input text 'controle'"); time.sleep(2); shot("c3-achou"); back()
    lk("https://youtu.be/demo0000006", 3); shot("c4-nao-baixado"); aba(0); tap("Tocar Testei", exact=False, wait=5); shot("c5-tocando"); say("SEM INTERNET TOCA", onde()); pass
    start("cheio", 9); modo(0); aba(2, 3); tap("Modo sem internet, ligado", wait=2)

@step
def pacc13():
    """package B, the other half: podcast without internet, voice, timer, list of programs, quality, cleaning"""
    def aba(i, w=3): sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"); time.sleep(w)
    def onde(): return sh("dumpsys media_session | grep -m1 'state=PlaybackState'")[:75].strip()
    start("cheio", 10); modo(0); aba(2, 3); tap("Modo sem internet, desligado", wait=3); modo(2); aba(0); tap("Tocar Hist", exact=False, wait=5); shot("c7-episodio")
    tap("Voz", wait=1.5); shot("d0-voz"); tap("Médio", wait=1); tap("Realçar a voz, desligado", wait=1); shot("d1-voz-ligada"); back(); time.sleep(8); shot("d2-silencios"); say("CORTOU", [k for k in nodes_fast() if "Silêncios" in k])
    sh("input tap 733 1810"); time.sleep(1.5); shot("d3-timer"); tap("30 min", wait=1); shot("d4-timer-30"); tap("Fim do capítulo", wait=1); shot("d5-capitulo"); back(); shot("d6-player")
    start("cheio", 9); modo(0); aba(4); shot("e0-eu"); tap("Configurações", n=-1, wait=3); shot("e0-config")
    def ate(x):
        for k in range(14):
            b = find(x)
            if b and b[3] < 2000: return
            swipe(700)
    ate("Modo sem internet")
    shot("e0-achou"); tap("Modo sem internet", wait=3); shot("e0-internet-de-volta"); say("SEM INTERNET?", sh(f"run-as {PKG} cat shared_prefs/{PKG}_preferences.xml | grep vibe_offline").strip())
    # list of programs
    open("/tmp/lista.opml", "w").write('<?xml version="1.0"?><opml version="1.0"><head><title>x</title></head><body><outline text="feeds"><outline type="rss" text="Conversa Aberta &amp; amigos" xmlUrl="https://exemplo.com/a.xml"/><outline type="rss" text="Apito" xmlUrl="http://exemplo.com/b.xml"/><outline type="rss" text="Papo de Garagem" xmlUrl="https://exemplo.com/fora.xml"/></outline></body></opml>')
    subprocess.run(["adb", "push", "/tmp/lista.opml", "/sdcard/Download/lista.opml"]); sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/lista.opml")
    ate("Importar e exportar")
    tap("Importar e exportar", wait=2); shot("f0-opml"); tap("Trazer de outro app", wait=5); shot("f1-escolha"); tap("lista.opml", wait=4) or (tap("Show roots", wait=2), tap("Downloads", n=-1, wait=3), tap("lista.opml", wait=4)); shot("f2-lista"); tap("Seguir ", exact=False, wait=2); shot("f3-seguiu")
    # music: where the sound comes from
    start("cheio", 9); modo(1); aba(0, 4); swipe(900); tap("Guzarish", wait=6); shot("g0-qualidade"); tap("De onde vem o som", exact=False, wait=2); shot("g1-de-onde"); back(); back()
    # cleaning: two videos and one episode seen, the newest one stays
    sh(f"am force-stop {PKG}"); open("/tmp/vibe_clean.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><set name="seen"><string>demo0000003</string><string>demo0000005</string><string>demo0000007</string><string>1-0</string></set></map>')
    subprocess.run(["adb", "push", "/tmp/vibe_clean.xml", "/data/local/tmp/vibe_clean.xml"]); sh(f"chmod 644 /data/local/tmp/vibe_clean.xml; run-as {PKG} cp /data/local/tmp/vibe_clean.xml shared_prefs/vibe_clean.xml")
    sh(f"run-as {PKG} sed -i 's#</map>#<boolean name=\"vibe_auto_del\" value=\"true\" /><int name=\"vibe_keep_videos\" value=\"1\" /></map>#' shared_prefs/{PKG}_preferences.xml") if "vibe_auto_del" not in sh(f"run-as {PKG} cat shared_prefs/{PKG}_preferences.xml") else sh(f"run-as {PKG} sed -i 's#name=\"vibe_keep_videos\" value=\"[0-9]*\"#name=\"vibe_keep_videos\" value=\"1\"#' shared_prefs/{PKG}_preferences.xml")
    start("cheio", 14); modo(0); aba(2, 4); shot("h0-apagou"); say("LIXEIRA", sh(f"run-as {PKG} cat shared_prefs/vibe_clean.xml")[:900]); tap("Desfazer", exact=False, wait=3); shot("h1-voltou")
    # the finished app, without any internet
    R = "app.lumen.tube"
    sh(f"am force-stop {PKG}; monkey -p {R} -c android.intent.category.LAUNCHER 1"); time.sleep(8); tap("OK", wait=6); shot("i0-antes"); sh(f"am force-stop {R}")
    sh("svc wifi disable; svc data disable"); time.sleep(4); sh(f"am force-stop {PKG}; monkey -p {R} -c android.intent.category.LAUNCHER 1"); time.sleep(9); shot("i0-sem-rede"); say("FRENTE", sh("dumpsys activity activities | grep -m1 topResumedActivity")); sh("svc wifi enable; svc data enable"); time.sleep(10); shot("i1-rede-voltou")

@step
def musica13():
    """a whole song that YouTube cuts in every way: proof, empty answers, 403, restart, dead for 40 s; screen on and off"""
    log2 = open("/tmp/mus.txt", "w"); sv = subprocess.Popen(["python3", "tools/musica.py"], stdout=log2, stderr=log2); time.sleep(6)
    start("cheio", 10); sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_site sabr:http://10.0.2.2:8098"); time.sleep(1); modo(1); sh("input tap 183 2213"); time.sleep(3); swipe(900); tap("Guzarish", wait=5); shot("m0-tocando")
    t0 = time.time(); fim = 0; off = False
    while time.time() - t0 < 420:
        a = int(time.time() - t0); d = sh("dumpsys media_session | grep -E 'state=PlaybackState|description=' | head -3").replace("\n", " | ")
        m = re.search(r"state=(\w+)\((\d+)\), position=(-?\d+)", d) or re.search(r"state=(\d+)(), position=(-?\d+)", d); n = re.search(r"description=([^|]{0,40})", d)
        say("SOM", a, m and m[1], m and int(m[3]) // 1000, n and n[1].strip())
        if a > 70 and not off: off = True; shot("m1-antes-de-apagar"); sh("input keyevent 26"); say("TELA APAGADA")
        time.sleep(8)
    sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(3); shot("m2-fim"); sv.kill(); say("SERVIDOR\n" + open("/tmp/mus.txt").read()[-5000:]); say(subprocess.run(["adb", "logcat", "-d", "-s", "VibeSom"], capture_output=True, text=True).stdout[-4000:])

@step
def volta13():
    """the user leaves for a while and comes back: little window, process thrown out, three modes; the old way and the new one"""
    A = f"{PKG}/com.github.libretube.Default"
    def lk(u, w=5): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{u}' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(w)
    def entra(): sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n {A}")
    def medidas(): return " ".join(re.sub(r"\s+", " ", l.strip()).split("{")[1][:75] for l in sh(f"dumpsys activity {PKG}").splitlines() if re.search(r"app:id/(mainMotionLayout|tubioContent|fragment|bottomNav|container|playerMotionLayout)}", l))[:700]
    def conta(j, n):
        time.sleep(7); ok = cheia(f"{j}-{n}"); shot(f"v-{j}-{n}"); say("VOLTA", j, n, "OK" if ok else "VAZIA"); say("   ", medidas())
        if not ok: time.sleep(6); say("   depois:", "OK" if cheia(f"{j}-{n}b") else "VAZIA"); shot(f"v-{j}-{n}-depois")
    for j in ("novo",):
        start("cheio", 8); sh(f"run-as {PKG} " + ("touch files/jeito_antigo" if j == "antigo" else "rm -f files/jeito_antigo"))
        def novo(m=0): sh(f"am force-stop {PKG}"); start("cheio", 8); modo(m); sh("input tap 183 2213"); time.sleep(2)
        novo(); lk("https://youtu.be/demo0000004", 7); sh("input keyevent 3"); time.sleep(5); lk("https://youtu.be/demo0000002", 1); conta(j, "link")
        novo(); lk("https://youtu.be/demo0000004", 7); sh("input keyevent 3"); time.sleep(12); shot(f"v-{j}-janelinha"); entra(); conta(j, "grande-janelinha")
        novo(); lk("https://youtu.be/demo0000004", 7); back(); sh("input keyevent 3"); time.sleep(12); entra(); conta(j, "mini-janelinha")
        novo(); lk("https://youtu.be/demo0000004", 7); back(); sh("input keyevent 3"); time.sleep(4); sh("input swipe 800 1750 540 2330 700"); time.sleep(14); shot("v-fechei"); entra(); conta(j, "mini-fechou")
        for m, k in ((0, "pausado"), (0, "grande"), (0, "tocando"), (1, "musica"), (2, "podcast")):
            novo(m)
            if m == 0: lk("https://youtu.be/demo0000004", 7); k == "grande" or back(); time.sleep(1)
            if k in ("pausado", "grande"): sh("input keyevent 127"); time.sleep(1)
            if m == 1: swipe(900); tap("Guzarish", wait=5); back()
            sh("input keyevent 3"); time.sleep(5); pid = sh(f"pidof {PKG}").strip(); sh(f"run-as {PKG} kill -9 {pid}"); time.sleep(150 if k == "pausado" else 4); entra(); say("  derrubado", pid, "->", sh(f"pidof {PKG}").strip()); conta(j, "morto-" + k)
    say(subprocess.run(["adb", "logcat", "-d", "-s", "VibeVazia", "AndroidRuntime"], capture_output=True, text=True).stdout[-5000:])

@step
def novo14():
    """update, alarm, names, headphones of the little window and the eight widgets"""
    def aba(i, w=3): sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"); time.sleep(w)
    def som(): return sh("dumpsys media_session | grep -E 'state=PlaybackState' | head -2").replace("\n", " ")[:170].strip()
    def logs(): return subprocess.run(["adb", "logcat", "-d", "-s", "VibeAlarme", "Vibe", "AndroidRuntime"], capture_output=True, text=True).stdout[-1800:]
    def ate(x, n=14):
        for k in range(n):
            b = find(x)
            if b and b[3] < 2000: return True
            swipe(700)
    start("cheio", 12); modo(0); aba(0); shot("n0-cartao"); tap("Atualização do Vibe", wait=2); shot("n1-novidades"); tap("Baixar e instalar", wait=2); shot("n2-baixando"); time.sleep(6)
    aba(4); ate("Despertador"); shot("n3-eu"); tap("Despertador", wait=2); shot("a0-vazio"); tap("Novo despertador", wait=2); shot("a1-novo"); tap("Mais uma hora", wait=1); tap("domingo", wait=1); shot("a1-hora")
    shot("a2-escolhido"); tap("Escolher outro", wait=4); shot("a3-escolher"); tap("Pagodin", wait=4); shot("a3-escolher-2"); ate("Salvar"); shot("a4-como-toca"); tap("Salvar", wait=2); shot("a5-lista"); say("ALARME", sh("dumpsys alarm | grep -A3 'app.lumen.tube.debug' | grep -iE 'RING|alarmClock|when=' | head -5"))
    if tap("Liberar", wait=2): shot("a5-liberar"); back()
    ate("Testar"); tap("Testar", wait=1); sh("input keyevent 26"); time.sleep(15); shot("a6-tocando-bloqueado"); say("RING", logs()); time.sleep(6); shot("a7-tocando"); tap("Mais 10 minutos", wait=3); say("SONECA", sh("dumpsys alarm | grep -m3 -A2 'app.vibe.RING'")); sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(2); shot("a8-depois")
    sh("input keyevent 224; wm dismiss-keyguard"); time.sleep(1); ate("Testar"); tap("Testar", wait=1); sh("input keyevent 3"); time.sleep(1); sh(f"run-as {PKG} kill -9 $(pidof {PKG})"); say("MORTO", sh(f"pidof {PKG}")); time.sleep(16); shot("a9-app-morto"); say("RING MORTO", logs()); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("a9-notificacao"); tap("Parar", wait=2) or tap("PARAR", wait=2); sh("cmd statusbar collapse"); time.sleep(1); say("PAROU", sh(f"dumpsys activity services {PKG} | grep -c VRing"))
    # headphones
    start("cheio", 9); modo(0); aba(0); sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://youtu.be/demo0000004' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(8); say("SOM antes", som()); sh("input keyevent 3"); time.sleep(4); shot("p0-janelinha")
    r = re.search(r"mBounds=Rect\((\d+), (\d+) - (\d+), (\d+)\)", sh("dumpsys activity activities | grep -A12 'mode=pinned' | grep mBounds | head -1")) or re.search(r"bounds=\[(\d+),(\d+)\]\[(\d+),(\d+)\]", sh("dumpsys activity activities | grep -m1 -i pinned")); say("PIP", r and r.groups())
    if r:
        x0, y0, x1, y1 = map(int, r.groups()); sh(f"input tap {(x0+x1)//2} {y0+(y1-y0)//4}"); time.sleep(.6); b = None
        sh(f"input tap {x0+(x1-x0)//4} {y1-(y1-y0)//5}")
        for k in range(4): time.sleep(3); say("SOM fone", som(), "| janelinha:", sh("dumpsys activity activities | grep -c 'mode=pinned'").strip())
        shot("p2-so-o-som"); sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n {PKG}/com.github.libretube.Default"); time.sleep(5); shot("p3-voltou"); say("SOM voltou", som())
    # names
    open("/tmp/nomes.txt", "w").write("Conversa Aberta (PapoCast)\nApito\nPapo de Garagem\n"); subprocess.run(["adb", "push", "/tmp/nomes.txt", "/sdcard/Download/nomes.txt"]); sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/nomes.txt")
    start("cheio", 9); modo(0); aba(4); tap("Configurações", n=-1, wait=3); ate("Importar e exportar"); tap("Importar e exportar", wait=2); shot("l0-importar"); tap("Trazer de outro app", wait=5); tap("nomes.txt", wait=5) or (tap("Show roots", wait=2), tap("Downloads", n=-1, wait=3), tap("nomes.txt", wait=5)); shot("l1-nomes"); tap("Apito", wait=2); shot("l2-escolher"); tap("Apito Final", exact=False, wait=2); shot("l3-pronto"); tap("Seguir ", exact=False, wait=2); back(); back()
    # widgets, by the button of the app
    aba(4); ate("Extras"); tap("Extras", wait=2); shot("w0-extras"); ate("Widgets"); tap("Widgets", wait=2); shot("w1-lista")
    for i, t in enumerate(("Grande", "Atalhos", "Faixa", "Só a capa", "Minha playlist", "Vídeos novos", "Episódios novos", "Despertador")):
        ate(t, 3); tap(t, wait=3); (i == 0) and shot("w2-pedido"); tap("Add to home screen", wait=2) or tap("ADD AUTOMATICALLY", wait=2) or tap("Add", wait=2)
        f = sh("dumpsys window | grep -m1 mCurrentFocus"); PKG in f or (sh(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n {PKG}/com.github.libretube.Default"), time.sleep(3))
    say("WIDGETS", sh("dumpsys appwidget | grep -c 'provider=.*app.lumen.tube.debug'")); modo(1); aba(0, 4); swipe(900); tap("Guzarish", wait=6); time.sleep(20)
    sh("input keyevent 3"); time.sleep(3); shot("w3-tela-0")
    for k in range(1, 5): sh("input swipe 130 700 950 700 250"); time.sleep(2); shot(f"w3-tela-{k}")
    say("LOGS", logs())

@step
def play14():
    """the widget plays with the app thrown out of the memory"""
    import wave, math, struct
    w = wave.open("/tmp/teste.wav", "w"); w.setparams((1, 2, 8000, 0, "NONE", "")); w.writeframes(b"".join(struct.pack("<h", int(6000 * math.sin(i / 5))) for i in range(8000 * 90))); w.close()
    sh("mkdir -p /sdcard/Music"); subprocess.run(["adb", "push", "/tmp/teste.wav", "/sdcard/Music/teste.wav"]); sh("content call --method scan_volume --uri content://media --arg external_primary"); time.sleep(4)
    m = re.search(r"_id=(\d+)", sh("content query --uri content://media/external/audio/media --projection _id:title --where \"title='teste'\"")); say("ARQUIVO", m and m[1])
    start("cheio", 9); aba = lambda i: (sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"), time.sleep(3)); sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_go widgets"); time.sleep(3); shot("y0-widgets"); tap("Faixa", wait=3); tap("Add to home screen", wait=3); sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_go widgets"); time.sleep(3); tap("Grande", wait=3); tap("Add to home screen", wait=3)
    sh("input keyevent 3"); time.sleep(2); sh(f"am force-stop {PKG}")
    j = '{"queue":[{"id":"local:%s","title":"Musica de teste","artist":"Celular","sec":90}],"index":0,"ms":3000}' % (m[1] if m else 1)
    open("/tmp/lm.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="place">' + j.replace('"', "&quot;") + '</string></map>')
    subprocess.run(["adb", "push", "/tmp/lm.xml", "/data/local/tmp/lm.xml"]); sh(f"chmod 644 /data/local/tmp/lm.xml; run-as {PKG} cp /data/local/tmp/lm.xml shared_prefs/lumen_music.xml")
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(8); sh("input keyevent 3"); time.sleep(4); sh(f"run-as {PKG} kill -9 $(pidof {PKG})"); time.sleep(70); say("MORTO", sh(f"pidof {PKG}")); shot("y0-antes"); tap("Tocar", wait=6); shot("y1-tocou")
    for k in range(3): say("SOM widget", sh("dumpsys media_session | grep -A14 'app.lumen.tube.debug/vibe' | grep -E 'active=|state=PlaybackState' | head -3").replace("\n", " ")[:260], "| servico", sh(f"dumpsys activity services {PKG} | grep -E 'isForeground=' | head -3").replace("\n", " ")[:200]); time.sleep(8)
    say(subprocess.run(["adb", "logcat", "-d", "-s", "Vibe", "LumenMusic", "ActivityManager:W"], capture_output=True, text=True).stdout[-1500:]); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("y3-aviso"); sh("cmd statusbar collapse"); time.sleep(1); sh("input swipe 130 700 950 700 250"); time.sleep(2); shot("y2-outra")

@step
def pac15():
    """everything new of 1.0.42: loop, lyrics, search by words, what song is this, headphones, podcast extras and going back in a live"""
    def aba(i, w=3): sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"); time.sleep(w)
    def logs(*t): return subprocess.run(["adb", "logcat", "-d", "-s", *[x + (":E" if x == "AndroidRuntime" else "") for x in t]], capture_output=True, text=True).stdout[-2500:]
    def ate(x, n=12, exact=True):
        for k in range(n):
            b = find(x, exact)
            if b and b[3] < 2000: return True
            swipe(700)
    def go(k, w=3): sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_go {k}"); time.sleep(w)
    # player
    start("cheio", 12); modo(1); aba(0, 6); shot("a0-inicio"); swipe(900); shot("a1-momento"); swipe(900); shot("a1-vem-ai"); aba(0)
    swipe(-2500, y=400); tap("Tocar Apni Bhi Zindagi", exact=False, wait=4); shot("b0-capa"); time.sleep(16); shot("b1-loop"); time.sleep(3); shot("b1-loop-2"); say("LOOP", logs("VibeLoop", "AndroidRuntime"), sh(f"run-as {PKG} ls -la files/loops"))
    tap("Letra", wait=2); shot("c0-linha")
    for i, n in enumerate(("Palavra por palavra", "Preenchendo", "Texto parado", "Linha inteira")):
        tap("Jeito de mostrar a letra", wait=1.5); (i == 0) and shot("c1-jeitos"); tap(n, wait=2.2); shot(f"c2-{i}")
    tap("Letra", wait=1); tap("Mais opções do player", wait=1.5); shot("d0-menu"); tap("Fundo", wait=1.5); shot("d1-fundo"); tap("Só a capa com movimento", wait=2); shot("d2-capa"); time.sleep(8); shot("d2-capa-2"); back(); time.sleep(1); vivo("player")
    # search
    aba(3); tap("Letra", wait=1); sh("input tap 400 420"); sh("input text 'atravessa%sa%sjanela'"); time.sleep(3); shot("e0-letra"); tap("Letra", wait=4); shot("e1-letra"); sh("input keyevent 111"); time.sleep(1); shot("e1-letra-2")
    tap("Que música é essa?", wait=2); shot("f0-ouvir"); time.sleep(6); shot("f1-achou"); say("OUVIR", logs("VibeHear", "AndroidRuntime")); back()
    aba(4); ate("Extras"); tap("Extras", wait=2); shot("g0-extras"); ate("Fones e Bluetooth"); tap("Fones e Bluetooth", wait=2); shot("g1-fones"); tap("Continuar", wait=1); shot("g2-fones"); back(); back()
    # podcast
    start("cheio", 10); modo(2); aba(0, 6); shot("h0-inicio"); swipe(700); shot("h0-inicio-2"); aba(2); shot("h1-biblioteca"); tap("Sua playlist", wait=4); shot("h2-playlist"); tap("1 semana", wait=3); shot("h2-playlist-2"); back()
    aba(0, 4); ate("Circuito", 6); tap("Circuito", exact=False, wait=4); shot("i0-programa"); tap("Seguir", wait=3); back() if find("Agora não") else None; tap("Maratona", wait=2); shot("i1-maratona"); tap("Do primeiro episódio", wait=5); shot("i2-tocando")
    tap("Marcar momento", wait=2); shot("i3-marcado"); tap("Neste episódio", wait=2); shot("i4-links"); swipe(-1500, y=700); tap("Fechar o player", wait=2); shot("i5-programa"); aba(0, 4); shot("i6-inicio"); aba(2); tap("Seus momentos", wait=3); shot("i7-momentos"); back(); vivo("podcast")
    # live
    lg = open("/tmp/live.txt", "w"); sv = subprocess.Popen(["python3", "tools/live.py"], stdout=lg, stderr=lg); time.sleep(75)
    sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'https://youtu.be/demo0000098' -n {PKG}/com.github.libretube.ui.activities.RouterActivity"); time.sleep(20); shot("j0-vivo")
    tap("Mais opções", wait=2); shot("j1-ajustes"); tap("Voltar no ao vivo", wait=2); shot("j2-voltar"); tap("Voltar 1 min", wait=1); shot("j3-voltando"); time.sleep(8); shot("j4-antes")
    tap("Mais opções", wait=2); tap("Qualidade", wait=2); shot("j5-qualidade"); tap("Até 360p", wait=9); shot("j6-360")
    tap("Mais opções", wait=2); tap("Voltar no ao vivo", wait=2); shot("j7-onde"); tap("Ir pro ao vivo", wait=9); shot("j8-ao-vivo"); say(logs("VibeLive", "AndroidRuntime")); sv.kill(); vivo("ao vivo")

@step
def clipe15():
    """a pretend 1080p clip with cuts everywhere but in one calm part: which part is chosen, how the file comes out and if the end meets the beginning"""
    ff = lambda a: subprocess.check_call("ffmpeg -v error -y " + a, shell=True); os.makedirs("/tmp/clip", exist_ok=True)
    x = "testsrc2=size=1920x1080:rate=30:duration=%d,hue=h='floor(t)*97':s=1+mod(floor(t)\\,3)"
    ff(f"-f lavfi -i \"{x % 50}\" -f lavfi -i gradients=size=1920x1080:rate=30:duration=20:speed=0.02:c0=0x203a63:c1=0xd98a4a:x0=0:y0=0:x1=1920:y1=1080 -f lavfi -i \"{x % 50}\" -f lavfi -i sine=frequency=330:duration=120 -filter_complex \"[0][1][2]concat=n=3:v=1,format=yuv420p[v]\" -map [v] -map 3 -c:v libx264 -preset ultrafast -crf 24 -g 60 -c:a aac -movflags +faststart /tmp/clip/clip.mp4")
    ff("-i /tmp/clip/clip.mp4 -vf fps=1/2:round=down,scale=160:90,tile=5x5 -start_number 0 /tmp/clip/sb%d.jpg"); say(os.listdir("/tmp/clip"))
    open("/tmp/rng.py", "w").write("""import http.server,os,re
class H(http.server.SimpleHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def do_GET(s):
        p='/tmp/clip/'+os.path.basename(s.path); n=os.path.getsize(p); m=re.match(r'bytes=(\\d+)-(\\d*)',s.headers.get('Range') or ''); a=int(m[1]) if m else 0; z=int(m[2]) if m and m[2] else n-1
        s.send_response(206 if m else 200); s.send_header('Accept-Ranges','bytes'); s.send_header('Content-Length',str(z-a+1)); m and s.send_header('Content-Range',f'bytes {a}-{z}/{n}'); s.end_headers()
        f=open(p,'rb'); f.seek(a); left=z-a+1
        while left>0:
            b=f.read(min(65536,left)); left-=len(b); s.wfile.write(b)
http.server.ThreadingHTTPServer(('0.0.0.0',8097),H).serve_forever()
""")
    sv = subprocess.Popen(["python3", "/tmp/rng.py"]); start("cheio", 10); sh(f"am start -n {PKG}/com.github.libretube.Default --es vibe_site http://10.0.2.2:8097/clip.mp4"); time.sleep(1); modo(1); sh("input tap 183 2213"); time.sleep(3)
    sh(f"run-as {PKG} rm -rf files/loops"); tap("Tocar Apni Bhi Zindagi", exact=False, wait=5); shot("k0-capa"); time.sleep(75); say("LOOP", subprocess.run(["adb", "logcat", "-d", "-s", "VibeLoop"], capture_output=True, text=True).stdout[-1500:])
    for i in range(6): shot(f"k1-loop-{i}"); time.sleep(.8)
    b = subprocess.run(["adb", "exec-out", "run-as", PKG, "cat", "files/loops/demom000002.mp4"], capture_output=True).stdout; open("/tmp/loop.mp4", "wb").write(b); say("ARQUIVO", len(b), subprocess.run("ffprobe -v error -show_entries stream=width,height,nb_frames,r_frame_rate:format=duration -of compact /tmp/loop.mp4", shell=True, capture_output=True, text=True).stdout)
    if len(b) > 1000:
        subprocess.run("rm -f /tmp/f*.png; ffmpeg -v error -y -i /tmp/loop.mp4 -vf scale=304:-2 /tmp/f%03d.png", shell=True); from PIL import Image, ImageChops, ImageStat; l = sorted(x for x in os.listdir("/tmp") if re.match("f[0-9]+.png", x)); im = [Image.open("/tmp/" + x).convert("RGB") for x in l]
        d = lambda a, b: sum(ImageStat.Stat(ImageChops.difference(a, b)).mean) / 3; steps_ = [d(im[k], im[k + 1]) for k in range(len(im) - 1)]; say("QUADROS", len(im), "maior passo", round(max(steps_), 2), "medio", round(sum(steps_) / len(steps_), 2), "EMENDA fim-comeco", round(d(im[-1], im[0]), 2))
        g = Image.new("RGB", (304 * 6, im[0].height)); [g.paste(im[k * (len(im) - 1) // 5], (304 * k, 0)) for k in range(6)]; g.save(f"{OUT}/k2-quadros.png")
    sh("input swipe 540 700 540 700 1200"); time.sleep(8); shot("k3-escolher"); back()
    # filling up
    tap("Letra", wait=1); tap("Jeito de mostrar a letra", wait=1); tap("Preenchendo", wait=1); sh("input keyevent 88"); time.sleep(4.5); shot("k4-enche-0"); time.sleep(.6); shot("k4-enche-1"); time.sleep(.6); shot("k4-enche-2"); tap("Jeito de mostrar a letra", wait=1); tap("Texto parado", wait=1.5); shot("k5-parado"); sv.kill(); vivo("clipe")
@step
def letra15():
    start("cheio", 10); modo(1); sh("input tap 183 2213"); time.sleep(3); tap("Tocar Apni Bhi Zindagi", exact=False, wait=4); tap("Letra", wait=1); tap("Jeito de mostrar a letra", wait=1); tap("Preenchendo", wait=1); sh("input swipe 60 1560 62 1560 200"); time.sleep(.5)
    for i in range(6): shot(f"k4-enche-{i}"); time.sleep(.2)
    tap("Jeito de mostrar a letra", wait=1); tap("Texto parado", wait=1.5); shot("k5-parado"); vivo("letra")
@step
def meu15():
    start("cheio", 10); modo(1); sh("input tap 535 2213"); time.sleep(4); tap("Procurar no que é seu", wait=3); shot("g2-meu"); sh("input tap 500 420"); time.sleep(1); sh("input text zind"); time.sleep(3); shot("g2-meu-2"); vivo("meu")
@step
def pod15():
    def aba(i, w=3): sh(f"input tap {(183, 359, 535, 711, 922)[i]} 2213"); time.sleep(w)
    start("cheio", 10); modo(2); aba(0, 6); tap("Conversa Aberta", exact=False, wait=4); shot("i0-programa"); tap("Seguir", wait=3); shot("i0-seguiu"); (find("Agora não") and tap("Agora não", wait=1)); tap("Maratona", wait=2); shot("i1-maratona"); tap("Do primeiro episódio", wait=6); shot("i2-tocando")
    tap("Marcar momento", wait=2); shot("i3-marcado"); tap("Neste episódio", wait=2); shot("i4-links"); back(); shot("i5-programa"); aba(0, 6); shot("i6-inicio"); sh("input keyevent 127"); time.sleep(1); aba(2); tap("Seus momentos", wait=3); shot("i7-momentos"); tap("Opções do momento", wait=2); shot("i8-menu"); back(); back(); tap("Sua playlist", wait=4); shot("i9-playlist"); swipe(900); shot("i9-playlist-2")
    back(); tap("Próximo episódio da fila", wait=5); shot("i9-mini"); say("PROXIMO", sh("dumpsys media_session | grep -m2 description=")); vivo("podcast")
    aba(0, 3); modo(1); aba(2, 4); tap("Procurar no que é seu", wait=3); sh("input tap 500 420"); sh("input text zind"); time.sleep(3); shot("g2-meu"); sh("input keyevent 111"); aba(4, 3)
    for k in range(9):
        if find("Extras"): break
        swipe(600)
    tap("Extras", wait=2); swipe(700); shot("g0-extras"); tap("Que música é essa?", wait=7); shot("f1-achou"); tap("Tocar", wait=5); shot("f2-tocando"); vivo("ouvir")

@step
def letra16():
    start("cheio", 10); modo(1); sh("input tap 183 2213"); time.sleep(3); tap("Tocar Apni Bhi Zindagi", exact=False, wait=4); tap("Letra", wait=2); shot("a0-linha"); tap("Jeito de mostrar a letra", wait=2); shot("a1-jeitos")
    for i, n in enumerate(("Palavra por palavra", "Preenchendo", "Texto parado")):
        tap(n, exact=False, wait=2.5); shot(f"a2-jeito-{i}"); time.sleep(.7); shot(f"a2-jeito-{i}b"); tap("Jeito de mostrar a letra", wait=2)
    vivo("letra")
@step
def deita16():
    start("cheio", 10); modo(1); sh("input tap 183 2213"); time.sleep(3); tap("Tocar Apni Bhi Zindagi", exact=False, wait=5); tap("Deitar o player", wait=4); shot("b0-deitado"); tap("Letra", wait=2); shot("b1-letra"); tap("Voltar em pé", wait=4); shot("b2-em-pe"); vivo("deitado")
@step
def novo16():
    start("cheio", 10); modo(1); sh("input tap 183 2213"); time.sleep(4); shot("c0-inicio")
    sh("input tap 711 2213"); time.sleep(4); shot("c1-busca"); tap("Achar pela letra", wait=3); shot("c2-letra"); sh("input keyevent 111"); time.sleep(1)
    def extra(n):
        start("cheio", 8); modo(1); sh("input tap 922 2213"); time.sleep(4)
        for k in range(5):
            if find("Extras"): break
            swipe(500)
        tap("Extras", wait=3)
        for k in range(6):
            if find(n): break
            swipe(500)
        tap(n, wait=4)
    extra("Pedir uma playlist"); shot("d0-pedir"); tap("Funk pra treinar, 45 minutos", wait=5); shot("d1-feita"); tap("Salvar", wait=2); shot("d2-salvar"); back()
    extra("Trazer do Spotify"); shot("e0-spotify"); tap("Colar o link da playlist", wait=9); shot("e1-achou"); swipe(900); shot("e1-achou2")
    start("cheio", 8); modo(1); sh("input tap 535 2213"); time.sleep(4)
    for k in range(8):
        if find("Abrir sua retrospectiva"): break
        swipe(500)
    tap("Abrir sua retrospectiva", wait=4)
    for n in ("Semana", "Mês", "Ano", "Tudo"): tap(n, wait=2); shot(f"f0-{n[:3]}")
    if find("Ver a retrospectiva em cenas"):
        tap("Ver a retrospectiva em cenas", wait=2)
        for i in range(6): shot(f"f1-cena-{i}"); (find("Compartilhar a imagem") and tap("Compartilhar a imagem", wait=4) and None) if find("Compartilhar a imagem") else sh("input tap 800 1500"); time.sleep(1.5)
    vivo("novo")

subprocess.run("true")
ONLY = os.environ.get("PASSOS", "").split()
for f in (sorted([x for x in steps if x.__name__ in ONLY], key=lambda x: ONLY.index(x.__name__)) if ONLY else steps):
    try: say("==", f.__name__); f()
    except Exception as e: say("ERRO", f.__name__, repr(e)[:300])
    _run("pkill -f rng.py; pkill -f live.py", shell=True)
    try:
        crash = subprocess.run(["adb", "logcat", "-d", "-b", "crash"], capture_output=True, text=True).stdout
        open(f"{OUT}/crash-{f.__name__}.txt", "w").write(crash[-12000:]); subprocess.run(["adb", "logcat", "-b", "crash", "-c"])
        if f.__name__ == "shorts": say(sh("top -b -n 1 -m 8 | tail -9")); say(sh("dumpsys gfxinfo " + PKG + " | grep -E 'Total frames|Janky|90th'"))
    except Exception as e: say("SEM RESPOSTA do emulador depois de", f.__name__); break
