#!/usr/bin/env python3
"""La app completa en un Android virtual, con el adaptador simulado por TCP."""
import os, re, subprocess, sys, time
APP = "com.lalocf.wifidriver"; os.makedirs("capturas", exist_ok=True); fallas = []; diario = open("capturas/diario.txt", "w")
def adb(*a, bin=False):
    r = subprocess.run(["adb", *a], capture_output=True); return r.stdout if bin else (r.stdout + r.stderr).decode(errors="replace")
def sh(c): return adb("shell", c)
def di(s): print(s, flush=True); diario.write(s + "\n"); diario.flush()
def foto(n): open(f"capturas/{n}.png", "wb").write(adb("exec-out", "screencap", "-p", bin=True))
def pantalla():
    sh("uiautomator dump /sdcard/v.xml"); return sh("cat /sdcard/v.xml")
def ver(texto, s=20):
    fin = time.time() + s
    while time.time() < fin:
        if texto in pantalla(): return True
        time.sleep(.4)
    return False
def tocar(texto, s=15):
    fin = time.time() + s
    while time.time() < fin:
        for n in re.findall(r"<node[^>]+>", pantalla()):
            if f'text="{texto}"' in n or f'content-desc="{texto}"' in n:
                a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups()); sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.6); return True
        time.sleep(.4)
    di(f"  no encontré «{texto}»"); return False
def revisar(ok, q):
    di(("BIEN  " if ok else "FALLA ") + q)
    if not ok: fallas.append(q); foto(f"falla{len(fallas)}")

di(adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-debug.apk").strip())
adb("reverse", "tcp:9999", "tcp:9999")
sh("settings put system screen_off_timeout 1800000"); sh("cmd uimode night yes"); sh("settings put global hide_error_dialogs 1")
C = "app/src/main/cpp"; open("/tmp/t.c", "w").write('#include "rx_hdr_extract.h"\n#include <stdio.h>\nint main(void){printf("%zu %zu",sizeof(struct rx_vector_1),sizeof(((struct rx_vector_1*)0)->he));}')
subprocess.check_call(["gcc", f"-I{C}/shim", f"-I{C}/vendor", "/tmp/t.c", "-o", "/tmp/t"]); v = subprocess.check_output(["/tmp/t"]).decode().split()
def bajar(n=1):
    for _ in range(n): sh("input swipe 540 1700 540 700 250"); time.sleep(.5)
def subir():
    for _ in range(2): sh("input swipe 540 700 540 2000 200"); time.sleep(.4)
def atras(): sh("input keyevent BACK"); time.sleep(.7)
def herramienta(t):
    """Busca la herramienta bajando poco a poco: la lista ya no cabe en una pantalla"""
    tocar("Herramientas"); time.sleep(.5); subir()
    for _ in range(6):
        for n in re.findall(r"<node[^>]+>", pantalla()):
            if f'text="{t}"' in n:
                a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
                if 250 < b and d < 2050: sh(f"input tap {(a + c) // 2} {(b + d) // 2}"); time.sleep(.7); return True
        sh("input swipe 540 1500 540 950 300"); time.sleep(.6)
    revisar(False, f"encuentra la herramienta {t}"); return False
def en3d(n):
    """Cambia al dibujo en volumen, lo gira con el dedo y regresa al plano"""
    tocar("Dibujo en 3D"); time.sleep(3.5); foto(n + "a"); sh("input swipe 300 560 620 600 350"); time.sleep(.25); foto(n + "b"); time.sleep(1); bien = re.search(r'content-desc="Dibujo en 3D"[^>]*selected="true"', pantalla()) is not None
    revisar(bien, "muestra el dibujo en 3D"); tocar("Dibujo plano"); time.sleep(1)
def clave(t):
    """Escribe, enciende el ojo y comprueba: un emulador cargado a veces revuelve las teclas"""
    tocar("Mostrar clave")
    for _ in range(5):
        for k in t: sh(f"input text {k}")
        time.sleep(.5); m = re.search(r'text="([^"]*)"[^>]*class="android.widget.EditText"', pantalla()); hay = m.group(1) if m else ""
        if hay == t: return
        di(f"  se escribió «{hay}» en vez de «{t}»"); sh("input keyevent MOVE_END"); [sh("input keyevent DEL") for _ in range(len(hay) + 2)]
def copia():
    tocar("Ajustes"); time.sleep(.8); foto("40-ajustes"); bajar(); foto("41-ajustes2"); bajar(2); foto("42-ajustes3")
    tocar("Redes guardadas"); time.sleep(.8); foto("43-contrasenas"); tocar("Hacer una copia"); time.sleep(1); clave("clave99"); foto("44-clave"); tocar("Hacer la copia"); ver("contrasenas.wifidriver", 40); time.sleep(1); foto("45-compartir")
    sh("mkdir -p /sdcard/Download"); open("/tmp/copia", "wb").write(adb("exec-out", "run-as", APP, "cat", "cache/contrasenas.wifidriver", bin=True)); adb("push", "/tmp/copia", "/sdcard/Download/contrasenas.wifidriver"); atras(); time.sleep(1)
    revisar(open("/tmp/copia", "rb").read(4) == b"WFD1" and b"secreto123" not in open("/tmp/copia", "rb").read(), "la copia sale cifrada")
    tocar("Olvidar"); time.sleep(1); revisar("Hacer una copia" not in pantalla(), "olvida la red"); tocar("Traer una copia"); time.sleep(3); tocar("Show roots"); time.sleep(1); tocar("Downloads"); time.sleep(2); foto("46-escoger"); tocar("contrasenas.wifidriver"); time.sleep(1.5); clave("clave99"); time.sleep(.5); tocar("Traer contraseñas"); time.sleep(.5); foto("46b-clave"); revisar(ver("Olvidar", 40), "la copia regresa las contraseñas"); foto("47-traida"); atras()
RAPIDO = os.environ.get("RAPIDO") == "true"      # "[rapido]" en el mensaje del commit: solo lo de la copia
def simular(): p = subprocess.Popen([sys.executable, "pruebas/chip_simulado.py", "tcp:9999", "app/src/main/assets/fw", f"{C}/vendor/lmac_msg.h", "u02", *v], stdout=open("capturas/simulador.txt", "a"), stderr=subprocess.STDOUT); time.sleep(1); return p

sh("logcat -c"); sh(f"am start -W -n {APP}/.MainActivity")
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
sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); time.sleep(.5); foto("2-cargando")
hay = ver("Casa Lalo", 40); revisar(hay, "carga el firmware y lista las redes")
if not hay: di("sin redes no tiene caso seguir"); diario.close(); sys.exit(1)
time.sleep(1.2); foto("3-redes")
tocar("Casa Lalo"); time.sleep(1); foto("4-contrasena"); sh("input text malamala1"); tocar("Conectar")
revisar(ver("Connection request", 10), "Android pide el permiso de VPN"); foto("5-permiso-vpn"); tocar("OK")
revisar(ver("Contraseña incorrecta", 25), "avisa que la contraseña está mal"); foto("6-contrasena-mal")
tocar("Casa Lalo"); time.sleep(1); sh("input text secreto123"); tocar("Conectar")
revisar(ver("Conectado a Casa Lalo", 25), "se conecta"); time.sleep(2); foto("7-conectado")
if RAPIDO:
    copia(); di("\n".join(l for l in sh("logcat -d").splitlines() if "copia" in l and "WifiDriver" in l)); di("TODO BIEN" if not fallas else "FALLAS"); sys.exit(bool(fallas))
en3d("61-3d-adaptador")
r = sh("ping -c 5 -i 0.3 192.168.50.1"); di(r.strip()); revisar(" 0% packet loss" in r, "el teléfono hace ping por el adaptador")
r = sh("ping -c 5 -i 0.3 8.8.8.8"); revisar(" 0% packet loss" in r, "y también hacia internet")
r = sh("dumpsys connectivity"); m = re.search(r"NetworkAgentInfo[^\n]*VPN[^\n]*", r); di(m.group(0)[:300] if m else "sin VPN en dumpsys")
sh("input swipe 540 1700 540 900 300"); time.sleep(1); foto("8-datos"); sh("input swipe 540 900 540 1900 300")
r = sh("ping -c 1 -W 1 pagead2.googlesyndication.com"); di(r.strip()[:120]); revisar("(0.0.0.0)" in r or "(127.0.0.1)" in r, "un sitio de anuncios no sale a internet")
herramienta("Bloqueo de anuncios"); revisar(ver("pagead2.googlesyndication.com", 12), "la página de anuncios dice qué bloqueó"); time.sleep(1); foto("70-anuncios"); tocar("pagead2.googlesyndication.com"); time.sleep(.8); foto("71-permitir"); tocar("Permitir"); time.sleep(.6); bajar(); foto("72-anuncios-abajo"); atras(); time.sleep(31)
r = sh("ping -c 1 -W 1 pagead2.googlesyndication.com"); revisar("0.0.0.0" not in r, "y al permitirlo ya no lo bloquea")
subprocess.Popen(["adb", "shell", "for i in 1 2 3 4 5 6; do nc -w 3 93.184.216.34 80 </dev/null; done"]); herramienta("Tráfico por app"); revisar(ver("Sistema de Android", 15), "el tráfico dice de quién es"); time.sleep(1); foto("73-trafico"); tocar("Cortar descargas pesadas"); time.sleep(.5); bajar(); tocar("Escoger otra app"); time.sleep(2.5); foto("74-escoger-app"); tocar("Chrome"); time.sleep(.8); tocar("Sin internet"); time.sleep(.8); foto("75-regla"); tocar("Listo"); revisar(ver("Sin internet", 5), "deja una app sin internet"); atras(); atras()
herramienta("Ping en vivo"); time.sleep(3); time.sleep(12); foto("30-ping"); revisar("Perdido" not in pantalla() or "0 de" in pantalla(), "el ping al router no pierde paquetes"); atras()
herramienta("Toda la información"); time.sleep(6); foto("31-info"); bajar(); foto("32-info2"); bajar(2); foto("33-info3"); bajar(3); revisar(ver("47 °C", 15), "lee la temperatura y los datos del chip"); foto("33b-info4"); atras()
herramienta("Equipos en tu red"); revisar(ver("192.168.50.77", 20), "encuentra los equipos de la red"); time.sleep(5); foto("34-equipos")
tocar("192.168.50.77"); revisar(ver("Dirección física", 12), "abre la ficha de un equipo"); bajar(); foto("34b-equipo"); bajar(2); revisar(tocar("Es mío"), "deja marcarlo como mío"); time.sleep(.5); foto("34c-mio"); atras(); atras()
herramienta("Despertar equipos"); revisar(ver("0a:0b:0c:0d:0e:77", 12), "el equipo marcado aparece para despertarlo"); foto("34d-despertar"); atras()
herramienta("Cortes de internet"); revisar(ver("Estado ahora", 12), "muestra el vigía de cortes"); foto("34e-cortes"); atras()
herramienta("Señal en vivo"); time.sleep(6); foto("35-senal"); atras(); herramienta("Datos usados"); time.sleep(1); foto("36-consumo"); atras()
tocar("Canales"); tocar("Buscar"); time.sleep(5); foto("37-canales"); bajar(); foto("38-canales2"); bajar(2); revisar(ver("INFINITUM2F4A", 15), "escucha a los vecinos"); tocar("IZZI-77D0"); time.sleep(1); foto("39-detalle"); atras()
copia()
tocar("Ajustes"); sh("input swipe 540 700 540 2000 200"); sh("input swipe 540 700 540 2000 200"); time.sleep(.6)
r = sh("ping -c 3 -i 0.3 192.168.50.1"); revisar(" 0% packet loss" in r, "todo eso no cortó la conexión"); tocar("Conexión"); time.sleep(1.5); foto("48-portada")
sh("input keyevent HOME"); sh("cmd statusbar expand-notifications"); time.sleep(4); foto("9-notificacion"); sh("cmd statusbar collapse")
r = sh("ping -c 3 -i 0.4 192.168.50.1"); revisar(" 0% packet loss" in r, "sigue con la app en segundo plano")
sh(f"am start -n {APP}/.MainActivity"); tocar("Ver registro"); time.sleep(1); foto("10-registro"); sh("input keyevent BACK")
tocar("Desconectar"); revisar(ver("Adaptador listo", 15), "se desconecta"); revisar("tun" not in sh("ip addr show tun0 2>/dev/null"), "la VPN se cierra")
tocar("Apagar adaptador"); revisar(ver("Adaptador apagado", 15), "se apaga"); time.sleep(1); foto("11-apagado")
try: sim.wait(10)
except Exception: sim.kill()
revisar(sim.returncode == 0, "el simulador no tuvo quejas")
sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); revisar(ver("Conectado a Casa Lalo", 40), "la segunda vez se conecta sola")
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
revisar(volvio, "vuelve a dar internet sola, sin abrir la app"); sh(f"am start -n {APP}/.MainActivity"); revisar(ver("Conectado a Casa Lalo", 10), "y al abrirla sigue conectada"); foto("15-recuperada")
tocar("Ajustes"); time.sleep(.6); subir(); tocar("40 MHz"); time.sleep(.5); subir(); revisar(ver("Reiniciar ahora", 5), "avisa que falta reiniciar"); foto("49-reiniciar"); tocar("Reiniciar ahora"); time.sleep(1.5)
try: sim.wait(15)
except Exception: sim.kill()
sim = simular(); tocar("Conexión"); revisar(ver("Conectado a Casa Lalo", 60), "se reinicia con los ajustes nuevos y se reconecta")
sim.kill(); revisar(ver("Conecta tu adaptador", 10) or ver("Revisar mi conexión", 3), "nota si lo desconectan de golpe")
sh("wm size 2560x1600"); sh("wm density 240"); sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); ver("Conectado a Casa Lalo", 40); time.sleep(2); foto("12-tablet"); tocar("Canales"); time.sleep(1.5); foto("50-tablet-canales"); tocar("Ajustes"); time.sleep(1); foto("51-tablet-ajustes"); sim.kill(); sh("wm size reset"); sh("wm density reset")
log = sh("logcat -d"); open("capturas/logcat.txt", "w").write("\n".join(l for l in log.splitlines() if "NodeInfoDumper" not in l and ("WifiDriver" in l or "AndroidRuntime" in l or "DEBUG" in l or APP in l))[-200000:])
revisar("FATAL EXCEPTION" not in log and "Fatal signal" not in log, "sin cierres inesperados")
revisar(f"ANR in {APP}" not in log, "la app nunca se queda pasmada")
di("TODO BIEN" if not fallas else f"{len(fallas)} FALLAS"); diario.close(); sys.exit(bool(fallas))
