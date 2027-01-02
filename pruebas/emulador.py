#!/usr/bin/env python3
"""La app completa en un Android virtual, con el adaptador simulado por TCP."""
import atexit, base64, hashlib, http.server, io, json, os, random, re, struct, subprocess, sys, threading, time, zipfile
APP = "com.lalocf.wifidriver"; os.makedirs("capturas", exist_ok=True); fallas = []; diario = open("capturas/diario.txt", "w")
def adb(*a, bin=False):
    r = subprocess.run(["adb", *a], capture_output=True); return r.stdout if bin else (r.stdout + r.stderr).decode(errors="replace")
def sh(c): return adb("shell", c)
def di(s): print(s, flush=True); diario.write(s + "\n"); diario.flush()
def foto(n): open(f"capturas/{n}.png", "wb").write(adb("exec-out", "screencap", "-p", bin=True))
def pantalla():
    """Una página cuyos números cambian a cada rato no se deja leer: se le pide que los deje quietos un momento"""
    if "dumped" not in sh("uiautomator dump /sdcard/v.xml 2>&1") and re.search(APP + r"/\S*(Principal|MainActivity)", sh("dumpsys window | grep mCurrentFocus")):
        sh(f"am start -n {APP}/.Principal --es mem quieto=b1"); time.sleep(.8); sh("uiautomator dump /sdcard/v.xml"); sh(f"am start -n {APP}/.Principal --es mem quieto=b0")
    return sh("cat /sdcard/v.xml")
def fresca():
    """Como pantalla(), pero vacía si no se pudo leer: con textos que cambian siempre, queda la lectura vieja"""
    sh("rm -f /sdcard/v.xml"); return pantalla()
def ver(texto, s=20):
    fin = time.time() + s
    while time.time() < fin:
        if texto in pantalla(): return True
        time.sleep(.4)
    return False
PID = [""]
def cierres():
    """Cierres de esta app. Los de otras (Chrome, Mensajes) se anotan, pero no cuentan"""
    l = sh("logcat -d -b main,crash,system").splitlines(); mios = []
    for i, x in enumerate(l):
        if "FATAL EXCEPTION" in x or "Fatal signal" in x:
            y = " ".join(l[i:i + 3]); di("  cierre: " + y[:300])
            if APP in y or "lalocf" in y or APP[-15:] in y: mios.append(y)
    return mios
def viva():
    """Si la app se cerró sola no tiene caso seguir: lo demás fallaría en cadena"""
    p = sh(f"pidof {APP}").strip()
    if PID[0] and p != PID[0]: di(f"FALLA la app se cerró sola ({PID[0]} -> {p})"); fallas.append("cierre"); foto("cierre"); sys.exit(1)
    PID[0] = p
@atexit.register
def guardar_registro():
    log = sh("logcat -d"); open("capturas/logcat.txt", "w").write("\n".join(l for l in log.splitlines() if "NodeInfoDumper" not in l and ("WifiDriver" in l or "AndroidRuntime" in l or "DEBUG" in l or APP in l))[-200000:]); open("capturas/cerebro.xml", "w").write(sh(f"run-as {APP} cat shared_prefs/cerebro.xml"))
# Si va volando, la app pregunta antes de esto
CANDADO = ("Prender mi red", "Abrir la red", "Desconectar", "Regresar a este")
def tocar(texto, s=15):
    fin = time.time() + s
    while time.time() < fin:
        for n in re.findall(r"<node[^>]+>", pantalla()):
            if f'text="{texto}"' in n or f'content-desc="{texto}"' in n:
                a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.6)
                if texto in CANDADO and "Tu internet va volando" in fresca(): tocar("Seguir de todos modos")
                return True
        time.sleep(.4)
    di(f"  no encontré «{texto}»"); return False
def revisar(ok, q):
    di(("BIEN  " if ok else "FALLA ") + q)
    if not ok: fallas.append(q); foto(f"falla{len(fallas)}")

sh("logcat -G 16M"); subprocess.Popen("adb logcat -v time -s WifiDriver AndroidRuntime:E > capturas/driver.txt", shell=True); di(adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk").strip())
adb("reverse", "tcp:9999", "tcp:9999")
sh("settings put global hide_error_dialogs 1")       # si se traba el lanzador del emulador, su aviso tapa la app. Los cierres de la app se buscan en el registro
sh("settings put secure immersive_mode_confirmations confirmed")      # el aviso de Android de pantalla completa tapaba el tablero
# Siempre a mediodía: una prueba deja a Chrome sin internet de 11 pm a 7 am, y corriendo de madrugada tiraba a las demás
h = 13 - time.gmtime().tm_hour; h += 24 if h < -11 else 0; sh(f"cmd alarm set-timezone Etc/GMT{-h:+d}" if h else "cmd alarm set-timezone Etc/GMT"); time.sleep(1); hora = sh("date +%H").strip(); print("hora del teléfono:", hora)
if hora not in ("12", "13", "14"): sh(f"su 0 setprop persist.sys.timezone Etc/GMT{-h:+d}"); print("con setprop:", sh("date +%H").strip())
sh("settings put system screen_off_timeout 1800000"); sh("cmd uimode night yes"); sh("settings put global hide_error_dialogs 1")
C = "app/src/main/cpp"; open("/tmp/t.c", "w").write('#include "rx_hdr_extract.h"\n#include <stdio.h>\nint main(void){printf("%zu %zu",sizeof(struct rx_vector_1),sizeof(((struct rx_vector_1*)0)->he));}')
subprocess.check_call(["gcc", f"-I{C}/shim", f"-I{C}/vendor", "/tmp/t.c", "-o", "/tmp/t"]); v = subprocess.check_output(["/tmp/t"]).decode().split()
def bajar(n=1):
    for _ in range(n): sh("input swipe 540 1700 540 700 250"); time.sleep(.5)
def subir():
    # despacio: en un emulador cargado, un deslizón corto encima de «Desconectar» puede contar como toque
    for _ in range(2): sh("input swipe 540 700 540 2000 450"); time.sleep(.4)
def atras(): sh("input keyevent BACK"); time.sleep(.7)
def herramienta(t): viva(); directo(t); time.sleep(.6)
def en3d(n):
    """Cambia al dibujo en volumen, lo gira con el dedo y regresa al plano"""
    tocar("Dibujo en 3D"); time.sleep(3.5); foto(n + "a"); sh("input swipe 300 560 620 600 350"); time.sleep(.25); foto(n + "b"); time.sleep(1); bien = re.search(r'content-desc="Dibujo en 3D"[^>]*selected="true"', pantalla()) is not None
    revisar(bien, "muestra el dibujo en 3D"); tocar("Dibujo plano"); time.sleep(1)
def clave(t):
    """Escribe, enciende el ojo y comprueba: un emulador cargado a veces revuelve las teclas"""
    tocar("Mostrar contraseña" if "Mostrar contraseña" in pantalla() else "Mostrar clave")
    for _ in range(5):
        for k in t: sh("input keyevent SPACE" if k == " " else f"input text {k}")
        time.sleep(.5); m = re.search(r'text="([^"]*)"[^>]*class="android.widget.EditText"', pantalla()); hay = m.group(1) if m else ""
        if hay == t: return
        di(f"  se escribió «{hay}» en vez de «{t}»"); sh("input keyevent MOVE_END"); [sh("input keyevent DEL") for _ in range(len(hay) + 2)]
def copia():
    tocar("Ajustes"); time.sleep(.8); foto("40-ajustes"); bajar(); foto("41-ajustes2"); bajar(2); foto("42-ajustes3"); subir(); subir()
    bajar_a("Redes guardadas", 14); time.sleep(.8); foto("43-contrasenas"); tocar("Hacer una copia"); time.sleep(1); clave("clave99"); foto("44-clave"); tocar("Hacer la copia"); ver("contrasenas.wifidriver", 40); time.sleep(1); foto("45-compartir")
    sh("mkdir -p /sdcard/Download"); open("/tmp/copia", "wb").write(adb("exec-out", "run-as", APP, "cat", "cache/contrasenas.wifidriver", bin=True)); adb("push", "/tmp/copia", "/sdcard/Download/contrasenas.wifidriver"); atras(); time.sleep(1)
    revisar(open("/tmp/copia", "rb").read(4) == b"WFD1" and b"secreto123" not in open("/tmp/copia", "rb").read(), "la copia sale cifrada")
    for _ in range(4):
        if 'text="Olvidar"' in pantalla(): tocar("Olvidar"); time.sleep(1)
    revisar("Hacer una copia" not in pantalla(), "olvida la red"); tocar("Traer una copia"); time.sleep(3); tocar("Show roots"); time.sleep(1); tocar("Downloads"); time.sleep(2); foto("46-escoger"); tocar("contrasenas.wifidriver"); time.sleep(1.5); clave("clave99"); time.sleep(.5); tocar("Traer contraseñas"); time.sleep(.5); foto("46b-clave"); revisar(ver("Olvidar", 40), "la copia regresa las contraseñas"); foto("47-traida"); atras()
ULTIMO = os.environ.get("ULTIMO") == "true"        # "[ultimo]": nada más la función que se acaba de escribir
NUEVO = ULTIMO or os.environ.get("NUEVO") == "true"        # "[nuevo]": solo lo de la última tanda
RAPIDO = NUEVO or os.environ.get("RAPIDO") == "true"      # "[rapido]" en el mensaje del commit: solo lo nuevo
def bajar_a(t, veces=8):
    """Baja hasta que se vea el texto y lo toca"""
    for _ in range(veces):
        for n in re.findall(r"<node[^>]+>", pantalla()):
            if f'text="{t}"' in n or f'content-desc="{t}"' in n:
                a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
                if 200 < b and d < 2200 and d > b: sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.7); return True
        sh("input swipe 540 1500 540 950 300"); time.sleep(.6)
    revisar(False, f"encuentra «{t}»"); return False
def punto(desc, fx, fy):
    m = re.search(r'content-desc="' + desc + r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', pantalla())
    if not m: revisar(False, f"se ve «{desc}»"); return
    a, b, c, d = map(int, m.groups()); sh(f"input tap {int(a + (c - a) * fx)} {int(b + (d - b) * fy)}"); time.sleep(.8)
def sumar():
    """Dos internet a la vez: el del adaptador simulado y el Wi-Fi del propio emulador"""
    paso = lambda: [int(m.group(1)) for m in re.finditer(r"por el otro lado pasaron (\d+) KB en (\d+) conexiones", sh("logcat -d -s WifiDriver"))]
    herramienta("Sumar dos internet"); foto("99-suma-apagada"); tocar("Los dos"); revisar(ver("Sumando", 20), "encuentra el segundo internet"); time.sleep(3); foto("99a-suma"); sh("am force-stop com.android.chrome"); sh("am set-debug-app --persistent com.android.chrome"); sh("echo 'chrome --disable-fre --no-first-run --no-default-browser-check' > /data/local/tmp/chrome-command-line")
    for u in ("neverssl.com", "example.com", "info.cern.ch", "httpforever.com", "www.gnu.org"): sh(f"am start -a android.intent.action.VIEW -d http://{u} com.android.chrome"); time.sleep(5)
    foto("99b-chrome"); sh(f"am start -n {APP}/.Principal"); time.sleep(2); foto("99c-suma"); n = len(paso()); tocar("Adaptador"); time.sleep(1.5); v = paso(); di(f"  suma: {v}"); revisar(len(v) > n and v[-1] > 0, "conexiones de una app salen por el otro internet"); atras()
def nuevas14():
    """Lo de la 1.0.0-3: tope de verdad, sumar, el mejor lugar, enlace malo y salud. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    s("Tu tope de verdad"); foto("600-tope"); arriba("Medir 30 segundos"); time.sleep(9); foto("600b-midiendo"); time.sleep(12); foto("600c-midiendo"); revisar(ver("En descargas", 60), "mide el tope de verdad"); time.sleep(1); foto("601-tope"); bajar(); foto("601b-tope"); atras(); g = [l for l in guardadas() if '"n":"Tope en' in l]; di("  " + (g[0][:500] if g else "nada")); revisar(bool(g) and "Lo más alto" in g[0], "y lo guarda con su promedio y lo más alto")
    s("Sumar dos internet"); foto("610-suma"); arriba("¿Me conviene sumar?"); time.sleep(14); foto("610b-midiendo"); time.sleep(34); foto("610c-midiendo"); revisar(ver("Juntos: ", 80), "compara uno, otro y los dos juntos"); time.sleep(1.5); foto("611-resultado"); revisar("mismo internet" in baja_a("mismo internet", 5), "y si las dos redes son el mismo internet, lo dice"); foto("611c-mismo"); revisar("Los dos juntos" in baja_a("Los dos juntos", 9), "con una barra por camino"); bajar(); foto("611b-suma"); g = [l for l in guardadas() if "¿Conviene sumar?" in l]; di("  " + (g[0][:2600] if g else "nada")); di("  " + sh("logcat -d -s WifiDriver | grep 'tope: fila'")[-200:]); revisar(bool(g), "y queda guardado")
    camino(1); revisar(ver("Sumando", 20), "se quedan los dos"); time.sleep(1); foto("612-los-dos"); camino(2); time.sleep(2); foto("612b-solo-wifi"); revisar(ver("El adaptador espera", 25), "y se puede escoger solo uno"); camino(0); time.sleep(1); inicio(); revisar(ver("Conectado a Casa Lalo", 6), "la conexión sigue igual"); viva()
    # el mejor lugar: la página se mueve siempre, así que se toca por lugar
    s("El mejor lugar", 6); foto("620-lugar"); p = ""
    for _ in range(6): p = p if "Guardar este lugar" in p else fresca()
    di(f"  se leyó {len(p)}"); m = re.search(r'text="Guardar este lugar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', p); y = (int(m[2]) + int(m[4])) // 2 if m else 1340; sh(f"input tap 540 {y}"); time.sleep(3); foto("620b-quieto"); time.sleep(6); foto("620c-nombre"); arriba("En la mesa"); time.sleep(1.5); foto("621-guardado"); x = ajuste("lugares_Casa Lalo") or ""; di(f"  {x[:300]}"); revisar("En la mesa" in x, "guarda cuánto rinde en ese lugar"); inicio()
    # enlace malo, con la señal igual de buena
    open("/tmp/enlace_malo", "w").close(); [subprocess.Popen(["adb", "shell", "ping -c 1700 -i 0.2 -s 1200 192.168.50.1 >/dev/null"]) for _ in range(3)]; fin = time.time() + 330; ok = False
    while time.time() < fin and not ok: time.sleep(5); ok = "aviso: El enlace se puso malo" in sh("logcat -d -s WifiDriver")
    os.remove("/tmp/enlace_malo"); revisar(ok, "avisa si el enlace se pone malo aunque la señal sea buena"); di("  " + sh(f"run-as {APP} cat files/calidad.csv")[-300:].replace("\n", " / ")); sh("cmd statusbar expand-notifications"); time.sleep(1.5); foto("630-aviso"); sh("cmd statusbar collapse"); time.sleep(1.5); sh("cmd statusbar collapse"); time.sleep(1); inicio()
    # salud
    s("Salud del adaptador", 2); foto("640-salud"); p = fresca(); revisar("Veces que se trabó" in p or "Todavía no sé" in p, "dice cómo está el adaptador"); atras(); s("Tablero", 2); foto("641-tablero"); atras(); inicio(); viva()

def baja_a(t, veces=8):
    for _ in range(veces):
        p = fresca()
        if t in p: return p
        sh("input swipe 540 1900 540 1250 400"); time.sleep(.7)
    return fresca()
def camino(k):
    """Escoge el camino por lugar: con las velocidades moviéndose, a veces la pantalla no se puede leer. Reintenta hasta que quede"""
    quiero = [("false", None), ("true", "false"), ("true", "true")][k]
    for _ in range(4):
        subir(); sh(f"input tap {(220, 540, 857)[k]} 1105"); time.sleep(1.5)
        if (ajuste("suma") or "false") == quiero[0] and (k == 0 or (ajuste("sumaSolo") or "false") == quiero[1]): return True
    di(f"  no se pudo escoger el camino {k}: {ajuste('suma')} {ajuste('sumaSolo')}"); return False
def nuevas15():
    """Lo de la 1.0.0-4: los tres caminos de verdad, el respaldo y compartir el resultado. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); por = lambda: (re.search(r"dev (\w+)", sh("ip route get 8.8.8.8")) or [0, "?"])[1]; inicio()
    def hasta(q, s=45):
        fin = time.time() + s
        while time.time() < fin:
            if q(): return True
            time.sleep(1)
        return False
    vpn = lambda: (re.search(r"NetworkAgentInfo\{[^\n]*VPN[^\n]*?Transports: ([A-Z|]+)", sh("dumpsys connectivity")) or [0, "?"])[1]
    sh("svc wifi enable"); s("Sumar dos internet"); foto("700-sumar"); di(f"  antes: sale por {por()}, abajo {vpn()}"); revisar(por().startswith("tun"), "de fábrica todo va por el adaptador")
    camino(1); time.sleep(.2); foto("701-cambiando"); revisar(ver("Sumando", 25), "cambia a los dos sin salir de la app"); time.sleep(2); foto("702-los-dos"); di(f"  los dos: sale por {por()}, abajo {vpn()}"); revisar("WIFI" in vpn(), "y Android ve el Wi-Fi junto a la llave"); foto("703-aparatos"); revisar("192.168.50" in baja_a("192.168.50", 9), "enseña la dirección de cada aparato"); subir()
    camino(2); revisar(hasta(lambda: por() == "wlan0"), "en Wi-Fi las apps van directo, sin pasar por el adaptador"); time.sleep(3); foto("704-wifi"); revisar(ver("El adaptador espera", 10), "y el adaptador se queda de respaldo"); inicio(); time.sleep(1); foto("705-inicio"); revisar("En espera" in pantalla(), "el inicio lo dice")
    revisar(chrome("http://example.com/?w"), "y las páginas abren"); sh(f"am start -n {APP}/.Principal"); time.sleep(1)
    # el Wi-Fi sigue conectado pero se queda sin internet
    di("  " + sh("su 0 iptables -I OUTPUT -o wlan0 -p tcp --dport 443 -j REJECT").strip()); revisar(hasta(lambda: por().startswith("tun"), 90), "si el Wi-Fi se queda sin internet, lo cubre el adaptador"); s("Sumar dos internet"); foto("706-cubre"); sh("su 0 iptables -D OUTPUT -o wlan0 -p tcp --dport 443 -j REJECT"); revisar(hasta(lambda: por() == "wlan0", 90), "y al regresar, vuelve al Wi-Fi")
    sh("svc data disable; svc wifi disable"); revisar(hasta(lambda: por().startswith("tun"), 30), "si el Wi-Fi se apaga, también"); time.sleep(2); foto("707-sin-wifi"); sh("svc wifi enable; svc data enable"); revisar(hasta(lambda: por() == "wlan0", 90), "y regresa solo"); camino(0); revisar(hasta(lambda: por().startswith("tun"), 20), "y de vuelta al adaptador"); ver("Todo va por el adaptador", 15); foto("708-adaptador")
    s("Tu tope de verdad"); arriba("Los dos"); arriba("Medir 30 segundos" if "Medir 30 segundos" in pantalla() else "Medir otra vez"); time.sleep(36); revisar(ver("Puso el adaptador", 40), "el tope de los dos dice cuánto puso cada uno"); foto("710-tope"); bajar(); foto("710b-tope"); revisar(ver("Compartir este resultado", 5), "y se puede compartir"); g = [l for l in guardadas() if '"n":"Tope en' in l]; di("  " + (g[0][:900] if g else "nada")); inicio(); revisar(ver("Conectado a Casa Lalo", 6), "la conexión no se cayó"); viva()

class Archivo(http.server.BaseHTTPRequestHandler):
    """Un sitio con un archivo de 48 MB, que da 200 KB/s por conexión y acepta pedazos"""
    protocol_version = "HTTP/1.1"; D = random.Random(8).randbytes(48 << 20); vistos = []; llaves = []; dentro = [0]; negadas = [0]; lk = threading.Lock()
    def log_message(self, *a): pass
    def do_GET(self):
        if self.path == "/sitio":
            b = """<html><head><meta name=viewport content="width=device-width"><title>Sitio de prueba</title></head><body style="font:18px sans-serif;padding:24px"><h2>Sitio de prueba</h2><p><a href="/llave.zip">Bajar con llave</a></p><p><a href="/pocas.zip">Bajar de a pocas</a></p><p><a href="/pagina">Otra pagina</a></p><video src="/video.mp4" width=200></video></body></html>""".encode(); self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8"); self.send_header("Set-Cookie", "llave=abre7; Path=/"); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b); return
        if self.path in ("/llave.zip", "/pocas.zip"):
            chico = self.path == "/llave.zip"; bien = "llave=abre7" in self.headers.get("Cookie", "") if chico else True; type(self).llaves.append((self.path, bien, self.headers.get("Referer"))); D = self.D[:(6 if chico else 12) << 20]
            if not bien: self.send_response(403); self.send_header("Content-Length", "0"); self.end_headers(); return
            with self.lk: lleno = not chico and self.dentro[0] >= 2; self.dentro[0] += not chico and not lleno
            if lleno: self.negadas[0] += 1; self.send_response(503); self.send_header("Content-Length", "0"); self.end_headers(); return
            try:
                m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", "")); a, b = (int(m[1]), int(m[2]) + 1 if m[2] else len(D)) if m else (0, len(D)); b = min(b, len(D)); self.send_response(206 if m else 200); self.send_header("Content-Type", "application/zip"); self.send_header("ETag", '"dos"'); self.send_header("Content-Disposition", f'attachment; filename="{self.path[1:]}"'); self.send_header("Content-Length", str(b - a))
                if m: self.send_header("Content-Range", f"bytes {a}-{b - 1}/{len(D)}")
                self.end_headers()
                for o in range(a, b, 40_000): self.wfile.write(D[o:min(o + 40_000, b)]); time.sleep(.1)
            except OSError: pass
            finally:
                if not chico:
                    with self.lk: self.dentro[0] -= 1
            return
        if self.path == "/pagina": b = b"<html>hola</html>"; self.send_response(200); self.send_header("Content-Type", "text/html"); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b); return
        if self.path == "/ir": self.send_response(302); self.send_header("Location", "/video.bin"); self.send_header("Content-Length", "0"); self.end_headers(); return
        n = len(self.D); m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", "")); a, b = (int(m[1]), int(m[2]) + 1 if m[2] else n) if m else (0, n); b = min(b, n); self.vistos.append((a, b))
        self.send_response(206 if m else 200); self.send_header("Content-Type", "application/octet-stream"); self.send_header("ETag", '"uno"'); self.send_header("Content-Length", str(b - a)); self.send_header("Content-Disposition", "attachment; filename=\"prueba.bin\"; filename*=UTF-8''canci%C3%B3n%20de%20prueba.bin")
        if m: self.send_header("Content-Range", f"bytes {a}-{b - 1}/{n}")
        self.end_headers()
        try:
            for o in range(a, b, 20_000): self.wfile.write(self.D[o:min(o + 20_000, b)]); time.sleep(.1)
        except OSError: pass
def nuevas16():
    """Lo de la 1.0.0-5: el navegador, bajar con la sesión de la página, partes según el peso y sitios que dejan pocas conexiones"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio(); sh("rm -f '/sdcard/Download/WiFi Driver/'*")
    try: x = http.server.ThreadingHTTPServer(("127.0.0.1", 8099), Archivo); threading.Thread(target=x.serve_forever, daemon=True).start()
    except OSError: pass
    def listo(n, m, seg):
        fin = time.time() + seg; D = Archivo.D[:m << 20]
        while time.time() < fin:
            time.sleep(3); d = adb("exec-out", f"cat '/sdcard/Download/WiFi Driver/{n}'", bin=True)
            if len(d) == len(D) and hashlib.sha256(d).digest() == hashlib.sha256(D).digest(): return True
        di(f"  {n}: {len(d)} de {len(D)}"); return False
    s("Navegador", 2); foto("800-navegador"); revisar(ver("¿Qué vas a bajar?", 8), "abre el navegador con sus favoritos"); tocar("Buscar en Google"); time.sleep(1); sh("input text '10.99.2.2:8099/sitio'"); time.sleep(1); foto("801-escribe"); revisar("Ir a 10.99" in fresca(), "propone ir a la dirección o buscarla"); sh("input keyevent 66")
    revisar(ver("Bajar con llave", 20), "abre una página"); time.sleep(1); foto("802-pagina"); tocar("Bajar con llave"); revisar(ver("¿Lo bajo?", 12), "al tocar una descarga pregunta"); foto("803-pregunta"); p = pantalla(); revisar("llave.zip" in p and "partes a la vez" in p, "dice qué es y en cuántas partes va"); tocar("Bajar ahora"); time.sleep(5); foto("804-bajando"); revisar(listo("llave.zip", 6, 60), "la baja con la sesión de la página y queda idéntica"); di(f"  {Archivo.llaves[:3]}")
    sh("input tap 540 1000"); time.sleep(.5); tocar("Más opciones"); time.sleep(.8); foto("805-menu"); tocar("Archivos en esta página"); revisar(ver("video.mp4", 8), "encuentra los archivos que trae la página"); foto("806-archivos"); atras()
    tocar("Bajar de a pocas"); ver("¿Lo bajo?", 12); tocar("Bajar ahora"); time.sleep(4); tocar("Tus descargas"); time.sleep(4); foto("807-partes"); revisar(listo("pocas.zip", 12, 120), "si el sitio deja pocas conexiones, sigue con las que acepte"); di(f"  negadas {Archivo.negadas[0]}"); time.sleep(1); foto("808-lista"); atras(); time.sleep(1)
    tocar("Otra pagina"); ver("hola", 10); atras(); revisar(ver("Bajar con llave", 10), "regresar va a la página anterior y no se sale"); tocar("Inicio del navegador"); time.sleep(1.2); foto("809-inicio"); revisar("Hace poco" in baja_a("Hace poco", 3), "recuerda por dónde se anduvo"); subir()
    tocar("Buscar en Google"); time.sleep(1); sh("input text 'mods%sfnf'"); sh("input keyevent 66"); time.sleep(9); foto("810-google"); revisar("google" in fresca(), "busca en Google"); tocar("Más opciones"); tocar("Ajustes del navegador"); time.sleep(1.2); foto("811-ajustes"); revisar("Navegar sin rastro" in fresca(), "tiene sus ajustes aparte"); atras(); inicio(); viva()
    compartir("http://10.99.2.2:8099/video.bin"); time.sleep(9); foto("812-partes"); revisar(ver("Lista · 50", 90), "un enlace compartido empieza solo y termina"); foto("813-listo"); compartir("http://10.99.2.2:8099/llave.zip"); revisar(ver("¿Lo bajo?", 25), "si el sitio no deja, abre el navegador y desde ahí sí"); foto("814-con-permiso"); atras(); inicio(); revisar(ver("Conectado a Casa Lalo", 8), "y la conexión sigue"); viva()
def uid_de(k): return (re.search(rf"package:{re.escape(k)} uid:(\d+)", sh(f"pm list packages -U {k}")) or [0, "0"])[1]
def por_de(k): return (re.search(r"dev (\w+)", sh(f"ip route get 8.8.8.8 uid {uid_de(k)}")) or [0, "?"])[1]
def zip_de(malo=False):
    b = io.BytesIO(); z = zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED); z.writestr("mods/uno.txt", b"hola " * 300_000); z.writestr("mods/dos.bin", Archivo.D[:2 << 20], zipfile.ZIP_STORED); z.close(); x = bytearray(b.getvalue())
    if malo: x[len(x) // 2] ^= 1
    return bytes(x)
class Mas(http.server.BaseHTTPRequestHandler):
    """Archivos buenos y dañados, y un video de 20 MB con su índice al final, a 60 KB/s por conexión"""
    protocol_version = "HTTP/1.1"; F = {}; pidio = []
    def log_message(self, *a): pass
    def do_GET(self):
        d = self.F.get(self.path)
        if d is None: self.send_response(404); self.send_header("Content-Length", "0"); self.end_headers(); return
        m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", "")); a, b = (int(m[1]), int(m[2]) + 1 if m[2] else len(d)) if m else (0, len(d)); b = min(b, len(d)); self.pidio.append((self.path, a, b)); n = self.path[1:]
        self.send_response(206 if m else 200); self.send_header("Content-Type", "text/html; charset=utf-8" if n.endswith("html") else "video/mp4" if n.endswith("mp4") else "application/zip"); self.send_header("ETag", f'"{n}"'); self.send_header("Content-Length", str(b - a))
        if m: self.send_header("Content-Range", f"bytes {a}-{b - 1}/{len(d)}")
        self.end_headers()
        try:
            for o in range(a, b, 25_000): self.wfile.write(d[o:min(o + 25_000, b)]); time.sleep(.4 if n == "peli.mp4" else .1)
        except OSError: pass
def nuevas17():
    """Lo de la 1.0.0-7: repartir trabajos, las redes de la casa, descargas que se revisan y se ven, y pestañas. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    def hasta(q, seg=30):
        fin = time.time() + seg
        while time.time() < fin:
            if q(): return True
            time.sleep(1)
        return False
    # cada internet lo suyo
    CH = "com.android.chrome"; sh("svc wifi enable"); s("Sumar dos internet"); camino(1); ver("Sumando", 25); time.sleep(1); foto("900-dos"); tocar("Cada uno lo suyo"); revisar(ver("Cada internet hace lo suyo", 15), "se puede repartir en vez de sumar"); time.sleep(3); foto("901-reparto"); p = fresca()
    revisar("Videos y series" in p and "Descargas" in p, "enseña los trabajos de cada lado"); revisar(hasta(lambda: por_de(CH).startswith("tun")), "de inicio navegar va por el adaptador"); di(f"  chrome {por_de(CH)}, drive {por_de('com.google.android.apps.docs')}"); revisar(por_de("com.google.android.apps.docs") == "wlan0", "y Drive, que descarga, por el Wi-Fi")
    m = re.search(r'content-desc="Navegar, por el adaptador[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', p); revisar(bool(m), "la ficha dice por dónde va")
    if m: a, b, c, d = map(int, m.groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.25); foto("902-brinca"); revisar(hasta(lambda: por_de(CH) == "wlan0"), "al tocar «Navegar» Chrome pasa al Wi-Fi"); time.sleep(1); foto("903-pasada")
    revisar(chrome("http://example.com/?r"), "y sus páginas abren"); sh(f"am start -n {APP}/.Principal"); time.sleep(1.5); tocar("Invertir"); revisar(hasta(lambda: por_de(CH).startswith("tun")), "el botón invierte los dos"); revisar(hasta(lambda: por_de("com.google.android.apps.docs").startswith("tun")), "y las descargas también cambian de lado"); time.sleep(1); foto("904-invertido")
    revisar("Invertir internet" in sh("dumpsys notification --noredact"), "la notificación trae el botón de invertir"); sh("input swipe 540 1700 540 1300 400"); time.sleep(.6); foto("905-opciones"); bajar_a("Combinaciones listas"); time.sleep(.8); foto("906-combinaciones"); arriba("Todo al Wi-Fi"); revisar(hasta(lambda: por_de(CH) == "wlan0" and por_de("com.google.android.apps.docs") == "wlan0"), "«Todo al Wi-Fi» manda todas"); time.sleep(1); subir(); foto("907-todo-wifi")
    bajar_a("App por app"); revisar(ver("Buscar una app", 10), "abre app por app"); time.sleep(3); foto("908-por-app"); sh("input text chrome"); time.sleep(1.2); m = re.search(r'content-desc="Chrome, por Wi-Fi"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', fresca())
    if m: a, b, c, d = map(int, m.groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(1); foto("909-chrome")
    revisar(hasta(lambda: por_de(CH).startswith("tun") and por_de("com.google.android.apps.docs") == "wlan0"), "y una sola app se puede cambiar"); sh("input keyevent 111"); atras(); subir()
    sh("svc wifi disable"); revisar(hasta(lambda: por_de("com.google.android.apps.docs").startswith("tun")), "si el Wi-Fi se va, el adaptador lo cubre"); sh("svc wifi enable"); revisar(hasta(lambda: por_de("com.google.android.apps.docs") == "wlan0", 60), "y al regresar, cada quien a lo suyo"); bajar_a("Que la app decida"); time.sleep(16); foto("910-decide"); revisar("más parejo" in baja_a("más parejo", 2), "la app puede decidir midiendo los dos")
    # descarga de esta app por el lado de las descargas
    subir(); tocar("Sumar velocidad"); time.sleep(2); foto("911-suma-otra-vez"); revisar(hasta(lambda: por_de("com.google.android.apps.docs").startswith("tun")), "al volver a sumar ninguna queda aparte"); camino(0); inicio()
    # las redes de la casa
    s("Tu red dibujada", 9); foto("920-tu-red"); p = fresca(); revisar("Este teléfono" in p and "Adaptador" in p, "dibuja la red de la casa"); time.sleep(1); foto("921-tu-red"); m = re.search(r'content-desc="Adaptador, [^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', p)
    if m: a, b, c, d = map(int, m.groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(1); foto("922-toca"); atras()
    bajar(); foto("923-tu-red"); atras(); s("Canales de tus redes", 5); foto("924-canales"); revisar("Casa Lalo, canal 6" in baja_a("Casa Lalo, canal 6", 2), "enseña el canal de cada red"); atras(); s("La mejor de tus redes", 2); foto("925-mejor"); arriba("Comparar mis redes"); time.sleep(3); foto("926-comparando"); hasta(lambda: "Cancelar" not in fresca(), 90); time.sleep(1); foto("927-comparada"); inicio(); revisar(ver("Conectado a Casa Lalo", 20), "al terminar de comparar sigue conectado")
    # descargas: bueno, dañado, del otro aparato y ver mientras baja
    Mas.F.update({"/bueno.zip": zip_de(), "/malo.zip": zip_de(True)})
    for i in range(1, 5): Mas.F[f"/p{i}.html"] = f"""<html><head><meta name=viewport content="width=device-width"><meta name=theme-color content="#7a3cff"><title>Pagina {i}</title></head><body style="font:18px sans-serif;padding:24px"><h2>Pagina numero {i}</h2><p><a href="/p{i % 4 + 1}.html" style="font-size:40px">Ir a la otra</a></p>{"<p>renglon de relleno para bajar</p>" * 90}</body></html>""".encode()
    try: x = http.server.ThreadingHTTPServer(("127.0.0.1", 8098), Mas); threading.Thread(target=x.serve_forever, daemon=True).start()
    except OSError: pass
    try: x = http.server.ThreadingHTTPServer(("127.0.0.1", 8099), Archivo); threading.Thread(target=x.serve_forever, daemon=True).start()
    except OSError: pass
    U = "http://10.99.2.2:8098"; compartir(f"{U}/bueno.zip"); revisar(ver("archivos de adentro y están bien", 60), "revisa un ZIP al terminar y dice que está bien"); foto("930-bien"); compartir(f"{U}/malo.zip"); revisar(ver("Está dañado", 60), "y avisa si llegó dañado"); time.sleep(1); foto("931-danado"); revisar("Otra vez" in fresca(), "con botón para bajarlo otra vez")
    r = sh("ls '/sdcard/Download/WiFi Driver'"); revisar("bueno.zip" in r and "uno.txt" not in r, "sin descomprimir ni mover nada")
    adb("forward", "tcp:47815", "tcp:47815"); s("Mi otro aparato", 1.5)
    if "Mostrar mi código" not in pantalla(): bajar_a("Separarlos"); time.sleep(1); arriba("Separar"); time.sleep(1); subir()
    arriba("Mostrar mi código"); time.sleep(2.5); m = re.search(r'content-desc="Código ([a-z0-9 ]+)"', pantalla())
    if m:
        import pareja; k = base64.b64decode(pareja.pide(pareja.llave(m.group(1).replace(" ", "")), {"q": "enlace", "n": "Mi tablet"}, 2)["l"]); time.sleep(1); r = pareja.pide(k, {"q": "tienes", "u": f"{U}/bueno.zip", "n": "bueno.zip", "t": len(Mas.F["/bueno.zip"]), "k": ""}); revisar(r.get("si") is True, "el otro aparato puede preguntar si ya está")
        # la app se tiene a sí misma como «el otro»: así se prueban los dos lados
        n = len(Mas.pidio); compartir(f"{U}/bueno.zip"); time.sleep(5); foto("932-del-otro"); y = [q for q in Mas.pidio[n:] if q[0] == "/bueno.zip"]; di(f"  pidió {y}"); revisar(sum(b - a for _, a, b in y) < 1000, "si el otro ya lo tiene, no se baja otra vez de internet"); d = adb("exec-out", "cat '/sdcard/Download/WiFi Driver/bueno (1).zip'", bin=True); revisar(d == Mas.F["/bueno.zip"], "y llega idéntico")
    else: revisar(False, "da el código para enlazar")
    sh("rm -f /sdcard/g.mp4"); h = subprocess.Popen(["adb", "shell", "screenrecord --time-limit 12 --bit-rate 6000000 --size 720x1280 /sdcard/g.mp4"]); s("Tu día en 3D", 4); atras(); s("Reposo", 5); atras(); h.wait(timeout=40); time.sleep(2); v = adb("exec-out", "cat /sdcard/g.mp4", bin=True); cajas = {}; o = 0
    while o + 8 <= len(v): t = struct.unpack(">I", v[o:o + 4])[0] or len(v) - o; cajas[v[o + 4:o + 8]] = (o, t); o += max(t, 8)
    di(f"  video {len(v)}, {cajas}")
    if b"moov" in cajas:
        # el índice se pasa al final, como lo dejan muchas cámaras, y en su lugar queda un hueco igual
        i, t = cajas[b"moov"]; indice = v[i:i + t]; v = v[:i] + struct.pack(">I", t) + b"free" + bytes(t - 8) + v[i + t:]; Mas.F["/peli.mp4"] = v + struct.pack(">I", 24 << 20) + b"free" + bytes((24 << 20) - 8) + indice; compartir(f"{U}/peli.mp4"); time.sleep(5); foto("933-ver"); sh("input tap 280 1446"); time.sleep(9); foto("934-viendo"); time.sleep(3); foto("935-viendo"); sh("input tap 540 400"); time.sleep(.5); foto("936-controles"); sh("input tap 780 2230"); time.sleep(4); foto("936b-brinco"); hasta(lambda: "ver: peli.mp4" in sh("logcat -d -s WifiDriver"), 60); foto("936c-ya"); r = sh("logcat -d -s WifiDriver"); revisar("ver: peli.mp4" in r and "ver: error" not in r, "lo abre aunque no haya terminado"); di("  " + " / ".join(l[-90:] for l in r.splitlines() if "ver:" in l)); sh("settings put system accelerometer_rotation 0"); atras(); time.sleep(1); revisar(ver("El video está completo", 90), "termina de bajar completo"); foto("937-video")
    s("Descargas", 1.5); bajar(2); foto("938-opciones"); revisar("Dejarle lugar a los demás" in baja_a("Dejarle lugar", 3), "se escoge cuándo ceder"); bajar_a("Siempre"); subir(); compartir("http://10.99.2.2:8099/otra.bin"); time.sleep(9); foto("939-cede"); revisar("le dejo lugar a tu casa" in sh("logcat -d -s WifiDriver"), "la descarga cede el paso"); foto("939b-cede"); bajar(2); bajar_a("Si uso algo"); subir()
    # navegador
    s("Navegador", 2); foto("940-inicio"); tocar("Buscar en Google"); time.sleep(1); sh("input text '10.99.2.2:8098/p1.html'"); time.sleep(1); sh("input keyevent 66"); revisar(ver("Pagina numero 1", 20), "abre la página"); time.sleep(1.5); foto("941-pagina"); m = re.search(r'text="Ir a la otra"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', pantalla()) or re.search(r'content-desc="Ir a la otra"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', pantalla())
    if m: a, b, c, d = map(int, m.groups()); X, Y = (a + c) // 2, (b + d) // 2; sh(f"input swipe {X} {Y} {X} {Y} 900"); time.sleep(1); foto("942-sostener"); arriba("Abrir en otra pestaña"); time.sleep(2.5)
    revisar("2 abiertas" in fresca() or "Pestañas, " in fresca(), "la abre en otra pestaña sin quitar la primera"); sh("input swipe 540 1700 540 700 300"); sh("input swipe 540 1700 540 700 300"); time.sleep(1); foto("943-plegada"); sh("input swipe 540 900 540 1500 300"); time.sleep(1); foto("944-regresa")
    m = re.search(r'content-desc="(Pestañas, [^"]*)"', fresca()); tocar(m[1] if m else "Pestañas"); time.sleep(1.2); foto("945-pestanas"); p = fresca(); di(f"  {re.findall(r'(?:Cerrar )(Pagina[^\"]*)', p)}"); revisar("Pagina 1" in p and "Pagina 2" in p, "enseña las pestañas abiertas"); tocar("Pagina 2"); revisar(ver("Pagina numero 2", 15), "y se pasa a la otra"); time.sleep(1); foto("946-la-otra")
    tocar("Más opciones"); time.sleep(.8); foto("947-menu"); tocar("Buscar en la página"); time.sleep(1); sh("input text relleno"); time.sleep(1.5); foto("948-buscar"); revisar("de 90" in fresca(), "busca dentro de la página"); tocar("Cerrar la búsqueda"); time.sleep(.8); tocar("Más opciones"); time.sleep(.8); tocar("Guardar para leer sin internet"); time.sleep(4); tocar("Inicio del navegador"); time.sleep(1.5); foto("949-inicio"); revisar("Para leer sin internet" in baja_a("Para leer sin internet", 3), "guarda la página completa")
    Mas.F.clear(); bajar_a("Para leer sin internet"); time.sleep(1); foto("950-guardadas"); arriba("Pagina 2"); time.sleep(3); foto("951-leer"); revisar(ver("Pagina numero 2", 10), "y se lee aunque el sitio ya no conteste"); atras(); atras(); time.sleep(1); m = re.search(r'content-desc="(Pestañas, [^"]*)"', fresca())
    if m: tocar(m[1]); time.sleep(1); tocar("Cerrar todas"); time.sleep(1); foto("952-cerradas")
    revisar(ver("¿Qué vas a bajar?", 8), "cerrar todas deja el inicio"); atras(); inicio(); revisar(ver("Conectado a Casa Lalo", 8), "y la conexión sigue"); viva()
    # comparar de verdad dos redes guardadas
    tocar("Desconectar"); ver("Adaptador listo", 15); sh("input swipe 540 1700 540 1000 300"); time.sleep(.8); bajar_a("Solo WPA3"); time.sleep(1); clave("secreto de lalo"); tocar("Conectar"); revisar(ver("Conectado a Solo WPA3", 25), "entra a la segunda red"); time.sleep(3)
    s("La mejor de tus redes", 2); subir(); arriba("Comparar mis redes" if "Comparar mis redes" in fresca() else "Comparar otra vez"); time.sleep(6); foto("960-comparando"); hasta(lambda: "Medido hace" in fresca(), 120); time.sleep(1); foto("961-comparadas"); p = fresca(); revisar("Aquí se quedó" in p and "Casa Lalo" in p and "Solo WPA3" in p, "entra a cada red, mide y dice en cuál se quedó"); inicio(); time.sleep(2)
    if "Conectado a Casa Lalo" not in pantalla(): tocar("Desconectar"); ver("Adaptador listo", 15); sh("input swipe 540 1700 540 1000 300"); time.sleep(.8); bajar_a("Casa Lalo"); time.sleep(2); foto("962-regresa")
    if "Mostrar contraseña" in pantalla(): clave("secreto123"); tocar("Conectar")
    subir(); revisar(ver("Conectado a Casa Lalo", 25), "y se regresa a la de siempre"); viva()
def servidor_wg(cuantos=2, notas={}, propio=False):
    """Un WireGuard de verdad, el del núcleo de Linux, en esta computadora. Regresa lo que Proton daría: un archivo por servidor"""
    r = lambda c, e=None: subprocess.run(c, shell=True, input=e, capture_output=True, text=True)
    r("sudo modprobe wireguard; sudo sysctl -w net.ipv4.ip_forward=1; sudo ip addr add 10.99.2.2/32 dev lo"); v = []        # esa dirección también se alcanza por el Wi-Fi del teléfono
    for k in range(1, cuantos + 1):
        sp = r("wg genkey").stdout.strip(); cp = r("wg genkey").stdout.strip(); sq = r("wg pubkey", sp).stdout.strip(); cq = r("wg pubkey", cp).stdout.strip(); psk = r("wg genpsk").stdout.strip(); open("/tmp/sp", "w").write(sp); open("/tmp/psk", "w").write(psk)
        x = r(f"sudo ip link del wgp{k}; sudo ip link add wgp{k} type wireguard && sudo ip addr add 10.77.{k}.1/24 dev wgp{k} && sudo wg set wgp{k} listen-port {51820 + k} private-key /tmp/sp peer {cq} preshared-key /tmp/psk allowed-ips 10.77.{k}.2/32 && sudo ip link set wgp{k} up && sudo iptables -t nat -A POSTROUTING -s 10.77.{k}.0/24 ! -o wgp{k} -j MASQUERADE && sudo iptables -P FORWARD ACCEPT"); di(f"  servidor {k}: {x.returncode} {x.stderr.strip()[-150:]}")
        v.append(f"[Interface]\n# Key for prueba {k}\n{notas.get(k, '')}PrivateKey = {cp}\nAddress = 10.77.{k}.2/32\nDNS = {f'10.77.{k}.1' if propio else '8.8.8.8'}\n\n[Peer]\n# XX#{k}\nPublicKey = {sq}\nPresharedKey = {psk}\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = 10.99.2.2:{51820 + k}\n")
    return v
def campo(t, k):
    """Escribe en el campo número k de la página de encima"""
    v = re.findall(r'<node[^>]*class="android.widget.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', fresca())
    if k >= len(v): revisar(False, f"hay campo {k}"); return
    a, b, c, d = map(int, v[k]); sh(f"input tap {(a + c) // 2 - 80} {(b + d) // 2}"); time.sleep(.6); sh("input keyevent MOVE_END"); sh("input keyevent --longpress " + " ".join(["DEL"] * 24)); sh(f"input text '{t}'"); time.sleep(.5); time.sleep(.3)
    if "mInputShown=true" in sh("dumpsys input_method"): sh("input keyevent BACK"); time.sleep(.6)
def nuevas18():
    """Lo de la 1.0.0-8: red oculta, IP fija, otra MAC, dibujos que se quedan, VPN propia y quién bloquea los anuncios. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    def hasta(q, seg=30):
        fin = time.time() + seg
        while time.time() < fin:
            if q(): return True
            time.sleep(1)
        return False
    ip = lambda: (re.search(r"inet (\S+?)/\d+[^\n]*tun", sh("ip -4 addr")) or [0, "?"])[1]; eco = lambda h, n=2: " 0% packet loss" in sh(f"ping -c {n} -i 0.4 -W 2 {h}")
    def por(k):
        x = lambda: int((subprocess.run(f"sudo wg show wgp{k} transfer", shell=True, capture_output=True, text=True).stdout.split() or [0, 0])[1]); a = x(); si = eco(f"10.77.{k}.1", 4); b = x(); di(f"  servidor {k}: +{b - a} bytes"); return si and b - a > 300
    # el dibujo se queda y se hace chico
    time.sleep(1); foto("1000-inicio"); revisar(ver("Otra IP", 5), "el inicio trae los atajos de la red"); sh("input swipe 540 1700 540 1100 400"); time.sleep(.8); foto("1001-desliza"); sh("input swipe 540 1700 540 700 400"); time.sleep(.8); foto("1002-chico"); m = re.search(r'text="WiFi Driver"[^>]*bounds="\[(\d+),(\d+)\]', fresca()); revisar(bool(m) and int(m[2]) < 300, "al deslizar, el dibujo y el nombre se quedan arriba")
    sh("input swipe 540 400 540 900 400"); time.sleep(.6); foto("1003-encima"); subir(); tocar("Dibujo en 3D"); time.sleep(3); sh("input swipe 540 1700 540 900 400"); time.sleep(.8); foto("1004-3d"); subir(); tocar("Dibujo plano"); time.sleep(1)
    for k, t in enumerate(("¿Qué módem es?", "Tu módem a tu gusto", "Repetidor", "Sumar dos internet")): s(t, 2.5); sh("input swipe 540 1700 540 1100 400"); time.sleep(.8); foto(f"101{k}-fijo"); atras()
    # como te ve la red
    inicio(); arriba("Esta red"); time.sleep(1.5); foto("1020-esta-red"); p = fresca(); m = re.search(r'text="([0-9A-F:]{17})"', p); fab = m[1] if m else ""; di(f"  MAC {fab}, IP {ip()}"); revisar(bool(fab), "dice la MAC y la IP de ahora"); sh("input swipe 540 1700 540 1000 400"); time.sleep(.6); foto("1021-opciones"); bajar(); foto("1022-mas"); subir()
    antes = ip(); arriba("Otra IP"); revisar(hasta(lambda: ip() not in (antes, "?")), "pide otra IP y el router se la da"); revisar(ver("Conectado a Casa Lalo", 20), "y sigue conectado"); di(f"  ahora {ip()}"); revisar(eco("8.8.8.8"), "con internet"); foto("1023-otra-ip")
    arriba("Esta red"); time.sleep(1); arriba("Otra MAC"); time.sleep(6); revisar(ver("Conectado a Casa Lalo", 25), "entra con otra MAC"); arriba("Esta red"); time.sleep(1.5); m = re.search(r'text="([0-9A-F:]{17})"', fresca()); di(f"  MAC {m[1] if m else None}"); revisar(bool(m) and m[1] != fab, "y la página enseña la nueva"); foto("1024-otra-mac"); revisar(eco("8.8.8.8"), "con internet también")
    bajar_a("Fija"); time.sleep(.6); foto("1025-fija"); bajar_a("Buscar una libre"); revisar(hasta(lambda: re.search(r'text="192.168.50.2[0-4][0-9]"', fresca()) or "No encontré una libre" in pantalla(), 30), "busca una IP libre"); di(f"  {re.findall(r'text=.(192[0-9.]+)', fresca())}"); campo("192.168.50.66", 0); tocar("DNS 1"); foto("1026-fija"); bajar_a("Guardar"); revisar(hasta(lambda: ip() == "192.168.50.66", 25), "la IP fija queda"); revisar(ver("Conectado a Casa Lalo", 20) and eco("8.8.8.8"), "con internet"); time.sleep(1)
    arriba("Esta red"); time.sleep(1.2); foto("1027-ya-fija"); bajar(3); time.sleep(.5); foto("1028-abajo"); bajar_a("Dejar todo como de fábrica"); revisar(hasta(lambda: ip() == "192.168.50.23", 25), "y regresa a como estaba"); ver("Conectado a Casa Lalo", 20)
    # una red que no se anuncia
    inicio(); bajar_a("Añadir red"); time.sleep(1.2); foto("1030-anadir"); campo("Escondida", 0); campo("noestoyaqui", 1); arriba("IP, MAC y nombre"); time.sleep(.8); foto("1031-opciones"); subir(); arriba("Esconder las opciones"); arriba("Conectar"); revisar(ver("Conectado a Escondida", 35), "entra a una red oculta"); time.sleep(1); foto("1032-oculta"); tocar("Desconectar"); ver("Adaptador listo", 15); sh("input swipe 540 1700 540 1000 300"); time.sleep(.8); foto("1033-lista"); bajar_a("Casa Lalo"); arriba("Conectar"); revisar(ver("Conectado a Casa Lalo", 25), "y regresa a la de siempre")
    # la VPN de la persona: la página arma el archivo ahí mismo, como hace Proton, y no deja pedirlo por la red
    c = servidor_wg(); import json
    for k, x in enumerate(c, 1): Mas.F[f"/vpn{k}.html"] = f"""<html><head><meta http-equiv="Content-Security-Policy" content="connect-src 'none'"><meta name=viewport content="width=device-width"><title>Cuenta {k}</title></head><body style="font:18px sans-serif;padding:24px"><h2>Configuracion {k}</h2><button style="font-size:40px" onclick='var b=new Blob([{json.dumps(x)}],{{type:"text/plain"}});var a=document.createElement("a");a.href=window.URL.createObjectURL(b);a.download="wg-XX-{k}.conf";a.dispatchEvent(new MouseEvent("click"))'>Descargar</button></body></html>""".encode()
    try: x = http.server.ThreadingHTTPServer(("127.0.0.1", 8098), Mas); threading.Thread(target=x.serve_forever, daemon=True).start()
    except OSError: pass
    s("Proton y otras VPN"); foto("1040-vpn"); bajar(2); foto("1041-como"); subir(); arriba("Agregar un servidor"); time.sleep(.8); foto("1042-agregar"); sh("input keyevent BACK"); time.sleep(.5)
    for k in (1, 2):
        s("Navegador", 2); tocar("Buscar en Google" if k == 1 or "Buscar en Google" in fresca() else "Buscar o escribir"); time.sleep(1); sh(f"input text '10.99.2.2:8098/vpn{k}.html'"); time.sleep(1); sh("input keyevent 66"); ver(f"Configuracion {k}", 20); time.sleep(2.5); sh("input tap 343 600"); bien = ver("Ya tengo tu servidor", 12); foto(f"104{2 + k}-guardada"); revisar(bien, f"reconoce la configuración {k} al descargarla")
        if not bien: sh(f"am start -n {APP}/.Principal --es vpnconf {base64.b64encode(c[k - 1].encode()).decode()} --es vpnnombre wg-XX-{k}"); time.sleep(1)
        if k == 1: arriba("Crear otro"); m = re.search(r'content-desc="(Pestañas, [^"]*)"', fresca()); tocar(m[1]) if m else None; time.sleep(1); arriba("Cerrar todas"); time.sleep(1); atras()
    arriba("Ir a prenderlo") if "Ir a prenderlo" in fresca() else s("Proton y otras VPN"); time.sleep(1); foto("1045-dos"); revisar("wg-XX-1" in fresca() and "wg-XX-2" in fresca(), "guarda los dos"); revisar(not por(1), "sin prenderla nada pasa por ella"); arriba("Prender"); time.sleep(.4); foto("1046-saludando")
    revisar(ver("Protegido por wg-XX-1", 25), "se conecta a un WireGuard de verdad"); time.sleep(5); foto("1047-protegido"); revisar(por(1), "se llega a la red de la VPN, por ella"); revisar(eco("192.168.50.1"), "y tu casa se sigue viendo"); di(subprocess.run("sudo wg show", shell=True, capture_output=True, text=True).stdout[-900:]); revisar(chrome("http://example.com/?v"), "las páginas abren por la VPN"); sh(f"am start -n {APP}/.Principal"); time.sleep(1.5); foto("1048-datos")
    revisar("8.8.8.8" in sh("dumpsys connectivity | grep -i 'VPN' | grep -i dns"), "usa el DNS de la VPN"); subir(); arriba("Cambiar de servidor ya"); revisar(ver("Protegido por wg-XX-2", 25) and por(2), "cambia de servidor"); foto("1049-otro"); inicio(); time.sleep(1); revisar("Protegido" in fresca(), "el inicio dice que va protegido"); foto("1050-inicio")
    s("¿Qué ven de mí?"); arriba("Revisar"); ver("Revisar otra vez", 30); time.sleep(1); foto("1051-que-ven"); revisar("Los sitios te ven como" in fresca(), "dice con qué dirección te ven"); atras()
    # si el servidor se cae: se pasa al otro; si se caen todos, se sigue sin ella salvo que se haya pedido lo contrario
    subprocess.run("sudo ip link set wgp2 down", shell=True); s("Proton y otras VPN"); fin = time.time() + 200
    while time.time() < fin and "Protegido por wg-XX-1" not in fresca(): sh("ping -c 1 -W 1 8.8.8.8")
    revisar("Protegido por wg-XX-1" in fresca(), "si uno no contesta se pasa solo al otro"); di(f"  tardó {200 - (fin - time.time()):.0f} s"); subprocess.run("sudo ip link set wgp1 down", shell=True); fin = time.time() + 260
    while time.time() < fin and "sigues sin ella" not in fresca(): sh("ping -c 1 -W 1 8.8.8.8")
    revisar("sigues sin ella" in fresca() and eco("8.8.8.8"), "sin ninguno, avisa y sigues con internet"); foto("1052-sin"); bajar_a("Nada sale sin ella"); time.sleep(25); revisar(not eco("8.8.8.8", 3), "con «Nada sale sin ella», nada sale"); subir(); foto("1053-estricta"); bajar_a("Nada sale sin ella"); subprocess.run("sudo ip link set wgp1 up; sudo ip link set wgp2 up", shell=True); subir(); revisar(ver("Protegido por", 60), "y al regresar el servidor, vuelve"); arriba("Apagar"); time.sleep(2); foto("1054-apagada"); revisar(eco("8.8.8.8") and not por(1), "al apagarla todo queda como antes")
    # quién bloquea los anuncios
    s("Apps que no te dejan entrar"); foto("1060-detecta"); arriba("Buscar la causa"); ver("Buscar otra vez", 40); time.sleep(1); foto("1061-causa"); revisar("bloqueo de anuncios de esta app" in fresca() or "no se bloquea" in fresca(), "dice quién bloquea los anuncios"); atras(); m = ajuste("filtroLibres"); di(f"  libres {m}")
    # en la tablet, a lo ancho: el dibujo se queda en su mitad
    sh("wm size 2560x1600"); sh("wm density 240"); time.sleep(7); sh(f"am start -n {APP}/.Principal"); time.sleep(2); tocar("Conexión"); time.sleep(1.5); foto("1070-ancha"); sh("input swipe 1900 1300 1900 600 400"); time.sleep(1); foto("1071-ancha"); m = re.search(r'text="WiFi Driver"[^>]*bounds="\[(\d+),(\d+)\]', fresca()); revisar(bool(m) and int(m[2]) < 200, "en pantalla ancha el dibujo también se queda"); s("Proton y otras VPN"); foto("1072-vpn"); atras(); s("IP y MAC de tu red"); foto("1073-red"); atras()
    sh("wm size 2400x1080"); sh("wm density 420"); time.sleep(6); sh(f"am start -n {APP}/.Principal"); time.sleep(3); tocar("Conexión"); time.sleep(1); foto("1074-acostado"); sh("input swipe 1500 800 1500 400 400"); time.sleep(1); foto("1075-acostado"); sh("wm size reset"); sh("wm density reset"); time.sleep(6); sh(f"am start -n {APP}/.Principal"); time.sleep(3)
    inicio(); revisar(ver("Conectado a Casa Lalo", 8), "y la conexión sigue"); viva()
def puertas(k):
    """Lo que hace el servidor de Proton en 10.77.k.1: contestar nombres y prestar un puerto (NAT-PMP). Regresa lo que le pidieron"""
    import socket, struct; visto = []
    def nat():
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind((f"10.77.{k}.1", 5351))
        while True:
            d, a = s.recvfrom(64)
            if len(d) < 12: continue
            op = d[1]; dentro, = struct.unpack(">H", d[4:6]); visto.append((op, dentro)); s.sendto(struct.pack(">BBHIHHI", 0, 128 + op, 0, 1, dentro, 40123, 60), a)
    threading.Thread(target=nat, daemon=True).start()
    # el 53 pide permisos: se desvía al de siempre
    subprocess.run(f"sudo iptables -t nat -A PREROUTING -i wgp{k} -d 10.77.{k}.1 -p udp --dport 53 -j DNAT --to-destination 8.8.8.8:53; sudo iptables -t nat -A PREROUTING -i wgp{k} -d 10.77.{k}.1 -p tcp --dport 53 -j DNAT --to-destination 8.8.8.8:53", shell=True)
    return visto
def nuevas19():
    """Lo de la 1.0.0-9: Proton por lugar, puente sin cortes, puerta, apps por servidor, cooperar y el laboratorio. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    def hasta(q, seg=30):
        fin = time.time() + seg
        while time.time() < fin:
            if q(): return True
            time.sleep(1)
        return False
    eco = lambda h, n=3: " 0% packet loss" in sh(f"ping -c {n} -i 0.4 -W 2 {h}"); corre = lambda c: subprocess.run(c, shell=True, capture_output=True, text=True).stdout
    def por(k):
        x = lambda: int((corre(f"sudo wg show wgp{k} transfer").split() or [0, 0])[1]); a = x(); si = eco(f"10.77.{k}.1", 4); b = x(); di(f"  servidor {k}: +{b - a} bytes"); return si and b - a > 300
    # ---- tres servidores, cada uno de su tipo
    c = servidor_wg(3, {2: "# NetShield = 2\n# NAT-PMP (Port Forwarding) = on\n", 3: "# NetShield = 1\n"}, True); pidio = puertas(2); puertas(1); puertas(3)
    s("Proton y otras VPN")
    for _ in range(4):        # los que hayan quedado de otra prueba
        m = re.search(r'content-desc="(Cambiar wg-[^"]*)"', fresca())
        if not m: break
        bajar_a(m[1]); time.sleep(.5); arriba("Quitarlo"); time.sleep(.5); subir()
    for k in (1, 2, 3): sh(f"am start -n {APP}/.Principal --es vpnconf {base64.b64encode(c[k - 1].encode()).decode()} --es vpnnombre MX-{k}"); time.sleep(.8)
    s("Proton y otras VPN"); foto("1100-vpn"); sh("input swipe 540 1700 540 1000 400"); time.sleep(.8); foto("1101-servidores"); p = fresca(); revisar("Con todo" in p and "Contra virus" in p and "Sin filtros" in p, "lee del archivo de qué tipo es cada servidor"); revisar("abre puertos" in p, "y cuál puede abrir puertos")
    subprocess.run("sudo tc qdisc add dev wgp1 root netem delay 1ms", shell=True); bajar_a("El más rápido"); time.sleep(2); foto("1102-midiendo"); revisar(hasta(lambda: ajuste("vpnMs_" + "x") is None and len(re.findall(r'name="vpnMs_\d+" value="[1-9]', sh(f"run-as {APP} cat shared_prefs/cerebro.xml"))) == 3, 40), "mide los tres"); time.sleep(2); foto("1103-medidos"); subir(); revisar(ver("Protegido por MX-", 25), "y se queda con el más rápido"); foto("1104-protegido")
    bajar_a("Cambiar MX-2"); time.sleep(.7); foto("1105-editar"); arriba("Guardar"); subir()
    # ---- según el lugar
    s("Proton por lugar"); foto("1110-lugares"); arriba("Cambiar solo según el lugar"); time.sleep(1.5); foto("1111-prendido"); bajar_a("Mi casa"); time.sleep(1); di(f"  marcada: {ajuste('lugar_wifi:Casa Lalo')}"); foto("1112-marcada"); revisar(ajuste("lugar_wifi:Casa Lalo") == "0", "la red se marca como mi casa")
    s("Proton por lugar"); bajar_a("Casa de un conocido"); time.sleep(1); foto("1113-plan"); arriba("Irlos turnando"); time.sleep(.5); bajar_a("Contra virus"); time.sleep(.5); foto("1114-plan"); bajar(); foto("1115-plan"); atras(); time.sleep(1); foto("1116-planes"); revisar("Cambia cada 30 min de «Contra virus»" in fresca(), "el plan se dice en palabras")
    subir(); bajar_a("Conocido"); revisar(hasta(lambda: "MX-3" in sh("logcat -d -s WifiDriver | grep 'vpn: hacia' | tail -1"), 20), "al cambiar de lugar cambia de servidor"); foto("1117-conocido"); subir(); arriba("Cambiar solo según el lugar"); time.sleep(1)
    # ---- la puerta, con el segundo servidor
    s("Proton y otras VPN"); bajar_a("MX-2"); subir(); revisar(ver("Protegido por MX-2", 25) and por(2), "pasa por el segundo"); s("Puerta a tu casa"); foto("1120-puerta"); bajar_a("Nube o página"); subir(); arriba("Abrir la puerta"); revisar(hasta(lambda: re.search(r"40123", fresca()), 25), "la VPN presta un puerto"); time.sleep(6); foto("1121-abierta"); di(f"  pidió {pidio[:4]}"); revisar((1, 8080) in pidio and (2, 8080) in pidio, "pide UDP y TCP")
    subprocess.Popen(["adb", "shell", "echo hola de adentro | toybox nc -l -p 8080"]); time.sleep(1.5); r = corre("timeout 6 nc -w 4 10.77.2.2 40123 < /dev/null"); di(f"  de afuera: {r!r}"); revisar("hola de adentro" in r, "y desde afuera se llega al servidor del teléfono"); arriba("Abrir la puerta"); time.sleep(1.5); foto("1122-cerrada"); revisar("Cerrada" in fresca(), "se cierra")
    # ---- sin cortes: el internet del adaptador muere y todo sigue por el Wi-Fi
    sh("svc wifi enable; svc data enable"); time.sleep(5); s("Proton y otras VPN"); eco("10.77.2.1"); q = subprocess.Popen(["adb", "shell", "ping -i 0.2 -c 120 -W 2 10.77.2.1"], stdout=subprocess.PIPE, text=True); time.sleep(4); open("/tmp/sin_aire", "w").close(); time.sleep(9); foto("1130-puente"); revisar("pruebo por" in sh("logcat -d -s WifiDriver | grep puente: | tail -1"), "sin internet en el adaptador sigue por el teléfono"); os.remove("/tmp/sin_aire"); t = q.communicate()[0].strip().splitlines()[-2:]; di("  " + " | ".join(t)); m = re.search(r"(\d+)% packet loss", " ".join(t)); revisar(bool(m) and int(m[1]) <= 25, "y casi no se pierde nada en el cambio"); revisar(ver("Protegido por MX-2", 40), "y regresa al adaptador"); di(sh("logcat -d -s WifiDriver | grep puente | tail -6"))
    # ---- una app por otro servidor
    s("Cada app en su país"); foto("1140-apps"); bajar_a("Agregar una app"); time.sleep(3); foto("1141-escoger"); bajar_a("Chrome"); time.sleep(1); foto("1142-por-donde"); arriba("MX-1"); revisar(hasta(lambda: "conectado" in fresca(), 20), "abre otro túnel para esa app"); foto("1143-puesta"); x = lambda k: int((corre(f"sudo wg show wgp{k} transfer").split() or [0, 0])[1]); a = x(1); chrome("http://example.com/?pais"); b = x(1); sh(f"am start -n {APP}/.Principal"); di(f"  Chrome por el primero: +{b - a}"); revisar(b - a > 2000, "Chrome sale por el suyo"); revisar(por(2), "y lo demás, por el principal"); s("Cada app en su país"); arriba("Usar esta lista"); time.sleep(1)
    s("Proton y otras VPN"); arriba("Apagar"); time.sleep(2)
    # ---- nombres y memoria
    s("Nombres de tu casa"); foto("1150-nombres"); r = sh("ping -c 1 -W 2 modem.casa"); di("  " + r.splitlines()[0] if r else "  nada"); revisar("1 received" in r, "modem.casa contesta"); bajar_a("nube.casa"); time.sleep(.8); foto("1151-poner"); arriba("Guardar"); time.sleep(1); subir(); foto("1152-lista"); r = sh("ping -c 1 -W 2 nube.casa"); di("  " + (r.splitlines() or ["nada"])[0]); revisar("nube.casa (" in r, "nube.casa tiene dirección")
    s("Páginas que abren antes"); [sh("ping -c 1 -W 1 example.com") for _ in range(4)]; time.sleep(1.5); foto("1153-memoria"); m = re.search(r'text="(\d+) %"', fresca()); di(f"  de memoria: {m[1] if m else None} %"); revisar(bool(m) and int(m[1]) > 0, "contesta nombres de memoria")
    # ---- laboratorio
    s("Regresar el tiempo"); bajar_a("Ir guardando los últimos cinco minutos"); subir(); sh("ping -c 30 -i 0.5 8.8.8.8 > /dev/null"); foto("1160-tiempo"); sh("input tap 540 1285"); time.sleep(1); foto("1161-peor"); revisar("Seguir en vivo" in fresca(), "regresa al peor segundo y ahí se queda"); sh("input swipe 300 900 800 900 300"); time.sleep(.6); foto("1162-arrastra"); bajar_a("Guardar estos cinco minutos"); time.sleep(1); revisar(any("Lag de las" in l for l in guardadas()), "y se guarda")
    s("Captura para Wireshark"); foto("1163-captura"); arriba("Capturar todo el teléfono"); sh("ping -c 8 -i 0.3 8.8.8.8"); time.sleep(1); foto("1164-capturando"); sh("input tap 540 1193"); time.sleep(1.5); foto("1165-guardada"); f = sh("ls -t '/sdcard/Download/WiFi Driver/' | grep pcap | head -1").strip(); adb("pull", f"/sdcard/Download/WiFi Driver/{f}", "/tmp/c.pcap"); b = open("/tmp/c.pcap", "rb").read() if os.path.exists("/tmp/c.pcap") else b""; di(f"  {f}: {len(b)} bytes"); revisar(b[:4] in (b"\xd4\xc3\xb2\xa1", b"\xa1\xb2\xc3\xd4", b"\x4d\x3c\xb2\xa1") and bytes([8, 8, 8, 8]) in b, "el archivo es un pcap con los paquetes")
    s("Expediente de una app"); foto("1166-expediente"); arriba("Escoger una app"); time.sleep(3); bajar_a("Chrome"); time.sleep(1.2); foto("1167-mirando"); arriba("Me quedo aquí"); chrome("http://example.com/?expediente"); time.sleep(4); sh(f"am start -n {APP}/.Principal"); revisar(hasta(lambda: "Con quién habló" in fresca() or "Manda cosas" in fresca() or "No vi nada raro" in fresca() or "Habla con" in fresca(), 80), "al minuto entrega el expediente"); foto("1168-informe"); bajar(); foto("1169-informe"); bajar(); foto("1170-informe")
    s("Mal internet a propósito"); foto("1171-mal"); arriba("A qué apps"); time.sleep(3); bajar_a("Chrome"); atras(); time.sleep(1); bajar_a("Muy lento"); subir(); arriba("Ponerlo"); time.sleep(1); foto("1172-puesto"); revisar("Quitarlo" in fresca(), "se pone"); t0 = time.time(); chrome("http://example.com/?lento"); di(f"  Chrome tardó {time.time() - t0:.1f} s"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); m = re.search(r'text="(\d+) de (\d+)"', fresca()); di(f"  {m[0] if m else None}"); revisar(bool(m) and int(m[2]) > 5, "pasa por el internet malo"); revisar(eco("8.8.8.8"), "y lo demás va normal"); arriba("Quitarlo"); time.sleep(1); bajar(2); foto("1173-medida")
    s("Oír tu ping"); arriba("Avisar con sonido"); time.sleep(3); foto("1174-oir"); arriba("Avisar con sonido")
    s("Sentir movimiento"); foto("1175-movimiento"); arriba("Sentir movimiento"); revisar(hasta(lambda: "Aprendiendo" in fresca(), 12), "aprende el cuarto"); foto("1176-aprende"); revisar(ver("Todo quieto", 60), "quieto, no inventa"); time.sleep(8); foto("1177-quieto"); revisar("Todo quieto" in fresca(), "y sigue sin inventar"); open("/tmp/se_mueve", "w").close(); revisar(hasta(lambda: "movimiento: brinca" in sh("logcat -d -s WifiDriver"), 15), "cuando la señal se agita, lo siente"); foto("1178-mueve"); os.remove("/tmp/se_mueve"); revisar(ver("Todo quieto", 25), "y luego se calma"); bajar(); foto("1179-abajo"); subir(); arriba("Sentir movimiento")
    s("Prender y apagar"); foto("1180-llaves"); bajar(); foto("1181-llaves"); bajar(); foto("1182-llaves")
    # ---- los dos internet
    s("Sumar dos internet"); camino(1); revisar(hasta(lambda: (ajuste("suma") or "") == "true", 15), "suma"); time.sleep(5); sh("input tap 320 1445"); time.sleep(3); foto("1190-tanques"); sh("input tap 540 2172"); time.sleep(1); sh("input swipe 540 1900 540 900 400"); time.sleep(1); foto("1191-opciones"); subir(); sh("input tap 540 2040"); time.sleep(10); foto("1192-midiendo"); revisar(hasta(lambda: "cooperan: solos" in sh("logcat -d -s WifiDriver"), 70), "dice si los dos aguantan a la vez"); x = sh("logcat -d -s WifiDriver | grep cooperan: | tail -1").strip(); di("  " + x); m = re.search(r"solos ([\d.]+) y ([\d.]+), juntos ([\d.]+) y ([\d.]+), (\S+)", x); revisar(bool(m) and (float(m[3]) >= .74 * float(m[1]) and float(m[4]) >= .74 * float(m[2])) == (m[5] == "sí"), "y solo dice que sí si cada uno sostiene lo suyo"); time.sleep(1); sh("input swipe 540 1900 540 1300 400"); time.sleep(.8); foto("1193-dicen"); subir(); arriba("Cada uno lo suyo"); time.sleep(2); foto("1194-cada-uno"); sh("input tap 320 1445"); camino(0); ver("Todo va por el adaptador", 15)
    # ---- lo del repetidor también por la VPN: la «tele» de mentira manda paquetes de 28 bytes a 8.8.8.8
    s("Proton y otras VPN"); arriba("Prender"); ver("Protegido por", 25); time.sleep(1); s("Repetidor", 3); bajar(); leer_clave(); subir(); tocar("Prender mi red"); revisar(ver("2 aparatos conectados", 60), "el repetidor recibe aparatos con la VPN puesta"); time.sleep(2)
    k = (re.search(r"MX-(\d)", sh("logcat -d -s WifiDriver | grep 'vpn: hacia' | tail -1")) or [0, 2])[1]; cuenta = lambda: len(re.findall(r"ICMP echo", corre(f"sudo timeout 6 tcpdump -lni wgp{k} 'icmp and dst 8.8.8.8 and ip[2:2] = 28' 2>/dev/null")))
    n = cuenta(); di(f"  de la tele por la VPN, apagado: {n}"); revisar(n == 0, "apagado, el Xbox y la tele van sin VPN"); s("Proton y otras VPN"); bajar_a("También el Xbox y la tele"); time.sleep(1); foto("1198-repetidor"); n = cuenta(); di(f"  prendido: {n}"); revisar(n >= 4, "prendido, lo suyo sale por la VPN"); subir(); bajar_a("También el Xbox y la tele"); s("Repetidor", 2); subir(); arriba("Apagar mi red"); time.sleep(2); s("Proton y otras VPN"); arriba("Apagar"); time.sleep(1)
    # ---- la VPN sin el adaptador
    s("Proton y otras VPN"); arriba("Prender"); ver("Protegido por", 25); bajar_a("También sin el adaptador"); time.sleep(1); inicio(); tocar("Desconectar"); ver("Adaptador listo", 15); time.sleep(4); k = (re.search(r"MX-(\d)", sh("logcat -d -s WifiDriver | grep 'vpn: hacia' | tail -1")) or [0, 2])[1]; revisar(hasta(lambda: por(k), 40), "sin adaptador, todo el teléfono sale por la VPN"); s("Proton y otras VPN"); foto("1195-sola"); bajar_a("También sin el adaptador"); subir(); arriba("Apagar"); time.sleep(2); revisar(eco("10.0.2.2"), "y al apagarla el teléfono queda como antes"); inicio(); bajar_a("Casa Lalo"); arriba("Conectar"); revisar(ver("Conectado a Casa Lalo", 30), "y vuelve a entrar"); viva()
def nuevas20():
    """Lo de la 1.0.0-10: por los dos lados, presupuesto, puerta con portero, invitación, entrar a la casa, partidas, el mejor camino, alcanza, quién entra, doctor, widgets y preguntas. Con el adaptador en Casa Lalo"""
    import socket; s = lambda t, n=1.5: (directo(t), time.sleep(n)); corre = lambda c: subprocess.run(c, shell=True, capture_output=True, text=True).stdout; reg = lambda q: sh(f"logcat -d -s WifiDriver | grep '{q}' | tail -1").strip()
    def hasta(q, seg=30):
        fin = time.time() + seg
        while time.time() < fin:
            if q(): return True
            time.sleep(1)
        return False
    def mem(x): sh(f"am start -n {APP}/.Principal --es mem '{x}'"); time.sleep(1)
    inicio(); sh("svc wifi enable; svc data enable"); c = servidor_wg(2, {}, True); puertas(1); puertas(2); s("Proton y otras VPN")
    for _ in range(4):
        m = re.search(r'content-desc="(Cambiar [^"]*)"', fresca())
        if not m: break
        bajar_a(m[1]); time.sleep(.5); arriba("Quitarlo"); time.sleep(.5); subir()
    for k in (1, 2): sh(f"am start -n {APP}/.Principal --es vpnconf {base64.b64encode(c[k - 1].encode()).decode()} --es vpnnombre MX-{k}"); time.sleep(.8)
    s("Proton y otras VPN"); bajar_a("MX-1"); subir()
    if not ver("Protegido por MX-1", 15): arriba("Prender")
    revisar(ver("Protegido por MX-1", 25), "la VPN de prueba conecta")
    # ---- 132: lo mismo por los dos, contra el WireGuard del núcleo de Linux
    mem("dobleJugando=b0;dobleModo=n2"); s("Lo mismo por los dos"); foto("1200-doble"); arriba("Mandar por los dos"); revisar(ver("Van por los dos lados", 20), "empieza a mandar por los dos"); cap = subprocess.Popen("sudo timeout 9 tcpdump -lni any 'udp dst port 51821' 2>/dev/null", shell=True, stdout=subprocess.PIPE, text=True); time.sleep(1); r = sh("ping -i 0.2 -c 30 -W 2 10.77.1.1"); q = cap.communicate()[0]; di("  " + " | ".join(r.strip().splitlines()[-2:]))
    import collections; p = collections.Counter(re.findall(r"IP ([\d.]+) > [\d.]+\.51821", q)); di(f"  llegan al servidor desde: {dict(p.most_common(4))}"); revisar(len([1 for v in p.values() if v >= 25]) >= 2, "al servidor le llega cada paquete por dos caminos"); revisar(" 0% packet loss" in r and "DUP" not in r, "el servidor tira el repetido: nada perdido y nada doble"); foto("1201-van")
    z = subprocess.Popen(["adb", "shell", "ping -i 0.2 -c 50 -W 2 10.77.1.1"], stdout=subprocess.PIPE, text=True); time.sleep(3); open("/tmp/sin_nada", "w").close(); time.sleep(4); foto("1202-sin-aire"); os.remove("/tmp/sin_nada"); r = z.communicate()[0]; di("  " + " | ".join(r.strip().splitlines()[-2:])); m = re.search(r"(\d+)% packet loss", r); revisar(bool(m) and int(m[1]) <= 2, "con el adaptador callado cuatro segundos no se pierde nada"); time.sleep(6)
    # ---- 133: con datos móviles y un tope de 1 MB
    sh("svc wifi disable"); time.sleep(6); mem("presuMb=n1"); s("Lo mismo por los dos"); ver("Van por los dos lados", 30); mucho = lambda n: sh("for k in 1 2 3 4 5 6 7 8; do ping -s 1300 -i 0.2 -c %d 10.77.1.1 > /dev/null & done; wait" % n); mucho(20); time.sleep(2); s("Presupuesto de datos"); foto("1205-presupuesto"); mucho(70); revisar(hasta(lambda: "se llegó a" in reg("presupuesto:"), 15), "cuenta los datos y llega al límite"); revisar(hasta(lambda: "apagado" in reg("doble:"), 10), "y deja de usarlos"); time.sleep(1); foto("1206-acabado"); arriba("Seguir por hoy"); revisar(hasta(lambda: "por los dos" in reg("doble:"), 15), "«Seguir por hoy» lo regresa"); foto("1207-sigue"); mem("presuMb=n200"); s("Lo mismo por los dos"); arriba("Mandar por los dos"); sh("svc wifi enable"); time.sleep(8)
    # ---- 131 y 130: la puerta, el portero y la invitación
    subprocess.run("sudo ip addr add 187.190.1.1/32 dev lo; sudo ip addr add 187.190.1.2/32 dev lo", shell=True); subprocess.Popen(["adb", "shell", "toybox nc -L -p 19132 cat"]); mem("puertaLocal=n19132"); s("Puerta a tu casa"); arriba("Abrir la puerta"); revisar(hasta(lambda: "40123" in fresca(), 30), "abre la puerta"); time.sleep(3)
    def entra(de):
        x = socket.socket(); x.settimeout(5); x.bind((de, 0))
        try: x.connect(("10.77.1.2", 40123)); x.send(b"hola\n"); return x
        except OSError as e: di(f"  {de}: {e}"); x.close(); return None
    v = entra("187.190.1.1"); revisar(v is not None, "alguien de afuera entra al servidor"); revisar(hasta(lambda: "187.190.1.1" in reg("portero: entr"), 15), "el portero lo nota"); s("Portero", 3); foto("1210-portero"); p = fresca(); revisar("México" in p, "y dice de qué país llega"); arriba("México"); time.sleep(1); foto("1211-quien"); arriba("No dejarlo entrar nunca"); time.sleep(7); foto("1212-fuera"); v and v.close(); revisar(entra("187.190.1.1") is None, "sacado, ya no entra"); w = entra("187.190.1.2"); revisar(w is not None, "y los demás sí"); w and w.close(); bajar(); foto("1213-abajo"); subir(); time.sleep(10); bajar_a("Dejar entrar a 187.190.1.1"); time.sleep(1); w = entra("187.190.1.1"); revisar(w is not None, "perdonado, vuelve a entrar"); w and w.close()
    s("Invitación a Minecraft", 2); foto("1215-invitacion"); p = fresca(); revisar("Lista para mandar" in p and "Código para entrar a Servidor de Lalo" in p, "arma la invitación"); mem("invitaMandada=s1.1.1.1:5"); s("Invitación a Minecraft", 2); foto("1216-vieja"); revisar("Cambió: manda la nueva" in fresca(), "nota que la dirección ya no es la misma")
    h = time.localtime(); hh = int(sh("date +%H")) * 60; mem(f"porteroDe=n{(hh + 180) % 1440};porteroA=n{(hh + 300) % 1440}"); s("Portero", 2); bajar_a("Abrir solo a ciertas horas"); time.sleep(4); revisar(hasta(lambda: "Abre a las" in fresca(), 15), "fuera de hora se cierra"); subir(); foto("1217-horario"); bajar_a("Abrir solo a ciertas horas"); time.sleep(2)
    # ---- 129: la tablet en casa y el teléfono en la calle, los dos en este mismo aparato. El camino es el de verdad: servidor de Proton, puerto prestado, y adentro
    dejado = []
    class Tablon(http.server.BaseHTTPRequestHandler):
        def do_POST(self): d = self.rfile.read(int(self.headers["Content-Length"])); dejado.append((self.path, d.decode())); self.send_response(200); self.end_headers(); self.wfile.write(b"{}")
        def do_GET(self): self.send_response(200); self.end_headers(); self.wfile.write(b"".join(json.dumps({"event": "message", "message": m}).encode() + b"\n" for t, m in dejado if self.path.startswith(t)))
        def log_message(self, *a): pass
    class Modem(http.server.BaseHTTPRequestHandler):
        def do_GET(self): d = "<html><body style='font:20px sans-serif;padding:24px'><h2>Modem de la casa</h2><p>Hola desde 192.168.50.1</p></body></html>".encode(); self.send_response(200); self.send_header("Content-Length", str(len(d))); self.send_header("Content-Type", "text/html"); self.end_headers(); self.wfile.write(d)
        def log_message(self, *a): pass
    threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1", 8096), Modem).serve_forever, daemon=True).start()
    threading.Thread(target=http.server.ThreadingHTTPServer(("10.77.1.1", 8095), Tablon).serve_forever, daemon=True).start()
    def relevo():
        e = socket.socket(); e.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); e.bind(("10.77.1.1", 41000)); e.listen(32)
        def pasa(a, b):
            try:
                while (d := a.recv(65536)): b.sendall(d)
            except OSError: pass
            for q in (a, b):
                try: q.shutdown(socket.SHUT_RDWR)
                except OSError: pass
        while True:
            a, _ = e.accept(); b = socket.socket()
            try: b.connect(("10.77.1.2", 40123))
            except OSError: a.close(); continue
            threading.Thread(target=pasa, args=(a, b), daemon=True).start(); threading.Thread(target=pasa, args=(b, a), daemon=True).start()
    threading.Thread(target=relevo, daemon=True).start(); sh(f"am start -n {APP}/.Principal --es casaprueba '10.77.1.1:41000,http://10.77.1.1:8095'"); time.sleep(1); s("Entrar a tu casa", 2); foto("1220-casa"); bajar_a("Este aparato abre la puerta"); time.sleep(8); foto("1221-sirve"); revisar(hasta(lambda: len(dejado) > 0, 25), "deja su dirección en el tablón"); di(f"  {dejado[:1]}"); revisar(bool(dejado) and "40123" not in dejado[0][1] and "." not in dejado[0][1], "y va cifrada"); subir(); arriba("Entrar a mi casa"); revisar(ver("Estás en casa", 30), "entra desde afuera con la llave de los dos"); time.sleep(1); foto("1222-dentro"); di("  " + reg("casa:")); arriba("Tu módem"); time.sleep(5); foto("1223-modem"); g = sh("printf 'GET / HTTP/1.0\\r\\n\\r\\n' | nc -w 6 127.0.0.1 48100"); di(f"  por el túnel: {g[-90:]!r}"); revisar("Modem de la casa" in g, "y abre la página del módem de la casa"); atras()
    malo = socket.socket(); malo.settimeout(6); malo.connect(("10.77.1.1", 41000)); malo.send(b"GET / HTTP/1.0\r\n\r\n" * 4)
    try: d = b"".join(iter(lambda: malo.recv(4096), b""))
    except OSError: d = b""
    di(f"  a un extraño: {len(d)} bytes"); revisar(len(d) < 64 and b"HTTP" not in d, "a quien no tiene la llave no le contesta nada"); s("Entrar a tu casa"); bajar_a("Este aparato abre la puerta"); s("Puerta a tu casa"); arriba("Abrir la puerta"); time.sleep(1)
    # ---- 135 y 136: una partida de mentira: paquetes chicos y seguidos, como los de un juego
    mem("juegoShell=b1;juegoAuto=b1;srvIp_com.android.chrome=s10.99.2.2"); j = subprocess.Popen(["adb", "shell", "while true; do echo hola; sleep 0.04; done | toybox nc -u 10.99.2.2 9050"]); revisar(hasta(lambda: "Jugando" in (directo("Mis partidas") or time.sleep(1) or fresca()), 40), "nota que empezó la partida"); time.sleep(40); foto("1230-jugando"); open("/tmp/sin_aire", "w").close(); time.sleep(5); os.remove("/tmp/sin_aire"); time.sleep(50); j.kill(); sh("pkill -f 9050; pkill toybox"); revisar(hasta(lambda: reg("partida:"), 60), "al cerrar hace el resumen"); di("  " + reg("partida:")); s("Mis partidas", 2); foto("1231-partidas"); sh("input tap 500 480"); time.sleep(1.5); foto("1232-una"); revisar("brinco" in fresca(), "y dice en qué minuto brincó"); mem("juegoShell=b0;srvIp_com.android.chrome=s10.99.2.2")
    s("El mejor camino", 4); foto("1235-caminos")
    if "Chrome" not in fresca(): di("  no sale Chrome entre los juegos")
    else:
        bajar_a("Chrome"); revisar(hasta(lambda: "hasta " in fresca() and "Directo" in fresca(), 60), "compara directo contra cada servidor"); time.sleep(1); foto("1236-resultado"); revisar("no contestó" not in fresca(), "y los tres contestan")
    # ---- 134
    s("¿Alcanza para esto?"); foto("1240-alcanza"); arriba("Medir ahora"); time.sleep(6); foto("1241-midiendo"); revisar(ver("Película o serie", 90), "dice para qué alcanza"); time.sleep(1); foto("1242-alcanza"); bajar(); foto("1243-alcanza")
    # ---- 137: un día escrito a mano
    hoy = sh("date +%F").strip(); f = "/tmp/a.txt"; open(f, "w").write("".join(f"{r} 5a:11:22:33:44:01{' 5a:11:22:33:44:02' if r < 90 or r > 200 else ''}{' 5a:11:22:33:44:03' if 120 < r < 140 or 180 < r < 190 else ''}\n" for r in list(range(0, 160)) + list(range(175, 230)))); adb("push", f, "/data/local/tmp/a.txt"); sh(f"run-as {APP} sh -c 'mkdir -p files/asistencia; cat /data/local/tmp/a.txt > files/asistencia/{hoy}.txt'"); s("Quién entra y a qué hora", 2); bajar_a("Apuntar quién está"); time.sleep(1); foto("1250-asistencia"); revisar("12:00 am a" in fresca(), "pinta el día de cada aparato"); sh("input tap 540 660"); time.sleep(1); foto("1251-nombre"); atras(); atras()
    # ---- 138
    s("Repetidor", 3); bajar(); leer_clave(); subir(); tocar("Prender mi red"); revisar(ver("2 aparatos conectados", 60), "el repetidor recibe a la tele"); s("Doctor de la tele y el Xbox", 2); foto("1260-doctor"); bajar_a("tele"); time.sleep(1); foto("1261-que-es"); arriba("Una tele"); time.sleep(6); foto("1262-revisando"); revisar(hasta(lambda: "Está sano" in fresca() or "Le encontré" in fresca(), 45), "el doctor da su diagnóstico"); time.sleep(1); foto("1263-diagnostico"); s("Repetidor", 2); subir(); arriba("Apagar mi red"); time.sleep(2)
    # ---- 139 y 140
    s("Widgets para tu inicio", 3); foto("1270-widgets"); bajar(); foto("1271-widgets"); subir(); tocar("Ponerlo en mi inicio"); time.sleep(2); foto("1272-poner"); tocar("Add to home screen", 6); time.sleep(3); arriba("Ponerlo en mi inicio"); time.sleep(2); tocar("Add to home screen", 6); time.sleep(3); n = len(re.findall("WidgetVelocidad", sh("dumpsys appwidget | grep -A60 '^Widgets:'"))); di(f"  puestos: {n}"); revisar(n > 0, "el widget queda en el inicio"); sh("input keyevent HOME"); time.sleep(5); foto("1273-inicio"); sh("ping -c 30 -i 0.2 -s 1300 10.77.1.1 > /dev/null"); foto("1274-inicio"); sh("input swipe 900 1100 200 1100 200"); time.sleep(2); foto("1275-inicio"); sh(f"am start -n {APP}/.Principal"); time.sleep(1)
    s("Pregúntale a la app"); foto("1280-pregunta"); q = ["¿Cómo va mi internet?", "¿Cómo estuvo mi última partida?", "¿Por dónde va Proton?", "¿Se cortó hoy?", "¿Cuánto he gastado?", "¿Qué app gasta más?", "¿A qué hora va más rápido?", "¿Quién está en mi red?", "¿Alcanza para una película?", "¿Cuánto lleva prendido el módem?", "¿Alguien entró a mi servidor?", "¿Por qué se trabó hace rato?"]
    for i, t in enumerate(q): s("Pregúntale a la app", 1); bajar_a(t); subir(); time.sleep(1.5); ver("Revisando", 0); hasta(lambda: "Revisando…" not in fresca(), 20); p = fresca(); r = re.findall(r'text="([^"]{4,})"', p); k = r.index(t) + 1 if t in r else 0; di(f"  {t} → {r[k:k + 1]}"); t in r and (revisar(r[k] not in q and "no entend" not in r[k].lower(), f"contesta «{t}»") if i < 12 else None); i in (0, 1, 2, 7) and foto(f"1281-{i}")
    revisar("no pude" not in reg("pregunta:"), "contesta sin tropezar"); inicio(); sh(f"am start -n {APP}/.Principal -a com.lalocf.wifidriver.LLEVA --es lleva Portero"); time.sleep(1.5); revisar("Avisarme cuando alguien entre" in fresca(), "tocar el aviso del portero abre su página"); s("Prender y apagar"); bajar(2); foto("1290-llaves")
    # ---- la tablet que se queda en casa casi nunca tiene el adaptador: lo mismo, con su propio Wi-Fi
    subprocess.Popen(["sudo", "python3", "-c", "import http.server as h\nclass M(h.BaseHTTPRequestHandler):\n def do_GET(s): s.send_response(200); s.end_headers(); s.wfile.write(b'Modem sin adaptador')\n def log_message(s, *a): pass\nh.ThreadingHTTPServer(('127.0.0.1', 80), M).serve_forever()"], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL); atexit.register(lambda: subprocess.run("sudo pkill -f ThreadingHTTPServer", shell=True))
    sh("svc wifi enable"); ver_wifi = hasta(lambda: "wlan0" in sh("ip -4 addr"), 20); s("Proton y otras VPN"); bajar_a("También sin el adaptador"); time.sleep(1); inicio(); tocar("Desconectar"); ver("Adaptador listo", 15); time.sleep(5); s("Entrar a tu casa", 2); arriba("Salir", 2); subir(); bajar_a("Este aparato abre la puerta"); revisar(hasta(lambda: "40123" in fresca(), 40), "sin adaptador, la puerta también se abre"); foto("1295-sin-adaptador"); sh(f"am start -n {APP}/.Principal --es casaprueba '10.77.1.1:41000,http://10.77.1.1:8095'"); time.sleep(2); subir(); arriba("Entrar a mi casa"); revisar(ver("Estás en casa", 40), "y se entra a la casa"); time.sleep(1); foto("1296-dentro"); di("  " + reg("casa:")); p = fresca(); di(f"  {re.findall('El que usa la casa[^<]{0,30}', p)[:1]}"); arriba("Tu módem"); time.sleep(3); g = sh("for p in 48100 48101 48102; do printf 'GET / HTTP/1.0\\r\\n\\r\\n' | nc -w 6 127.0.0.1 $p; done"); di(f"  {g[-60:]!r}"); revisar("Modem sin adaptador" in g, "hasta la página de su módem"); atras()
    s("Entrar a tu casa"); bajar_a("Este aparato abre la puerta"); s("Proton y otras VPN"); bajar_a("También sin el adaptador"); subir(); arriba("Apagar"); time.sleep(2); inicio(); bajar_a("Casa Lalo"); arriba("Conectar"); revisar(ver("Conectado a Casa Lalo", 30), "y el adaptador vuelve a entrar"); viva()
def compartir(u): sh(f"am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{u}' -n {APP}/.Principal"); time.sleep(1.5)
def buscar(t): tocar("Herramientas"); time.sleep(.5); subir(); tocar("Buscar: ping, QR, anuncios…"); time.sleep(.8); sh(f"input text {t}"); time.sleep(1)
def inicio():
    for _ in range(5):
        p = fresca()        # la barra de abajo sigue en la lectura aunque una página la tape
        if 'content-desc="Conexión"' in p and 'content-desc="Regresar"' not in p: break
        atras()
    tocar("Conexión"); subir()
def directo(t): sh(f"am start -n {APP}/.Principal --es herramienta '{t}'"); time.sleep(.9)
def titulos(): return [x for l in open("app/src/main/java/com/lalocf/wifidriver/ui/Secciones.kt", encoding="utf8") for x in re.findall(r'(?:u|Util)\(R\.drawable\.\w+, "([^"]+)"', l)]
def cada_una(cuando):
    """Todas las herramientas, una por una. Cortes y Despertar cerraban la app cuando no había adaptador, y nadie lo probaba"""
    v = [t for t in titulos() if t != "Compartir un reporte"]; sh("logcat -c"); antes = sh(f"pidof {APP}").strip(); malas = []
    for t in v:
        directo(t); p = sh(f"pidof {APP}").strip()
        if p != antes: malas.append(t); sh(f"am start -n {APP}/.Principal"); time.sleep(3); antes = sh(f"pidof {APP}").strip(); PID[0] = antes
    if malas: di(sh("logcat -d -s AndroidRuntime:E")[-2500:]); di(sh(f"dumpsys activity exit-info {APP}")[:900]); di("\n".join(sh("logcat -d -b crash,main,system | grep -iE 'chromium|Fatal|tombstone|lowmemory|Killing|died'").splitlines()[-25:]))
    revisar(len(v) > 30 and not malas, f"las {len(v)} herramientas abren {cuando}" + (f": se cierran {malas}" if malas else "")); sh(f"am start -n {APP}/.Principal --es herramienta 'Cortes de internet'"); time.sleep(1); foto(f"130-cortes-{cuando[:3]}"); atras()
def chrome(u, espera="Example Domain", s=20):
    sh("pm grant com.android.chrome android.permission.POST_NOTIFICATIONS"); sh("am set-debug-app --persistent com.android.chrome"); sh("echo 'chrome --disable-fre --no-first-run --no-default-browser-check --disable-quic' > /data/local/tmp/chrome-command-line"); sh("am force-stop com.android.chrome")
    sh(f"am start -a android.intent.action.VIEW -d '{u}' com.android.chrome"); return ver(espera, s)
def reglas_sin_adaptador():
    """Una app frenada o sin internet con el Wi-Fi del propio teléfono, y que al cambiar de red cambie lo que tiene puesto"""
    sh("svc wifi enable"); sh("svc data disable")
    for v in range(4):       # que arranque con Wi-Fi, no con datos: si no, la regla queda en los datos y la prueba no prueba nada
        for _ in range(30):
            if "wlan0" in sh("ip route get 8.8.8.8") and re.search(r"NetworkAgentInfo[^\n]*WIFI[^\n]*IS_VALIDATED", sh("dumpsys connectivity")): break
            time.sleep(3)
        time.sleep(3); sh("svc data enable"); time.sleep(6)
        if "wlan0" in sh("ip route get 8.8.8.8"): break
        di(f"  vuelta {v + 1}: el teléfono se fue por los datos"); sh("svc data disable; svc wifi disable"); time.sleep(3); sh("svc wifi enable")
    revisar(chrome("http://example.com/?a"), "Chrome navega antes de ponerle nada"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); directo("Tráfico por app"); time.sleep(1); foto("131-reglas"); red = re.search(r'text="([^"]+), sin el adaptador"', pantalla()); di(f"  red: {red and red.group(1)}"); revisar(bool(red), "reconoce el internet del teléfono")
    bajar_a("Escoger otra app"); time.sleep(3); bajar_a("Chrome"); time.sleep(.8); tocar("Sin internet"); time.sleep(1)
    if "Connection request" in pantalla(): tocar("OK"); time.sleep(1.5)
    foto("131b-regla"); tocar("Listo"); time.sleep(2); revisar(not chrome("http://example.com/?b", s=12), "sin internet solo en esa app"); foto("131c-chrome"); r = sh("echo | nc -w 5 example.com 80; echo $?"); revisar(r.strip().endswith("0"), "y las demás salen normal")
    sh(f"am start -n {APP}/.Principal"); time.sleep(1); directo("Tráfico por app"); tocar("Chrome"); time.sleep(.8); tocar("Frenar"); time.sleep(.8); foto("131d-freno"); tocar("Listo"); time.sleep(2); revisar(chrome("https://example.com/?c", s=30), "frenada sí navega, pasando por la app"); foto("131e-chrome")
    sh("svc wifi disable"); time.sleep(6); sh(f"am start -n {APP}/.Principal"); time.sleep(1); directo("Tráfico por app"); time.sleep(1); p = pantalla(); foto("131f-otra-red"); revisar("Aquí ninguna app tiene freno" in p, "en otra red no lleva lo que se puso en la primera")
    sh("svc wifi enable"); time.sleep(14); directo("Tráfico por app"); time.sleep(1); revisar("3 Mbps" in pantalla(), "y al regresar vuelve solo"); foto("131g-regresa"); tocar("Chrome"); time.sleep(.8); tocar("Normal"); time.sleep(1.5); tocar("Listo"); time.sleep(.6); revisar("Aquí ninguna app tiene freno" in pantalla(), "y se le quita el freno"); atras()
def solo_adaptador():
    """Sin Wi-Fi ni datos propios: es cuando Android encoge la ventana de cada conexión"""
    r1 = sh("su 0 cat /proc/sys/net/ipv4/tcp_rmem").strip(); sh("svc wifi disable; svc data disable"); r2 = []
    for _ in range(6): time.sleep(6); r2.append(sh("su 0 cat /proc/sys/net/ipv4/tcp_rmem").strip().split()[-1])
    di(f"  tcp_rmem con red propia: {r1}; solo adaptador, cada 6 s: {r2}; rmem_max {sh('su 0 cat /proc/sys/net/core/rmem_max').strip()}")
    revisar(chrome("https://example.com/?d", s=30), "solo con el adaptador las páginas abren"); foto("132-solo"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); revisar("acelerador de conexiones: encendido" in sh("logcat -d -s WifiDriver") or int(r2[-1]) > 500000, "el acelerador se enciende solo si la ventana es chica"); di("  " + " | ".join(x[-60:] for x in sh("logcat -d -s WifiDriver").splitlines() if "ventana" in x or "acelerador" in x))
    try: s = http.server.ThreadingHTTPServer(("127.0.0.1", 8099), Archivo); threading.Thread(target=s.serve_forever, daemon=True).start()
    except OSError: pass
    sh("rm -f '/sdcard/Download/WiFi Driver/'*"); compartir("http://10.99.2.2:8099/video.bin"); time.sleep(4); fin = time.time() + 200
    while time.time() < fin and not (lambda p: '<node' in p and 'text="Pausar"' not in p)(fresca()): time.sleep(2)
    revisar(ver("Lista · ", 10), "la descarga termina por la conexión acelerada"); d = adb("exec-out", "cat '/sdcard/Download/WiFi Driver/'*.bin", bin=True); revisar(hashlib.sha256(d).digest() == hashlib.sha256(Archivo.D).digest(), f"y llega idéntica ({len(d)} bytes)"); atras()
    sh("svc wifi enable; svc data enable"); time.sleep(8)
def ancho():
    herramienta("20 o 40 MHz"); revisar(ver("Vas en 40 MHz", 20), "dice que va en 40 MHz"); foto("92-ancho"); sh("ping -c 1 -W 1 10.99.0.6"); time.sleep(1); bien = False
    for k in range(2):
        tocar("Revisar otra vez"); time.sleep(.6); foto(f"92b-toque{k}"); bien = ver("Tus vecinos lo tienen en 20", 25); di(f"  20 MHz, intento {k + 1}: {bien}")
        if bien: break
    revisar(bien, "explica por qué el router se queda en 20 MHz"); time.sleep(1); foto("93-ancho20"); bajar(); foto("93b-ancho20"); sh("ping -c 1 -W 1 10.99.0.7"); atras()
def nuevas9():
    """Lo de la 0.9.0. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.2: (directo(t), time.sleep(n))
    sh(f"am start -n {APP}/.Principal --es herramienta Radar --ei falso 1"); time.sleep(12); foto("140-radar"); p = sh("logcat -d -s WifiDriver"); revisar("radar: internet" in p, "el radar dice hacia dónde está el internet"); time.sleep(3); foto("140b-radar"); bajar(); foto("140c-radar"); atras()
    sh(f"am start -n {APP}/.Principal --es herramienta '¿Dónde pongo el módem?' --ei falso 2"); time.sleep(1.5); foto("141-mapa-vacio"); sh("input tap 540 1884"); time.sleep(8); foto("141b-mapa"); time.sleep(20); foto("141c-mapa"); time.sleep(3); sh("input tap 540 1884"); time.sleep(4); foto("141d-mapa"); p = pantalla()
    revisar("Si lo pones donde" in p or "ya está en buen lugar" in p, "el mapa de la casa encuentra el módem y dónde conviene"); atras(); s("¿Dónde pongo el módem?", 3); foto("141e-guardado"); revisar("Hacer otro recorrido" in pantalla(), "y el mapa se queda guardado"); sh("input swipe 540 1700 540 1100 300"); time.sleep(.6); tocar("Probar aquí"); time.sleep(.8); sh("input text Sala"); tocar("Medir"); revisar(ver("Pruebas de velocidad", 110), "prueba la velocidad en un lugar"); foto("141f-prueba"); atras()
    s("¿Qué módem es?", 2.5); foto("142-modelo"); tocar("Repetidor de pared"); time.sleep(2); foto("142b-repetidor"); tocar("Router de cuatro antenas"); time.sleep(2); foto("142c-gamer"); tocar("Módem de fibra"); time.sleep(2); foto("142d-fibra"); tocar("Router de dos antenas"); time.sleep(1); revisar("Lo escogiste tú" in pantalla(), "deja escoger el módem"); atras()
    inicio(); tocar("Dibujo en 3D"); time.sleep(5); foto("143-inicio-router")
    s("Calendario de velocidad", 2.5); foto("144-calendario"); revisar("Lo mejor" in pantalla(), "abre el calendario"); atras()
    s("Reglas"); tocar("Nueva regla"); time.sleep(.6); tocar("El internet va volando"); time.sleep(.6); tocar("Cambiar de perfil"); time.sleep(.6); tocar("Descargar"); time.sleep(.8); foto("145-reglas"); revisar("Poner el perfil Descargar" in pantalla(), "guarda una regla"); atras()
    s("Que agarre lo mejor", 2.5); foto("146-auto"); bajar(); foto("146b-auto"); atras()
    s("Batería y señal del módem", 6); foto("147-datos-modem"); tocar("Abrir su página aquí"); time.sleep(5); foto("147b-pagina"); atras()
    s("Reposo", 6); foto("148-reposo"); atras(); s("Tráfico por app"); foto("149-trafico"); revisar(ver("Casa Lalo, con el adaptador", 8), "el tráfico dice de qué internet es lo que se pone"); inicio(); viva()
def leer_clave():
    """La contraseña de la red propia, para que los aparatos simulados puedan entrar"""
    for _ in range(6):
        m = re.search(r'text="Contraseña".*?text="([a-z0-9]{10})"', pantalla(), re.S)
        if m: open("/tmp/clave_rep", "w").write(m.group(1)); return
        sh("input swipe 540 1500 540 950 300"); time.sleep(.6)
    revisar(False, "lee la contraseña de la red propia")
def ajuste(k): m = re.search(rf'name="{k}"[^>]*?(?:value="([^"]*)"|>([^<]*)<)', sh(f"run-as {APP} cat shared_prefs/cerebro.xml")); return (m.group(1) or m.group(2)) if m else None
def nuevas11():
    """Lo último de la 1.0.0. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    if "El ahorro de batería puede cortar" in pantalla(): foto("300-aviso-pila")
    # recibe y reparte a la vez
    s("Repetidor", 3); foto("301-repetidor"); bajar(); foto("301b-opciones"); leer_clave(); subir(); tocar("Prender mi red"); revisar(ver("2 aparatos conectados", 60), "recibe y reparte a la vez: entran dos aparatos"); time.sleep(3); p = pantalla(); foto("302-junto")
    revisar("el internet de «Casa Lalo»" in p, "reparte el internet del adaptador"); r = sh("ping -c 5 -i 0.3 192.168.50.1"); revisar(" 0% packet loss" in r, "y el teléfono sigue navegando por él"); t = open("capturas/simulador.txt").read(); revisar("junto" in t and "visita: pagina de" in t, "una visita abre una página por el adaptador")
    bajar_a("tele"); time.sleep(.8); tocar("Que vaya primero"); time.sleep(.6); foto("303-visita"); atras(); time.sleep(2); foto("303c-primero"); revisar("Va primero" in pantalla() and (ajuste("repPrimero") or "") != "", "deja que un aparato vaya primero"); 
    for _ in range(4):
        bajar_a("tele"); time.sleep(1)
        if "Cuánto puede gastar al día" in fresca(): break
    tocar("Que vaya primero"); tocar("1"); tocar("200 MB"); time.sleep(.5); atras(); time.sleep(2); foto("303b-tope"); revisar(ajuste("repTopes") is not None or "1 Mbps y 200 MB al día" in pantalla(), "le pone tope a una visita"); inicio(); time.sleep(1.5); foto("304-inicio"); revisar("Tu red «" in pantalla() or "Tu red «" in (bajar() or pantalla()), "el inicio dice que también reparte")
    s("Radar", 7); foto("305-radar"); atras(); s("Repetidor", 1); subir(); tocar("Apagar mi red"); time.sleep(2); inicio(); bien = ver("Conectado a Casa Lalo", 5); revisar(bien, "al apagarla la conexión ni se entera")
    if not bien: di("\n".join("    " + l for l in open("capturas/driver.txt", errors="replace").read().splitlines()[-60:]))
    # invitados
    s("Repetidor", 1.5); tocar("Red para invitados"); time.sleep(1); foto("306-invitar"); tocar("Abrir la red"); revisar(ver("Se cierra sola en", 25), "abre la red de invitados con su tiempo"); time.sleep(1); foto("307-invitados"); subir(); tocar("Cerrar la red de invitados"); time.sleep(1.5); revisar("Tu red está apagada" in pantalla(), "y la cierra"); viva()
    # radar: calibrar con el módem
    s("Radar", 4); tocar("Opciones del radar"); time.sleep(.8); foto("310-radar-opciones"); tocar("Calibrar a un metro"); time.sleep(1); foto("311-cual"); revisar(tocar("Router", 6) or tocar("Casa Lalo", 3), "deja calibrar con el módem"); time.sleep(1); foto("312-calibrar"); tocar("Ya está a un metro"); time.sleep(5); foto("312b-midiendo"); revisar(ver("¿Lo afinamos para tu casa?", 25), "mide a un metro"); foto("312c-segundo"); tocar("Así déjalo"); revisar(ver("Calibrado", 5), "y queda calibrado"); foto("312d-listo"); tocar("Terminar"); time.sleep(4); foto("313-radar")
    # brincos de ping
    inicio(); s("¿Por qué brinca el ping?", 1.5); foto("320-brincos"); tocar("Buscar la causa"); time.sleep(20); foto("320b-midiendo"); time.sleep(50); foto("320c-parejo"); revisar(ver("Como estaba", 60), "compara el ping con y sin emparejar"); time.sleep(.8); foto("321-resultado"); revisar("latido" not in sh("logcat -d -s AndroidRuntime:E"), "sin quejas"); viva()
    # punto de regreso
    s("Punto de regreso", 1.5); tocar("Guardar cómo está ahora"); time.sleep(1); foto("330-guardar"); tocar("Guardar"); time.sleep(1); s("¿Por qué brinca el ping?", 1); bajar(); tocar("Siempre"); time.sleep(1); a = ajuste("parejo"); s("Punto de regreso", 1.5); foto("331-regreso"); revisar(a == "2" and "ping parejo" in pantalla(), "dice en qué cambió"); tocar("Regresar a este"); time.sleep(3); revisar(ajuste("parejo") != "2", "y regresa los ajustes"); inicio()
    # inicio a tu gusto, récords, icono y entrada
    s("Récords", 2); foto("340-records"); atras(); s("Acomodar el inicio", 1.5); foto("341-acomodar"); bajar_a("Agregar una herramienta"); time.sleep(1); foto("341b-cual"); bajar_a("Radar"); time.sleep(1); inicio(); time.sleep(1.5); arriba = ver('text="Radar"', 4); bajar(); foto("342-inicio"); revisar(arriba or ver('text="Radar"', 8), "la herramienta fijada sale en el inicio"); subir()
    s("Icono y entrada", 1.5); foto("343-iconos"); tocar("Aurora"); time.sleep(1); foto("343b-aurora"); sh("input keyevent HOME"); time.sleep(4); r = sh(f"cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {APP}"); revisar("IconoAurora" in r and "MainActivity" not in r, "cambia el icono al salir"); sh(f"am start -n {APP}/.IconoAurora"); time.sleep(2.5); inicio(); revisar(ver("Conectado a Casa Lalo", 8), "con el icono nuevo abre y sigue conectada"); s("Icono y entrada", 1.5); tocar("Clásico"); time.sleep(1); sh("input keyevent HOME"); time.sleep(4); r = sh(f"cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {APP}"); revisar("MainActivity" in r and "Aurora" not in r, "y regresa al de siempre"); s("Icono y entrada", 1.5)
    bajar(); tocar("Verla"); time.sleep(.1); foto("344a-entrada"); time.sleep(.25); foto("344b-entrada"); time.sleep(3); revisar("Icono y entrada" in pantalla(), "la entrada se quita sola")
    # pila y que no la duerma
    s("Cuánta pila gasta", 2.5); foto("350-pila"); atras(); s("Que Samsung no la duerma", 1.5); foto("351-dormir")
    if "Quitarle el ahorro de batería" in pantalla(): tocar("Quitarle el ahorro de batería"); time.sleep(2); foto("351b-permiso"); tocar("Allow", 6) or tocar("ALLOW", 3); time.sleep(1.5); revisar(ver("Nadie la va a dormir", 8), "le quita el ahorro de batería")
    foto("352-listo"); inicio(); viva()
def guardadas(): return [l for l in sh(f"run-as {APP} sh -c 'head -q -n 1 files/investigacion/*.json'").splitlines() if l.startswith("{")]
# El emulador cargado a veces revuelve las letras: donde importa el nombre, se usa uno que se lee igual en cualquier orden
def escribe(t): sh("input text '" + t.replace(" ", "%s") + "'"); time.sleep(.6)
def arriba(t, s=8):
    """Toca la de la página de encima: las que quedaron tapadas siguen en la lectura, pero van antes"""
    fin = time.time() + s
    while time.time() < fin:
        for n in reversed(re.findall(r"<node[^>]+>", fresca())):
            if f'text="{t}"' in n or f'content-desc="{t}"' in n:
                a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
                if b < d < 2120: sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.7); return True
        time.sleep(.4)
    di(f"  no encontré arriba «{t}»"); return False
def nuevas13():
    """Lo de la 1.0.0-2: herramientas juntas, enlace en vivo y varias pruebas del chip. Con el adaptador en Casa Lalo"""
    import base64, json, pareja
    pega = lambda x: json.dumps(x, separators=(",", ":")) + "\n"; exam = lambda: [json.loads(l) for l in guardadas() if '"t":"chip"' in l]
    # las que se parecen, en un solo botón
    inicio(); tocar("Herramientas"); time.sleep(1); foto("510-herramientas"); tocar("Mi conexión"); time.sleep(1); foto("510b-grupo"); p = pantalla(); revisar("Tu adaptador" in p and "Ping en vivo" not in p.split("Mi conexión")[-1], "las parecidas salen en un solo botón"); arriba("Ping"); time.sleep(1.5); foto("511-pestanas"); sh("input tap 416 347"); time.sleep(1.5); foto("511b-otra"); p = fresca(); revisar("¿Por qué brinca el ping?" in p, "y con la pestaña pasa a la otra"); atras(); revisar("Buscar: ping, QR" in fresca(), "un solo regreso cierra todas"); tocar("Mi conexión"); inicio()
    directo("Horas buenas y malas"); time.sleep(1.2); foto("511c-directo"); revisar("Calendario" in fresca(), "y buscando cada una sigue saliendo"); atras()
    # enlace en vivo
    directo("Enlace en vivo"); time.sleep(2); foto("512-enlace"); sh("input tap 540 1762"); time.sleep(3); foto("512b-mandando"); p = ""
    for _ in range(6): p = p if "<node" in p else fresca()        # se mueve siempre, y así no siempre se deja leer
    di(f"  se leyó {len(p)}"); revisar("<node" not in p or "Va muy bien" in p or "Va bien, con algunos reintentos" in p, "el enlace en vivo dice cuántos llegan"); time.sleep(3); foto("512c-enlace"); bajar(); foto("512d-barras"); atras()
    # una prueba que no gusta, se borra y se repite
    directo("Examen del chip"); time.sleep(2); foto("500-examen"); p = fresca(); revisar("Examinar el chip" in p and "Sin cable" in p, "abre el examen del chip"); arriba("Examinar el chip"); time.sleep(1.2); foto("500b-preguntando"); time.sleep(8); foto("500c-midiendo"); time.sleep(5); foto("500d-midiendo")
    revisar(ver("¿Se queda o la repites?", 130), "termina y pregunta si se queda"); time.sleep(1.5); foto("501-resultado"); p = fresca(); revisar("14 de 16" in p, "contestan 14 de 16, como el adaptador simulado"); revisar(not exam(), "nada se guarda sin decirlo")
    arriba("Borrarla y repetir"); time.sleep(3); revisar("Haciendo la prueba" in fresca(), "se puede borrar y repetir"); ver("¿Se queda o la repites?", 130); time.sleep(1); arriba("Guardar esta prueba"); time.sleep(2.5); foto("502-guardada"); g = exam(); di("  " + json.dumps(g, ensure_ascii=False)[:1800]); revisar(len(g) == 1 and g[0]["n"].endswith("sin cable") and "02:11:22:33" not in json.dumps(g), "se guarda con el aparato y cómo estaba conectado, sin la dirección completa")
    revisar(any(x[0] == "Llega al módem" for x in g[0]["x"]) if g else False, "con lo que llega al módem"); revisar(any(x[0] == "Bajada" for x in g[0]["x"]) if g else False, "y la velocidad medida")
    # la que sigue: con cable
    arriba("Hacer otra prueba"); ver("¿Se queda o la repites?", 130); time.sleep(1); foto("503-con-cable"); arriba("Guardar esta prueba"); time.sleep(2.5); g = exam(); revisar(sorted(x["n"].split(", ")[-1] for x in g) == ["con cable", "sin cable"], "la segunda queda con cable")
    yo = g[0]["n"].split(", ")[0] if g else ""; bajar(); foto("503b-lista"); bajar_a("Compararlas"); time.sleep(2); foto("504-comparar"); revisar("Comparar las pruebas" in fresca(), "las compara"); bajar(); foto("504b-comparar"); bajar(); foto("504c-comparar"); atras(); time.sleep(.6)
    bajar_a("Mandar todas"); time.sleep(3); foto("505-mandar"); t = sh(f"run-as {APP} cat cache/investigacion.txt"); revisar("2 pruebas juntas" in t and "con cable" in t and "sin cable" in t and "1 de 2" in t, "y las junta en un solo archivo"); atras(); time.sleep(1)
    # con el otro aparato
    adb("forward", "tcp:47815", "tcp:47815"); directo("Mi otro aparato"); time.sleep(1.5); arriba("Mostrar mi código"); time.sleep(2.5); m = re.search(r'content-desc="Código ([a-z0-9 ]+)"', pantalla()); revisar(bool(m), "da el código para enlazar")
    if m:
        k = base64.b64decode(pareja.pide(pareja.llave(m.group(1).replace(" ", "")), {"q": "enlace", "n": "Tablet de prueba"}, 2)["l"]); time.sleep(1); mia = {**g[0], "id": g[0]["id"] + 5, "n": "Tablet de prueba, con cable", "x": [["Aparato", "Tablet de prueba"], ["Cable", "Con cable"], ["Bajada", "44.0 Mbps"], ["Señal", "-50 dBm"]]}
        otra = {**mia, "id": mia["id"] + 1, "t": "velocidad", "n": "colada"}; r = pareja.pide(k, {"q": "examenes", "d": {"b": [], "v": [{"i": x["id"], "t": pega(x)} for x in (mia, otra)]}}); time.sleep(.8); revisar(r["n"] == 1 and len(r["d"]["v"]) == 2 and any(x["n"] == mia["n"] for x in exam()) and not any('"colada"' in l for l in guardadas()), "las pruebas pasan de un aparato al otro, y solo las del chip")
        directo("Examen del chip"); time.sleep(2.5); bajar(); foto("506-los-dos"); p = fresca(); revisar("Tablet de prueba, sin cable" in p and "Falta" in p, "y dice cuál falta"); bajar_a("Compararlas"); time.sleep(2); foto("506b-comparar"); atras(); time.sleep(.6); subir(); bajar_a(f"Borrar {yo}, con cable"); time.sleep(1); foto("507-borrar"); arriba("Borrar"); time.sleep(2)
        r = pareja.pide(k, {"q": "examenes", "d": {"b": [str(mia["id"])], "v": [{"i": x["id"], "t": pega(x)} for x in g]}}); time.sleep(.8); q = [x["n"] for x in exam()]; di(f"  quedan {q}"); revisar(len(r["d"]["b"]) >= 1 and q == [f"{yo}, sin cable"], "lo que se borra en uno no regresa del otro")
        inicio(); directo("Mi otro aparato"); time.sleep(1.5); bajar(4); tocar("Separarlos"); time.sleep(1); arriba("Separar"); time.sleep(1)
    inicio(); revisar(ver("Conectado a Casa Lalo", 5), "y la conexión sigue igual"); r = sh("ping -c 5 -i 0.3 192.168.50.1"); revisar(" 0% packet loss" in r, "sin perder paquetes"); viva()
    if NUEVO:      # al final: un chip que contesta como el de Lalo no vuelve a dar la temperatura hasta reiniciarse
        directo("Toda la información"); time.sleep(5); revisar("Temperatura" in baja_a("Temperatura"), "si el chip da la temperatura, se ve"); atras(); open("/tmp/firmware_viejo", "w").close(); time.sleep(40); directo("Toda la información"); time.sleep(6); p = baja_a('text="Firmware"'); foto("508-sin-temperatura"); revisar("Firmware" in p and "Temperatura" not in p, "si no la da, ni se nombra"); os.remove("/tmp/firmware_viejo"); atras(); directo("Lo que hizo la app"); time.sleep(1); revisar("Cuidar del calor" not in fresca(), "ni se ofrece cuidar del calor"); atras(); inicio()
def nuevas12():
    """Ideas 94 a 105 y las grabaciones. Con el adaptador en Casa Lalo"""
    import zipfile, io
    s = lambda t, n=1.5: (directo(t), time.sleep(n)); inicio()
    try: x = http.server.ThreadingHTTPServer(("127.0.0.1", 8099), Archivo); threading.Thread(target=x.serve_forever, daemon=True).start()
    except OSError: pass
    # tablero: a mano, de donde empieza a donde termina
    s("Tablero", 3); tocar("Got it", 3); time.sleep(3); foto("400-tablero"); tocar("Grabar"); time.sleep(1.5); revisar("Grabando " in pantalla(), "empieza a grabar a mano"); sh("timeout 14 nc -w 3 93.184.216.34 80 </dev/null; ping -c 8 -s 1200 -i 0.2 192.168.50.1 >/dev/null"); time.sleep(6); arriba("Marcar este momento"); foto("400e-marcar"); arriba("Subió el ping"); time.sleep(6); foto("400b-grabando"); arriba("Terminar"); time.sleep(1); foto("400c-nombre"); escribe("7777"); tocar("Guardar"); time.sleep(3); foto("400d-archivo"); g = [l for l in guardadas() if '"7777"' in l]; revisar(bool(g) and "Subió el ping" in g[0] and "Subió el ping" in pantalla(), "lo que se marcó sale en la grabación"); revisar(len(g) == 1 and '"t":"grabacion"' in g[0], "la grabación queda en un archivo con su nombre"); atras(); time.sleep(1)
    tocar("Opciones del tablero"); time.sleep(1); foto("401-opciones"); atras(); atras(); viva()
    # sola: una descarga de la propia app, con el nombre del archivo
    sh("rm -f '/sdcard/Download/WiFi Driver/'*.bin"); compartir("http://10.99.2.2:8099/video.bin"); time.sleep(11); s("Tablero", 3); foto("402-sola"); revisar("Grabando sola" in pantalla(), "se pone a grabar sola cuando algo descarga fuerte"); fin = time.time() + 110; g = []
    while time.time() < fin and not g: time.sleep(4); g = [l for l in guardadas() if '"solo":true' in l and "Se seguía" not in l and "prueba.bin" in l]
    revisar(bool(g) and "prueba.bin" in g[0], "y al terminar la guarda con el nombre de lo que bajó"); di("  " + (g[0][:400] if g else "nada")); atras()
    # por qué va lento
    s("¿Por qué va lento?"); foto("410-lento"); tocar("Buscar al culpable"); time.sleep(9); foto("410b-buscando"); revisar(ver("Lo que medí", 110) or "Buscar otra vez" in pantalla(), "llega a un veredicto"); time.sleep(1); foto("411-veredicto"); bajar(); foto("411b-datos"); atras(); revisar(any('"t":"lento"' in l for l in guardadas()), "y lo guarda"); viva()
    # historial con diez días inventados
    l = []; z = int(time.time()); random.seed(7)
    for m in range(10 * 1440, 0, -2):
        t = z - m * 60; h = time.gmtime(t).tm_hour
        if random.random() < .3: continue
        v = random.uniform(4, 9) * (1.7 if h > 18 else 1) + 3 * (m // 1440 % 3); l.append(f"{t * 1000},{v:.2f},{v / 3:.2f},{v / 6:.2f},{int(random.gauss(45, 8)) + (90 if h == 21 else 0)},{-55 - m // 1440 % 4 * 5},6,40,286,48,{(z - m * 60) % 86400},0,Casa Lalo")
    sh(f"run-as {APP} cp files/caja.csv files/caja.antes"); open("/tmp/caja.csv", "w").write("\n".join(l) + "\n"); adb("push", "/tmp/caja.csv", "/data/local/tmp/caja.csv"); sh("chmod 644 /data/local/tmp/caja.csv"); sh(f"run-as {APP} cp /data/local/tmp/caja.csv files/caja.csv")
    s("Historial", 2.5); foto("420-dia"); revisar("Lo mejor" in pantalla(), "dibuja el historial"); punto("Gráfica de velocidad", .5, .5); foto("420b-dedo"); tocar("Semana"); time.sleep(2); foto("420c-semana"); tocar("Ping"); time.sleep(1.2); foto("420d-ping"); arriba("Mes"); arriba("Velocidad"); time.sleep(2); foto("420e-mes"); arriba("Hora"); time.sleep(2); foto("420f-hora"); revisar("Historial" in pantalla(), "y por hora, semana y mes"); atras(); sh(f"run-as {APP} cp files/caja.antes files/caja.csv")
    # alcance, con alguien que camina derecho
    sh(f"am start -n {APP}/.Principal --es herramienta 'Hasta dónde llega' --ei falso 4"); time.sleep(1.5); foto("430-alcance"); tocar("Empezar a caminar"); time.sleep(7); foto("430b-caminando"); time.sleep(9); sh("input tap 540 1502"); revisar(ver("Sirve bien hasta", 8), "dice hasta dónde llega"); time.sleep(1.2); foto("430c-aros"); di("  " + " | ".join(x[-90:] for x in sh("logcat -d -s WifiDriver").splitlines() if "alcance:" in x)); atras(); sh(f"am start -n {APP}/.Principal --es herramienta 'Glosario' --ei falso 0"); time.sleep(1.5)
    # glosario
    foto("440-glosario"); tocar("Buscar una palabra"); escribe("dbm"); time.sleep(1); foto("440b-dbm"); revisar("Con qué fuerza llega" in pantalla() and "dBm" in pantalla(), "explica las palabras"); atras(); atras()
    # concentración
    s("Concentración", 2.5); foto("450-enfoque"); tocar("Apps que se quedan sin internet"); time.sleep(3); bajar_a("Chrome", 14); time.sleep(.5); atras(); time.sleep(.8); tocar("Empezar"); time.sleep(2); foto("450b-activo"); revisar("te faltan" in pantalla() or "faltan" in pantalla(), "empieza a contar"); revisar(not chrome("http://example.com/?enfoque", s=10), "la app que distrae se queda sin internet"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); s("Concentración", 1.5); tocar("Dejarlo"); time.sleep(.8); foto("450c-dejarlo"); v = [n for n in re.findall(r"<node[^>]+>", pantalla()) if 'text="Dejarlo"' in n]
    if v: a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', v[-1]).groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(1.5)
    revisar(chrome("http://example.com/?libre", s=30), "y al terminar ya navega"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); inicio(); viva()
    # avisos y visitas
    s("Avisos", 1.5); foto("460-avisos"); bajar(); bajar_a("Callarme de noche"); time.sleep(.8); bajar(); foto("460b-silencio"); bajar_a("Callarme de noche"); atras()
    s("De visita", 1.5); foto("470-visita"); tocar("Estoy de visita en «Casa Lalo»"); time.sleep(1); escribe("Casa de mi tia"); tocar("Guardar"); revisar(ver("Estás aquí", 8), "guarda una casa de visita"); time.sleep(1); foto("470b-aqui"); tocar("Quitar"); time.sleep(.8); tocar("Quitarla"); time.sleep(1.5); revisar(ajuste("visitaMia") is None, "y al quitarla regresan sus ajustes"); inicio(); ver("Conectado a Casa Lalo", 10)
    # por QR
    s("Pasar mi configuración", 1.5); foto("480-pasar"); tocar("Mostrar mis códigos"); q = []; fin = time.time() + 40
    while time.time() < fin and not q: time.sleep(1.5); q = [x for x in sh("logcat -d -s WifiDriver").splitlines() if "por QR:" in x]
    time.sleep(1); foto("480b-codigos"); di("  " + (q[-1][-120:] if q else "sin dato")); revisar(bool(q) and "ida y vuelta bien" in q[-1], "hace los códigos y se leen de regreso idénticos"); inicio()
    # investigaciones
    s("Mis investigaciones", 2.5); foto("490-lista"); tocar("Buscar por nombre o red"); escribe("7777"); time.sleep(1); foto("490b-busca"); atras(); bajar_a("Guardar la copia ahora", 14); time.sleep(5); foto("490c-copia"); b = adb("exec-out", "cat '/sdcard/Download/WiFi Driver/Investigaciones de WiFi Driver.zip'", bin=True)
    try: n = zipfile.ZipFile(io.BytesIO(b)).namelist()
    except Exception as x: n = [repr(x)]
    di("  zip: " + "; ".join(n)[:600]); revisar(any("7777.csv" in x for x in n) and "Historia por minuto.csv" in n, "la copia en Descargas se abre y trae todo"); inicio()
    # dos frente a frente, y cuánto tarda algo
    s("Mis investigaciones", 2.5); arriba("7777"); time.sleep(1.5); foto("491-marcada"); bajar_a("Comparar"); time.sleep(1.5); foto("491b-con-cual"); arriba("canción de prueba.bin"); time.sleep(2); foto("491c-frente"); p = pantalla(); revisar("Frente a frente" in p and "canción de prueba.bin" in p and "7777" in p, "compara dos grabaciones"); bajar(); foto("491d-datos"); inicio()
    s("¿Cuánto va a tardar?", 2); foto("492-tarda"); arriba("500"); escribe("700"); sh("input keyevent BACK"); time.sleep(1); foto("492b-tiempo"); p = pantalla(); revisar("a tu velocidad de siempre" in p or "a la velocidad que" in p, "calcula lo que tarda una descarga"); atras(); inicio()
    # el toque en un aviso
    sh(f"am start -n {APP}/.Principal -a com.lalocf.wifidriver.LLEVA --es lleva '¿Por qué va lento?'"); time.sleep(2); foto("493-lleva"); p = fresca(); revisar("¿Por qué va lento?" in p and ("Buscar al culpable" in p or "Buscar otra vez" in p), "un aviso lleva a su herramienta"); atras(); inicio()
    # temas
    s("Apariencia", 1.5); foto("495-temas"); tocar("Tema Océano"); time.sleep(3); foto("495b-oceano"); atras(); inicio(); time.sleep(1); foto("495c-inicio"); s("Apariencia", 1.5); bajar_a("Tema Neón"); time.sleep(3); bajar_a("Vino"); time.sleep(3); foto("495d-vino"); bajar_a("Guardar esta combinación"); time.sleep(1); escribe("Mio"); tocar("Guardar"); time.sleep(3); revisar("&quot;n&quot;" in (ajuste("temas") or ""), "guarda un tema propio"); foto("495e-mio"); subir(); bajar_a("Tema Adaptador"); time.sleep(3); atras(); inicio(); revisar(ajuste("temaFondo") == "0", "y regresa al de siempre"); viva()
def copia_completa():
    """Hace una copia de todo, la trae de regreso y la app se vuelve a abrir. Al final deja el adaptador conectado otra vez"""
    global sim
    PID[0] = sh(f"pidof {APP}").strip(); directo("Copia completa"); time.sleep(1.2); foto("360-copia"); tocar("Hacer la copia"); time.sleep(1); clave("clave99"); tocar("Hacer la copia"); ver("copia-completa.wifidriver", 40); time.sleep(1); foto("361-compartir"); b = adb("exec-out", "run-as", APP, "cat", "cache/copia-completa.wifidriver", bin=True); open("/tmp/todo", "wb").write(b); revisar(b[:4] == b"WFD1" and len(b) > 3000 and b"Casa Lalo" not in b, f"la copia completa sale cifrada ({len(b) // 1024} KB)")
    adb("push", "/tmp/todo", "/sdcard/Download/copia-completa.wifidriver"); atras(); time.sleep(1); tocar("Traer una copia"); time.sleep(3)
    if "copia-completa.wifidriver" not in pantalla(): tocar("Show roots"); time.sleep(1); tocar("Downloads"); time.sleep(2)
    tocar("copia-completa.wifidriver"); time.sleep(1.5); clave("clave99"); time.sleep(.5); tocar("Abrir"); revisar(ver("¿La traigo?", 25), "abre la copia y dice qué trae"); revisar("investigacion" in pantalla(), "la copia trae las investigaciones"); foto("362-trae"); tocar("Traerla"); time.sleep(6); viejo = PID[0] or "?"; PID[0] = sh(f"pidof {APP}").strip(); revisar(PID[0] != "" and PID[0] != viejo and "Copia completa" not in pantalla(), "la app se vuelve a abrir"); foto("363-abierta")
    try: sim.wait(10)
    except Exception: sim.kill()
    sim = simular(); sh(f"am start -n {APP}/.Principal --ei simulador 9999"); revisar(ver("Conectado a Casa Lalo", 45), "con todo y sus contraseñas"); PID[0] = sh(f"pidof {APP}").strip()
def nuevas10():
    """Lo de la 1.0.0. Con el adaptador en Casa Lalo"""
    s = lambda t, n=1.5: (directo(t), time.sleep(n))
    inicio(); tocar("Herramientas"); time.sleep(1); subir(); foto("200-herramientas"); bajar_a("Señal y lugar, 10 herramientas"); time.sleep(.8); foto("200b-grupo"); revisar("Mapas de tu casa" in pantalla(), "los grupos de Herramientas se abren"); bajar_a("Señal y lugar, 10 herramientas")
    # un día completo para la calificación y la ciudad
    z = int(time.time()); hoy = z - z % 86400; random.seed(4); l = []
    for d in range(6, -1, -1):
        for m in range(0, 1440, 2):
            t = hoy - d * 86400 + m * 60; h = m / 60
            if t > z - 60 or random.random() < (.75 if h < 7 else .15): continue
            v = random.uniform(1, 9) * (1.6 if h > 17 else 1); l.append(f"{t * 1000},{v:.2f},{v / 3:.2f},0.60,{random.choice([28, 35, 44, 60, 95 if h > 19 else 40])},{-58 - (d % 3) * 8},6,20,72,48,{int(h * 3600) + 60},0,Casa Lalo")
    sh(f"run-as {APP} cp files/caja.csv files/caja.antes"); open("/tmp/caja.csv", "w").write("\n".join(l) + "\n"); adb("push", "/tmp/caja.csv", "/data/local/tmp/caja.csv"); sh("chmod 644 /data/local/tmp/caja.csv"); sh(f"run-as {APP} cp /data/local/tmp/caja.csv files/caja.csv")
    s("Calificación del día", 3); foto("201-nota"); revisar(re.search(r'(Hoy|Ayer): [\d.]+ de 10', pantalla()) is not None, "califica el día"); atras()
    s("Tu día en 3D", 5); foto("202-ciudad"); revisar("Toca un edificio" in pantalla(), "arma la ciudad del día"); sh("input tap 540 760"); time.sleep(2); foto("202b-ciudad"); tocar("Día anterior"); time.sleep(3); foto("202c-ayer"); atras(); sh(f"run-as {APP} cp files/caja.antes files/caja.csv")
    chrome("http://example.com/?mundo"); chrome("http://info.cern.ch", "CERN", 12); sh(f"am start -n {APP}/.Principal"); time.sleep(1)
    s("Tus datos por el mundo", 9); foto("203-mundo"); revisar("datos por el mundo:" in sh("logcat -d -s WifiDriver"), "dice con qué países se está hablando"); bajar(); time.sleep(1); foto("203b-mundo"); atras()
    s("Tu módem a tu gusto", 3); foto("204-gusto"); tocar("Cuerpo, color 3"); tocar("Luces y ondas, color 5"); bajar(); tocar("4"); time.sleep(.6); subir(); time.sleep(1); foto("204b-gusto"); atras(); inicio(); tocar("Dibujo en 3D"); time.sleep(4); foto("204c-inicio"); tocar("Dibujo plano")
    s("¿Mi red es la de siempre?", 3); revisar(ver("es la de siempre", 45), "conoce la red de siempre"); foto("205-segura"); sh("ping -c 1 -W 1 10.99.0.8"); inicio(); tocar("Canales"); time.sleep(7); s("¿Mi red es la de siempre?", 1); tocar("Revisar ahora"); revisar(ver("Hay una red falsa con tu nombre", 40), "descubre una red gemela"); time.sleep(.5); foto("205b-gemela"); atras()
    s("Ver la señal", 5); foto("206-camara"); atras(); s("Entrar con QR", 4); foto("206b-qr"); atras(); s("¿Hay metal estorbando?", 2); foto("206c-metal"); atras(); viva()
    sh(f"am start -n {APP}/.Principal --es herramienta '¿Dónde pongo el módem?' --ei falso 3"); time.sleep(2); foto("207-pisos"); tocar("Opciones del mapa"); time.sleep(.6); foto("207b-opciones"); tocar("Empezar otro mapa"); time.sleep(.8); tocar("Empezar a caminar"); time.sleep(14); foto("207c-pisos"); fin = time.time() + 30
    while time.time() < fin and "mapa: Piso 1" not in sh("logcat -d -s WifiDriver"): time.sleep(1)
    revisar("mapa: Piso 1" in sh("logcat -d -s WifiDriver"), "nota solo que se subió un piso"); time.sleep(14); foto("207d-pisos"); sh("input tap 540 1852"); time.sleep(3); foto("207e-pisos"); tocar("Planta baja"); time.sleep(2); foto("207f-abajo"); bajar(); tocar("Mis mapas"); time.sleep(1); foto("207g-mapas"); atras(); atras()
    # el otro aparato
    import pareja; adb("forward", "tcp:47815", "tcp:47815"); s("Mi otro aparato", 1.5); foto("208-pareja"); tocar("Mostrar mi código"); time.sleep(2.5); foto("208b-codigo"); m = re.search(r'content-desc="Código ([a-z0-9 ]+)"', pantalla()); r = {}
    try:
        k = pareja.llave(m.group(1).replace(" ", "")); r = pareja.pide(k, {"q": "enlace", "n": "Tablet de prueba"}, 2); import base64; k = base64.b64decode(r["l"])
        revisar(len(k) == 32, "enlaza otro aparato con el código"); e = pareja.pide(k, {"q": "estado"}); di(f"  estado: {e}"); revisar(e["red"] == "Casa Lalo" and e["fase"] == "EN_LINEA", "el otro ve cómo va este")
        pareja.pide(k, {"q": "orden", "h": "perfil", "x": 1}); time.sleep(1); revisar(pareja.pide(k, {"q": "estado"})["perfil"] == 1, "y lo maneja"); pareja.pide(k, {"q": "orden", "h": "perfil", "x": 0})
        d = pareja.pide(k, {"q": "junta", "d": {"claves": [{"r": "Red de la tablet".encode().hex(), "c": "clave de allá", "t": 5}], "conocidos": {"n_0a0b0c0d0e78": "Impresora"}, "ordenes": "[]", "ajustes": {}, "mapas": []}}); revisar("1 contraseña" in d["r"] and any(bytes.fromhex(x["r"]) == b"Casa Lalo" and x["c"] == "secreto123" for x in d["d"]["claves"]) and d["d"]["mapas"], f"los dos quedan iguales ({d['r']})")
        x = pareja.pide(k, {"q": "radar"}); revisar("v" in x, f"le dice al otro lo que oye ({len(x.get('v', []))})")
        for q, n in ((lambda: pareja.pide(os.urandom(32), {"q": "estado"}), "sin la llave"), (lambda: pareja.pide(k, {"q": "estado"}, reto_falso=True), "con un mensaje repetido")):
            try: q(); ok = False
            except Exception: ok = True
            revisar(ok, f"no contesta {n}")
    except Exception as x: revisar(False, f"habla con el otro aparato: {x!r}")
    time.sleep(1); revisar(ver("Adaptador en «Casa Lalo»", 25), "y esta app también sabe preguntarle al otro"); foto("208c-enlazados"); bajar_a("Sincronizar ahora"); revisar(ver("Ya están iguales", 40), "sincroniza con un toque"); foto("208d-iguales"); tocar("Entendido"); atras(); s("Redes guardadas"); revisar("Red de la tablet" in pantalla(), "llegó la contraseña del otro"); atras(); viva()
    # repetidor, primero solo repartiendo el internet del teléfono
    s("Repetidor", 3); bajar_a("Teléfono"); time.sleep(.5); leer_clave(); subir(); tocar("Prender mi red"); revisar(ver("2 aparatos conectados", 60), "el repetidor recibe aparatos"); time.sleep(2); foto("209c-repartiendo"); revisar("Repartiendo el" in pantalla() or "Repartiendo tus" in pantalla(), "reparte el internet del teléfono"); atras()
    s("Radar", 8); foto("210-radar"); time.sleep(6); foto("210b-radar"); tocar("Opciones del radar"); time.sleep(.8); foto("210c-opciones"); tocar("Listo"); atras(); inicio(); foto("210d-inicio"); viva()
    t = open("capturas/simulador.txt").read(); revisar("visita: pagina de" in t and "una pagina completa" not in t, "una visita navega por el repetidor"); s("Repetidor", 1); tocar("Apagar mi red"); time.sleep(2); subir(); bajar_a("Automático"); inicio()
    if not ver("Conectado a Casa Lalo", 25): bajar_a("Casa Lalo"); time.sleep(.8); tocar("Conectar"); revisar(ver("Conectado a Casa Lalo", 25), "y al apagarlo regresa a su red")
    s("¿Qué internet uso?", 1.5); foto("211-fuente"); tocar("Datos móviles"); revisar(ver("Lo escogiste tú", 25), "cambia a los datos móviles"); foto("211b-datos"); r = sh("echo | nc -w 6 example.com 80; echo $?"); revisar(r.strip().endswith("0"), "y navega por ellos"); tocar("Wi-Fi del adaptador"); time.sleep(2); atras()
    # red de plaza
    sh("ping -c 1 -W 1 10.99.0.9"); inicio(); tocar("Desconectar"); ver("Adaptador listo", 15); bajar_a("Casa Lalo"); time.sleep(.8); tocar("Conectar"); subir(); revisar(ver("Entrar a esta red", 40), "nota que la red pide entrar en una página"); foto("212-portal"); tocar("Entrar a esta red"); time.sleep(6); foto("212b-portal"); sh("input tap 540 620"); revisar(ver("Internet funcionando", 40), "entra por su página y ya hay internet"); foto("212c-listo"); sh("ping -c 1 -W 1 10.99.0.10"); inicio(); viva()
def nuevas8():
    """Lo de la 0.8.0"""
    tocar("Dibujo en 3D"); time.sleep(5); foto("110-duo"); sh("input swipe 300 560 520 580 300"); time.sleep(.3); foto("110b-duo")
    s = http.server.ThreadingHTTPServer(("127.0.0.1", 8099), Archivo); threading.Thread(target=s.serve_forever, daemon=True).start()
    compartir("mira http://10.99.2.2:8099/pagina"); revisar(ver("hola", 20), "un enlace compartido que es una página se abre en el navegador"); foto("111-descargas"); inicio()
    sh(f"am start -n {APP}/.Principal --ei normal 1"); compartir("http://10.99.2.2:8099/ir"); time.sleep(12); foto("112-bajando")
    sh(f"su 0 am startservice -n {APP}/.red.DescargaService -a pausar"); revisar(ver("En pausa", 20), "se puede pausar"); revisar("canción de prueba.bin" in pantalla(), "saca el nombre del archivo, con acentos y espacios");        # mientras baja, la pantalla cambia tanto que uiautomator no alcanza a leerla
    foto("112b-pausa"); antes = sum(1 for a, b in Archivo.vistos if b - a > 1); time.sleep(3); revisar(ver("En pausa", 2) and antes == sum(1 for a, b in Archivo.vistos if b - a > 1), "y en pausa no pide nada"); revisar(antes >= 4, f"usa varias conexiones ({antes})")
    atras(); time.sleep(.6); herramienta("Descargas"); time.sleep(1); tocar_ultimo("Seguir"); time.sleep(7); atras(); tocar("Conexión"); time.sleep(1); foto("113-volando"); revisar(ver("Va volando", 8), "nota que va mucho más rápido de lo normal")
    subir(); bajar_a("Desconectar"); revisar(ver("Tu internet va volando", 6), "con el candado pregunta antes de desconectar"); foto("114-candado"); tocar("Dejarlo como está"); subir()
    sh("cmd statusbar expand-notifications"); time.sleep(4); foto("115-avisos"); sh("cmd statusbar collapse"); time.sleep(1)
    herramienta("Descargas"); revisar(ver("Lista · ", 150), "termina la descarga"); time.sleep(1); foto("116-lista"); bajar(); time.sleep(.5); foto("116b-opciones"); d = adb("exec-out", "cat '/sdcard/Download/WiFi Driver/canción de prueba.bin'", bin=True)
    revisar(hashlib.sha256(d).digest() == hashlib.sha256(Archivo.D).digest(), f"y el archivo quedó idéntico ({len(d)} bytes)"); atras()
    # Ocho días de caja negra, como los de un módem que se prende en la mañana y corre más tras varias horas
    l = []; hoy = int(time.time() // 86400) * 86400
    for d in range(8, 0, -1):
        for m in range(8 * 60, 23 * 60, 3): h = (m - 480) / 60; v = random.uniform(6.5, 9) * (1.7 if h > 6 else 1); l.append(f"{(hoy - d * 86400 + m * 60) * 1000},{v:.2f},{v / 2:.2f},0.80,45,-52,6,20,72,48,{int(h * 3600) + 60},0,Casa Lalo")
    for m in range(20 * 60, 0, -4): v = random.uniform(5, 9); l.append(f"{int(time.time() - m * 60) * 1000},{v:.2f},{v / 2:.2f},0.80,45,-52,6,20,72,48,{(1200 - m) * 60 + 60},0,Casa Lalo")
    open("/tmp/caja.csv", "w").write("\n".join(l) + "\n"); adb("push", "/tmp/caja.csv", "/data/local/tmp/caja.csv"); sh("chmod 644 /data/local/tmp/caja.csv"); sh(f"run-as {APP} cp /data/local/tmp/caja.csv files/caja.csv")
    herramienta("Tu módem"); revisar(ver("7 h ", 12), "dice cuánto lleva encendido el módem"); foto("117-modem"); bajar(); time.sleep(.5); foto("117b-modem"); atras()
    herramienta("¿Por qué cambió la velocidad?"); tocar("Buscar")
    for k in range(7):
        bien = ver("Buscar en otro lado" if k < 6 else "Empezar de nuevo", 120); revisar(bien, f"el investigador revisa el lugar {k + 1}"); time.sleep(.6); foto(f"118-{k + 1}")
        if not bien: break
        if k < 6: tocar("Buscar en otro lado"); time.sleep(1)
    revisar(ver("El tiempo encendido influye", 5), "y nota que influye el tiempo encendido"); bajar(); foto("118-8"); atras(); sh(f"am start -n {APP}/.Principal --ei normal 0"); time.sleep(1)
    tocar("Velocidad"); tocar("Empezar prueba"); time.sleep(20); revisar(ver("Empezar prueba", 80), "mide la velocidad con el adaptador"); time.sleep(.5); foto("118-9")
    herramienta("Tu paquete"); tocar("Poner mi paquete"); time.sleep(1); tocar("GB del paquete"); sh("input text 50"); time.sleep(.5); foto("119-editar"); tocar("Guardar"); revisar(ver("quedan de 50", 6), "lleva la cuenta del paquete"); time.sleep(1); foto("119b-paquete"); bajar(); tocar("Toca para ponerlo"); time.sleep(.8); sh("input text 150"); tocar("Guardar"); time.sleep(1.5); foto("119e-prometen"); bajar(); bajar_a("Hacer el reporte en PDF"); time.sleep(5); foto("119c-compartir")
    d = adb("exec-out", "run-as", APP, "cat", "cache/reporte-de-internet.pdf", bin=True); open("capturas/119d-reporte.pdf", "wb").write(d); revisar(d[:5] == b"%PDF-", "hace el reporte en PDF"); atras(); time.sleep(.6)
    if "Tu paquete" in pantalla(): atras()
    herramienta("Antes y después"); tocar("Medir antes"); revisar(ver("Ya lo moví, medir después", 60), "mide el antes"); tocar("Ya lo moví, medir después"); revisar(ver("Medir después otra vez", 60), "y lo compara con el después"); time.sleep(.6); foto("120-antes"); atras()
    herramienta("Perfil según la red"); tocar("Casa Lalo"); time.sleep(.8); foto("121-perfil"); tocar("Ahorrar"); time.sleep(1); atras(); tocar("Conexión"); subir(); time.sleep(1); foto("121b-perfil"); revisar(re.search(r'content-desc="Perfil Ahorrar"[^>]*selected="true"', pantalla()) is not None, "cada red pone su perfil"); tocar("Perfil Normal")
    herramienta("Perfil según la red"); tocar("Casa Lalo"); time.sleep(.8); tocar("No cambiar nada"); time.sleep(.6); atras()
    herramienta("Tablero"); time.sleep(3); tocar("Got it", 6); time.sleep(3); foto("122-tablero"); revisar(viva() is None, "abre el tablero"); atras()
    buscar("contrasena"); foto("123-buscar"); revisar("QR de tu red" in pantalla() and "Modo juego" not in pantalla(), "el buscador entiende otras palabras y sin acentos"); tocar("QR de tu red"); time.sleep(1.2); foto("124-qr"); revisar(ver("Que lo escanee con la cámara", 5), "hace el QR de la red"); atras(); tocar("Conexión"); tocar("Dibujo plano")
def tocar_ultimo(t):
    v = [n for n in re.findall(r"<node[^>]+>", pantalla()) if f'text="{t}"' in n]
    if not v: revisar(False, f"se ve «{t}»"); return
    # la más nueva va arriba
    a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', v[0]).groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.6)
def nuevas():
    r = sh("ip addr show tun0"); revisar("inet6 2001:db8:50" in r or "IPv6" in sh(f"run-as {APP} cat shared_prefs/cerebro.xml"), "toma la IPv6 del router")
    r = sh("ping -c 1 -W 4 example.com"); revisar("bytes from" in r, "resuelve nombres por el adaptador")
    tocar("Perfil Jugar"); revisar(ver("Tus juegos van primero", 5), "cambia de perfil"); time.sleep(.5); foto("90-perfil"); tocar("Perfil Normal")
    herramienta("Radar"); revisar(ver("en tu red ·", 40), "el radar encuentra equipos y vecinos"); time.sleep(12); foto("91-radar"); sh("input swipe 300 700 620 760 350"); time.sleep(.6); foto("91b-radar"); atras()
    ancho()
    herramienta("Mapa de señal"); punto("Plano de tu casa", .3, .4); tocar("Sala"); time.sleep(2); foto("94-midiendo"); revisar(ver("Sala: -48 dBm", 15), "mide un cuarto"); punto("Plano de tu casa", .75, .75); tocar("Cocina"); ver("Cocina: -48 dBm", 15); time.sleep(.5); foto("94b-mapa"); atras()
    herramienta("Modo juego"); time.sleep(1.5); foto("95-juego"); atras()
    herramienta("¿Por dónde juego mejor?"); tocar("Medir"); revisar(ver("Medir otra vez", 120), "compara por dónde jugar"); time.sleep(.6); foto("96-comparar"); atras()
    sh("am start -a android.intent.action.VIEW -d http://example.com com.android.chrome"); time.sleep(12); sh(f"am start -n {APP}/.Principal"); time.sleep(1)
    herramienta("Tráfico por app"); revisar(ver("Chrome", 15), "ve a Chrome usando el adaptador"); tocar("Chrome"); time.sleep(.8); tocar("A dónde se conecta"); revisar(ver("Se ha conectado a", 10), "dice a dónde se conecta una app"); time.sleep(1); foto("97-destinos"); atras(); atras()
    sumar()
    herramienta("Horarios"); tocar("Agregar un horario"); time.sleep(2.5); bajar_a("Chrome"); time.sleep(1); foto("98-horario"); tocar("Guardar"); revisar(ver("11 pm a 7 am", 5), "guarda un horario"); time.sleep(.5); foto("98b-horarios"); atras()
    herramienta("Horas buenas y malas"); time.sleep(1); foto("99-horas"); atras()
    herramienta("Tu semana"); time.sleep(3.5); foto("100-semana"); tocar("Compartir como imagen"); time.sleep(4); foto("100b-compartir"); open("capturas/100c-tarjeta.png", "wb").write(adb("exec-out", "run-as", APP, "cat", "cache/mi-semana.png", bin=True)); atras(); time.sleep(.5)
    if "Compartir como imagen" in pantalla(): atras()
    sh("ping -c 1 -W 1 10.99.1.92"); fin = time.time() + 60; ok = False
    while time.time() < fin and not ok: ok = "92 °C" in sh(f"run-as {APP} cat shared_prefs/cerebro.xml"); time.sleep(2)
    revisar(ok, "baja la potencia cuando el chip se calienta"); tocar("Conexión"); tocar("Dibujo en 3D"); time.sleep(6); foto("101-3d-caliente"); tocar("Dibujo plano"); sh("ping -c 1 -W 1 10.99.1.47"); herramienta("Lo que hizo la app"); time.sleep(1); foto("102-diario"); atras()
    herramienta("Bloqueo de anuncios"); bajar_a("Apuestas"); r = ""; fin = time.time() + 40
    while time.time() < fin and "0.0.0.0" not in r and "127.0.0.1" not in r: time.sleep(3); r = sh("ping -c 1 -W 1 www.bet365.com")
    revisar("0.0.0.0" in r or "127.0.0.1" in r, "la lista de apuestas se descarga y bloquea"); subir(); time.sleep(2.5); foto("103-listas"); atras()
    tocar("Ajustes"); subir(); bajar_a("Apariencia"); time.sleep(.6); foto("104-apariencia"); bajar_a("Morado"); time.sleep(2.5); foto("104b-morado"); bajar_a("Negro puro"); time.sleep(2.5); foto("104c-negro"); atras(); tocar("Conexión"); time.sleep(1); foto("104d-portada"); tocar("Dibujo en 3D"); time.sleep(3); foto("104e-portada3d"); tocar("Dibujo plano")
    tocar("Ajustes"); subir(); bajar_a("Apariencia"); bajar_a("Verde"); time.sleep(2.5); bajar_a("Carbón"); time.sleep(2.5); atras(); tocar("Conexión")
    for t in ("BotonPerfil", "BotonAdaptador"): sh(f"cmd statusbar add-tile {APP}/.motor.{t}")
    sh("cmd statusbar expand-settings"); time.sleep(3); foto("105-botones"); sh("cmd statusbar collapse"); time.sleep(1)
    bien = False
    for _ in range(3):      # Android a veces todavía no escucha al botón
        sh(f"cmd statusbar click-tile {APP}/.motor.BotonPerfil"); time.sleep(2); bien = ver("Tus juegos van primero", 6)
        if bien: break
    revisar(bien, "el botón rápido cambia el perfil"); tocar("Perfil Normal")
    tocar("Desconectar"); ver("Adaptador listo", 15); sh("input swipe 540 1700 540 1000 300"); time.sleep(.8); bajar_a("Solo WPA3"); time.sleep(1); clave("secreto de lalo"); tocar("Conectar"); time.sleep(1.2); foto("106-onda")
    revisar(ver("Conectado a Solo WPA3", 25), "se conecta a una red solo WPA3"); r = sh("ping -c 3 -i 0.3 192.168.50.1"); revisar(" 0% packet loss" in r, "y pasa datos por ella"); foto("106b-wpa3")
    subir(); tocar("Desconectar"); ver("Adaptador listo", 15); sh("input swipe 540 1700 540 1000 300"); time.sleep(.8); bajar_a("Casa Lalo"); time.sleep(.8); tocar("Conectar"); revisar(ver("Conectado a Casa Lalo", 25), "y regresa a la de siempre"); subir()
def sin_adaptador():
    herramienta("Bloqueo de anuncios"); tocar("También sin el adaptador"); r = ""; fin = time.time() + 20
    while time.time() < fin and "0.0.0.0" not in r and "127.0.0.1" not in r: time.sleep(2); r = sh("ping -c 1 -W 1 www.googletagmanager.com")
    revisar("0.0.0.0" in r or "127.0.0.1" in r, "sin el adaptador también bloquea anuncios"); sh("pm grant com.android.chrome android.permission.POST_NOTIFICATIONS"); sh("am start -a android.intent.action.VIEW -d http://example.com/?sin com.android.chrome"); bien = ver("Example Domain", 30); foto("107b-chrome"); revisar(bien, "y las páginas abren normal"); sh(f"am start -n {APP}/.Principal"); time.sleep(1); foto("107-sin-adaptador"); di(sh("dumpsys activity services " + APP + " | grep -i 'foregroundServiceType\\|isForeground'").strip()[:300]); tocar("También sin el adaptador"); time.sleep(2); r = sh("ip addr"); revisar("10.111.222.1" not in r, "y se apaga al quitarlo"); atras()
def simular(): p = subprocess.Popen([sys.executable, "pruebas/chip_simulado.py", "tcp:9999", "app/src/main/assets/fw", f"{C}/vendor/lmac_msg.h", "u02", *v], stdout=open("capturas/simulador.txt", "a"), stderr=subprocess.STDOUT, env={**os.environ, "VARIA": "1"}); time.sleep(1); return p

sh("logcat -c"); sh(f"am start -W -n {APP}/.Principal")
telMode = ver("Revisar mi conexión", 10)
revisar(telMode or ver("Conecta tu adaptador", 4), "sin adaptador, muestra la red del teléfono o pide el adaptador"); time.sleep(1); foto("1-sin-adaptador")
if telMode:
    tocar("Revisar mi conexión"); revisar(ver("Internet", 10) and ver("Estabilidad", 3), "abre el diagnóstico de la conexión"); time.sleep(2); foto("1b-diagnostico"); atras()
en3d("60-3d-telefono")
if not RAPIDO:
    # --- Sin adaptador: las pruebas miden el internet del propio teléfono
    tocar("Velocidad"); time.sleep(.6); foto("20-velocidad"); tocar("Empezar prueba"); time.sleep(14); foto("21-midiendo")
    revisar(ver("Empezar prueba", 70) and ver("Ping mientras descargas", 5), "la prueba de velocidad termina con servidores reales"); time.sleep(.6); foto("22-velocidad-lista"); bajar(); foto("23-velocidad-abajo")
    herramienta("Ping para juegos"); revisar(ver("Medir otra vez", 60), "mide las zonas de juego"); foto("24-juegos"); atras()
    herramienta("DNS más rápido"); revisar(ver("Comparar otra vez", 60), "compara los DNS"); foto("25-dns"); atras()
    herramienta("Ping en vivo"); time.sleep(5); foto("26-ping-sin-adaptador"); atras(); foto("27-herramientas"); tocar("Conexión")
if RAPIDO: sh(f"am start -n {APP}/.Principal"); time.sleep(3)
if not NUEVO: cada_una("sin adaptador"); reglas_sin_adaptador()
inicio()
sim = simular(); sh(f"am start -n {APP}/.Principal --ei simulador 9999"); time.sleep(.5); foto("2-cargando")
hay = ver("Casa Lalo", 40); revisar(hay, "carga el firmware y lista las redes")
if not hay: di("sin redes no tiene caso seguir"); diario.close(); sys.exit(1)
time.sleep(1.2); foto("3-redes")
tocar("Casa Lalo"); time.sleep(1); foto("4-contrasena"); sh("input text malamala1"); tocar("Conectar")
foto("5-permiso-vpn")       # el permiso de VPN ya se dio al frenar una app
if "Connection request" in pantalla(): tocar("OK")
revisar(ver("Contraseña incorrecta", 25), "avisa que la contraseña está mal"); foto("6-contrasena-mal")
tocar("Casa Lalo"); time.sleep(1); sh("input text secreto123"); tocar("Conectar")
revisar(ver("Conectado a Casa Lalo", 25), "se conecta"); time.sleep(2); foto("7-conectado")
if RAPIDO:
    partes = re.search(r"\[partes ([\d ]+)\]", os.environ.get("MENSAJE", ""))
    if partes:
        for k in partes[1].split(): globals()[f"nuevas{k}"]()
    elif ULTIMO: nuevas20()
    elif NUEVO: nuevas20(); nuevas19(); nuevas18(); nuevas16(); nuevas17(); nuevas15(); nuevas14(); nuevas13(); cada_una("con adaptador")
    else: ancho(); nuevas16(); nuevas15(); nuevas14(); nuevas13(); nuevas12(); nuevas11(); nuevas10(); nuevas9(); solo_adaptador(); nuevas17(); nuevas18(); nuevas19(); nuevas20(); cada_una("con adaptador"); copia_completa()
    sim.kill(); time.sleep(8)
    log = sh("logcat -d")
    revisar(not cierres(), "sin cierres inesperados")
    di("TODO BIEN" if not fallas else f"{len(fallas)} FALLAS"); sys.exit(bool(fallas))
en3d("61-3d-adaptador")
r = sh("ping -c 5 -i 0.3 192.168.50.1"); di(r.strip()); revisar(" 0% packet loss" in r, "el teléfono hace ping por el adaptador")
r = sh("ping -c 5 -i 0.3 8.8.8.8"); revisar(" 0% packet loss" in r, "y también hacia internet"); nuevas(); nuevas8(); nuevas9(); nuevas16(); nuevas15(); nuevas14(); nuevas13(); nuevas12(); nuevas11(); nuevas10(); nuevas17(); nuevas18(); solo_adaptador()
r = sh("dumpsys connectivity"); m = re.search(r"NetworkAgentInfo[^\n]*VPN[^\n]*", r); di(m.group(0)[:300] if m else "sin VPN en dumpsys")
sh("input swipe 540 1700 540 900 300"); time.sleep(1); foto("8-datos"); sh("input swipe 540 900 540 1900 300")
r = sh("ping -c 1 -W 1 pagead2.googlesyndication.com"); di(r.strip()[:120]); revisar("(0.0.0.0)" in r or "(127.0.0.1)" in r, "un sitio de anuncios no sale a internet")
herramienta("Bloqueo de anuncios"); time.sleep(1); foto("70a-anuncios"); bajar(); revisar(ver("pagead2.googlesyndication.com", 12), "la página de anuncios dice qué bloqueó"); time.sleep(1); foto("70-anuncios"); tocar("pagead2.googlesyndication.com"); time.sleep(.8); foto("71-permitir"); tocar("Permitir"); time.sleep(.6); bajar(); foto("72-anuncios-abajo"); atras(); time.sleep(31)
r = sh("ping -c 1 -W 1 pagead2.googlesyndication.com"); revisar("0.0.0.0" not in r, "y al permitirlo ya no lo bloquea")
subprocess.Popen(["adb", "shell", "for i in 1 2 3 4 5 6; do nc -w 3 93.184.216.34 80 </dev/null; done"]); herramienta("Tráfico por app"); revisar(ver("Quién lo está usando", 8) and ver("WiFi Driver", 12), "el tráfico dice de quién es"); time.sleep(1); foto("73-trafico"); tocar("Cortar descargas pesadas"); time.sleep(.5); bajar(); tocar("Escoger otra app"); time.sleep(2.5); foto("74-escoger-app"); tocar("Chrome"); time.sleep(.8); tocar("Sin internet"); time.sleep(.8); foto("75-regla"); tocar("Listo"); revisar(ver("Sin internet", 5), "deja una app sin internet"); atras(); atras()
herramienta("Ping en vivo"); time.sleep(3); time.sleep(12); foto("30-ping"); revisar("Perdido" not in pantalla() or "0 de" in pantalla(), "el ping al router no pierde paquetes"); atras()
herramienta("Toda la información"); time.sleep(6); foto("31-info"); bajar(); foto("32-info2"); bajar(2); foto("33-info3"); bajar(3); revisar(ver("47 °C", 15), "lee la temperatura y los datos del chip"); foto("33b-info4"); atras()
herramienta("Equipos en tu red"); revisar(ver("192.168.50.77", 20), "encuentra los equipos de la red"); time.sleep(5); foto("34-equipos")
tocar("192.168.50.77"); revisar(ver("Dirección física", 12), "abre la ficha de un equipo"); bajar(); foto("34b-equipo"); bajar(2); revisar(tocar("Es mío"), "deja marcarlo como mío"); time.sleep(.5); foto("34c-mio"); atras(); atras()
herramienta("Despertar equipos"); revisar(ver("0a:0b:0c:0d:0e:77", 12), "el equipo marcado aparece para despertarlo"); foto("34d-despertar"); atras()
herramienta("Cortes de internet"); revisar(ver("Estado ahora", 12), "muestra el vigía de cortes"); foto("34e-cortes"); atras()
herramienta("Señal en vivo"); time.sleep(6); foto("35-senal"); atras(); herramienta("Datos usados"); time.sleep(1); foto("36-consumo"); atras()
tocar("Canales"); tocar("Buscar"); time.sleep(5); foto("37-canales"); bajar(); foto("38-canales2"); bajar(2); revisar(ver("INFINITUM2F4A", 15), "escucha a los vecinos"); tocar("IZZI-77D0"); time.sleep(1); foto("39-detalle"); atras()
copia(); copia_completa()
tocar("Ajustes"); sh("input swipe 540 700 540 2000 200"); sh("input swipe 540 700 540 2000 200"); time.sleep(.6)
r = sh("ping -c 3 -i 0.3 192.168.50.1"); revisar(" 0% packet loss" in r, "todo eso no cortó la conexión"); tocar("Conexión"); time.sleep(1.5); foto("48-portada")
sh("input keyevent HOME"); sh("cmd statusbar expand-notifications"); time.sleep(4); foto("9-notificacion"); sh("cmd statusbar collapse")
r = sh("ping -c 3 -i 0.4 192.168.50.1"); revisar(" 0% packet loss" in r, "sigue con la app en segundo plano")
sh(f"am start -n {APP}/.Principal"); tocar("Ver registro"); time.sleep(1); foto("10-registro"); sh("input keyevent BACK")
tocar("Desconectar"); revisar(ver("Adaptador listo", 15), "se desconecta"); revisar("tun" not in sh("ip addr show tun0 2>/dev/null"), "la VPN se cierra")
tocar("Apagar adaptador"); revisar(ver("Adaptador apagado", 15), "se apaga"); time.sleep(1); foto("11-apagado")
try: sim.wait(10)
except Exception: sim.kill()
revisar(sim.returncode == 0, "el simulador no tuvo quejas")
sim = simular(); sh(f"am start -n {APP}/.Principal --ei simulador 9999"); revisar(ver("Conectado a Casa Lalo", 40), "la segunda vez se conecta sola")
sh("ping -c 3 -i 0.3 -s 1200 192.168.50.1"); bajar(); revisar(ver("WiFi 6, 40 MHz, 286 Mbps", 10), "muestra la velocidad WiFi 6 del enlace"); foto("13-enlace"); subir()
herramienta("Afinar velocidad"); time.sleep(.6); foto("80-afinar"); tocar("Empezar"); time.sleep(3); foto("81-afinando"); fin = time.time() + 260; quedo = False
while time.time() < fin and not quedo:
    if sim.poll() is not None: sim = simular()
    quedo = "Quedó en" in pantalla() or "No se terminó" in pantalla()
time.sleep(1); foto("82-afinada"); revisar("Quedó en 20 MHz · WiFi 6 · potencia completa" in pantalla(), "el afinador prueba, compara y deja los mejores ajustes"); atras(); tocar("Conexión"); ver("Conectado a Casa Lalo", 20)
sh("ping -c 1 -W 1 10.99.0.4"); revisar(ver("Reiniciando el adaptador", 45), "nota que el chip se trabo y lo reinicia"); foto("14-reiniciando"); sh("input keyevent HOME")
try: sim.wait(15)
except Exception: sim.kill()
sim = simular(); fin = time.time() + 75; volvio = False
while time.time() < fin and not volvio: volvio = " 0% packet loss" in sh("ping -c 1 -W 1 192.168.50.1")
revisar(volvio, "vuelve a dar internet sola, sin abrir la app"); sh(f"am start -n {APP}/.Principal"); revisar(ver("Conectado a Casa Lalo", 10), "y al abrirla sigue conectada"); foto("15-recuperada")
tocar("Ajustes"); time.sleep(.6); subir(); tocar("40 MHz"); time.sleep(.5); subir(); revisar(ver("Reiniciar ahora", 5), "avisa que falta reiniciar"); foto("49-reiniciar"); tocar("Reiniciar ahora"); time.sleep(1.5)
try: sim.wait(15)
except Exception: sim.kill()
sim = simular(); tocar("Conexión"); revisar(ver("Conectado a Casa Lalo", 60), "se reinicia con los ajustes nuevos y se reconecta")
sim.kill(); revisar(ver("Conecta tu adaptador", 10) or ver("Revisar mi conexión", 3), "nota si lo desconectan de golpe"); time.sleep(4); sin_adaptador()
sh("wm size 2560x1600"); sh("wm density 240"); sim = simular(); sh(f"am start -n {APP}/.Principal --ei simulador 9999"); ver("Conectado a Casa Lalo", 40); time.sleep(2); foto("12-tablet"); tocar("Canales"); time.sleep(1.5); foto("50-tablet-canales"); tocar("Ajustes"); time.sleep(1); foto("51-tablet-ajustes"); buscar("tablero"); foto("51b-tablet-buscar"); tocar("Tablero"); time.sleep(5); foto("52-tablet-tablero"); atras(); directo("Reposo"); time.sleep(6); foto("53-tablet-reposo"); atras(); sh(f"am start -n {APP}/.Principal --es herramienta Radar --ei falso 1"); time.sleep(12); foto("54-tablet-radar"); atras(); sim.kill(); sh("wm size reset"); sh("wm density reset")
log = sh("logcat -d")
revisar(not cierres(), "sin cierres inesperados")
revisar(f"ANR in {APP}" not in log, "la app nunca se queda pasmada")
di("TODO BIEN" if not fallas else f"{len(fallas)} FALLAS"); diario.close(); sys.exit(bool(fallas))
