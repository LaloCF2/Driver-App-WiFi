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
sh("settings put system screen_off_timeout 1800000"); sh("cmd uimode night yes")
C = "app/src/main/cpp"; open("/tmp/t.c", "w").write('#include "rx_hdr_extract.h"\n#include <stdio.h>\nint main(void){printf("%zu %zu",sizeof(struct rx_vector_1),sizeof(((struct rx_vector_1*)0)->he));}')
subprocess.check_call(["gcc", f"-I{C}/shim", f"-I{C}/vendor", "/tmp/t.c", "-o", "/tmp/t"]); v = subprocess.check_output(["/tmp/t"]).decode().split()
def simular(): p = subprocess.Popen([sys.executable, "pruebas/chip_simulado.py", "tcp:9999", "app/src/main/assets/fw", f"{C}/vendor/lmac_msg.h", "u02", *v], stdout=open("capturas/simulador.txt", "a"), stderr=subprocess.STDOUT); time.sleep(1); return p

sh("logcat -c"); sh(f"am start -W -n {APP}/.MainActivity"); revisar(ver("Conecta tu adaptador"), "abre sin adaptador"); time.sleep(1); foto("1-sin-adaptador")
sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); time.sleep(.5); foto("2-cargando")
revisar(ver("Casa Lalo", 30), "carga el firmware y lista las redes"); time.sleep(1.2); foto("3-redes")
tocar("Casa Lalo"); time.sleep(1); foto("4-contrasena"); sh("input text malamala1"); tocar("Conectar")
revisar(ver("Connection request", 10), "Android pide el permiso de VPN"); foto("5-permiso-vpn"); tocar("OK")
revisar(ver("Contraseña incorrecta", 25), "avisa que la contraseña está mal"); foto("6-contrasena-mal")
tocar("Casa Lalo"); time.sleep(1); sh("input text secreto123"); tocar("Conectar")
revisar(ver("Conectado a Casa Lalo", 25), "se conecta"); time.sleep(2); foto("7-conectado")
r = sh("ping -c 5 -i 0.3 192.168.50.1"); di(r.strip()); revisar(" 0% packet loss" in r, "el teléfono hace ping por el adaptador")
r = sh("ping -c 5 -i 0.3 8.8.8.8"); revisar(" 0% packet loss" in r, "y también hacia internet")
r = sh("dumpsys connectivity"); m = re.search(r"NetworkAgentInfo[^\n]*VPN[^\n]*", r); di(m.group(0)[:300] if m else "sin VPN en dumpsys")
sh("input swipe 540 1700 540 900 300"); time.sleep(1); foto("8-datos"); sh("input swipe 540 900 540 1900 300")
sh("input keyevent HOME"); sh("cmd statusbar expand-notifications"); time.sleep(4); foto("9-notificacion"); sh("cmd statusbar collapse")
r = sh("ping -c 3 -i 0.4 192.168.50.1"); revisar(" 0% packet loss" in r, "sigue con la app en segundo plano")
sh(f"am start -n {APP}/.MainActivity"); tocar("Ver registro"); time.sleep(1); foto("10-registro"); sh("input keyevent BACK")
tocar("Desconectar"); revisar(ver("Adaptador listo", 15), "se desconecta"); revisar("tun" not in sh("ip addr show tun0 2>/dev/null"), "la VPN se cierra")
tocar("Apagar adaptador"); revisar(ver("Adaptador apagado", 15), "se apaga"); time.sleep(1); foto("11-apagado")
try: sim.wait(10)
except Exception: sim.kill()
revisar(sim.returncode == 0, "el simulador no tuvo quejas")
sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); revisar(ver("Conectado a Casa Lalo", 40), "la segunda vez se conecta sola")
sh("ping -c 3 -i 0.3 -s 1200 192.168.50.1"); revisar(ver("WiFi 6, 40 MHz, 286 Mbps", 10), "muestra la velocidad WiFi 6 del enlace"); foto("13-enlace")
sh("ping -c 1 -W 1 10.99.0.4"); revisar(ver("Reiniciando el adaptador", 45), "nota que el chip se trabo y lo reinicia"); foto("14-reiniciando"); sh("input keyevent HOME")
try: sim.wait(15)
except Exception: sim.kill()
sim = simular(); fin = time.time() + 75; volvio = False
while time.time() < fin and not volvio: volvio = " 0% packet loss" in sh("ping -c 1 -W 1 192.168.50.1")
revisar(volvio, "vuelve a dar internet sola, sin abrir la app"); sh(f"am start -n {APP}/.MainActivity"); revisar(ver("Conectado a Casa Lalo", 10), "y al abrirla sigue conectada"); foto("15-recuperada")
sim.kill(); revisar(ver("Conecta tu adaptador", 10), "nota si lo desconectan de golpe")
sh("wm size 2560x1600"); sh("wm density 240"); sim = simular(); sh(f"am start -n {APP}/.MainActivity --ei simulador 9999"); ver("Conectado a Casa Lalo", 40); time.sleep(2); foto("12-tablet"); sim.kill(); sh("wm size reset"); sh("wm density reset")
log = sh("logcat -d"); open("capturas/logcat.txt", "w").write("\n".join(l for l in log.splitlines() if "WifiDriver" in l or "AndroidRuntime" in l or "DEBUG" in l or APP in l)[-200000:])
revisar("FATAL EXCEPTION" not in log and "Fatal signal" not in log, "sin cierres inesperados")
di("TODO BIEN" if not fallas else f"{len(fallas)} FALLAS"); diario.close(); sys.exit(bool(fallas))
