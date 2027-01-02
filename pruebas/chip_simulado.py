#!/usr/bin/env python3
"""Adaptador AIC8800DC de mentira para probar el driver sin aparato.

Contesta el protocolo USB del chip, comprueba que el firmware llegue completo a
su direccion y hace de punto de acceso WPA2 (saludo, DHCP, ARP y ping). El
cifrado del saludo usa la libreria `cryptography`, no el codigo del driver.
"""
import hashlib, hmac, os, random, re, socket, struct, sys, threading, time
from cryptography.hazmat.primitives.keywrap import aes_key_wrap

sock_path, fw_dir, header, chip = sys.argv[1:5]
MUTE = chip == "mudo"
SUB = {"u01": 0, "u02": 1, "h": 2}.get(chip, 1)

# Los numeros de mensaje se leen del .h original
ids = {}; task = -1; tasks = {}
src = re.sub(r"/\*.*?\*/|//[^\n]*", "", open(header).read(), flags=re.S)
first = re.search(r"enum\s*\{[^}]*TASK_NONE[^}]*\}", src).group(0); n = -1
for name in re.findall(r"^\s*(TASK_\w+)\s*(?:=[^,\n]*)?,?", first, flags=re.M):
    tasks[name] = n; n += 1
for body in re.findall(r"enum\s*\w*\s*\{(.*?)\}\s*;", src, flags=re.S):
    m = re.search(r"LMAC_FIRST_MSG\((TASK_\w+)\)", body)
    if not m: continue
    body = re.sub(r"#\w+[^\n]*", "", body); k = tasks[m.group(1)] << 10
    for item in body.split(","):
        nm = item.strip().split("=")[0].strip()
        if nm: ids[nm] = k; k += 1
name_of = {v: k for k, v in ids.items()}

MAC = FABRICA = bytes.fromhex("021122334455"); GWMAC = bytes.fromhex("0a0b0c0d0e0f"); PEER = bytes.fromhex("0a0b0c0d0e77")
AP = {b"Casa Lalo": (bytes.fromhex("aabbcc000001"), 2437, "secreto123"), b"Cafe Abierto": (bytes.fromhex("aabbcc000002"), 2462, None),
      b"Solo WPA3": (bytes.fromhex("aabbcc000003"), 2412, "secreto de lalo"), b"Solo H2E": (bytes.fromhex("aabbcc000004"), 2412, "12345678"), b"Escondida": (bytes.fromhex("aabbcc000005"), 2462, "noestoyaqui")}
SAE = (b"Solo WPA3", b"Solo H2E")
VECINOS = [(b"INFINITUM2F4A", 1, -58, 0, 90), (b"Totalplay-9C11", 1, -71, 0, 140), (b"IZZI-77D0", 6, -66, 1, 200), (b"Familia Ruiz", 11, -79, 3, 30), (b"MEGACABLE-3B", 6, -83, 0, 60)]
T0 = time.time()        # el router simulado lleva 7 h 12 min encendido
FUNCIONES = sum(1 << i for i in (0, 1, 2, 3, 4, 6, 7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 20, 21, 25, 26, 27, 30))
viejo = lambda: os.path.exists("/tmp/firmware_viejo")       # como el adaptador real de Lalo: contesta la temperatura vacia y el enlace corto
CASA = {"temp": 47, "ancho": 5}        # lo que se puede cambiar con un ping a 10.99.x.x
GW = bytes([192, 168, 50, 1]); LEASE = bytes([192, 168, 50, 23])
errors = []
def need(c, w):
    if not c: errors.append(w); print("SIM FALLA:", w, flush=True)

if sock_path.startswith("tcp:"):
    srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); srv.bind(("127.0.0.1", int(sock_path[4:])))
else:
    srv = socket.socket(socket.AF_UNIX)
    if os.path.exists(sock_path): os.unlink(sock_path)
    srv.bind(sock_path)
srv.listen(1); print("listo", flush=True); con, _ = srv.accept()
lock = threading.Lock()
def rd(k):
    b = b""
    while len(b) < k:
        r = con.recv(k - len(b))
        if not r: raise EOFError
        b += r
    return b
pend = b""; rnd_usb = random.Random(3)
def usb_in(b):
    """Como el chip: lo que pasa de 2048 sale en pedazos, y a veces dos paquetes viajan pegados"""
    global pend
    if state.get("dead"): return
    with lock:
        if not pend and state.get("pega") and len(b) < 1400 and not b[2] & 0x10 and rnd_usb.random() < .2: pend = b; return
        b = pend + b; pend = b""
        for i in range(0, len(b), 2048): c = b[i:i + 2048]; con.sendall(struct.pack("<HH", len(c), 0) + c)
def e2a(name, p=b""):
    m = struct.pack("<HHHHI", ids[name], 0, 0, len(p), 0) + p
    usb_in(struct.pack("<HBB", len(m), 0x11, 0) + m)

mem = {0x40200024: 0x119, 0x40500000: (0xC7 if SUB == 2 else 0x07) << 16 | 1 << 25, 0x20: SUB, 0x40500148: 0, 0x40500010: 0, 0x1220f0: 0, 0x150000: 0x1234,
       0x10164: 0x111000, 0x10168: 0x112000, 0x1016c: 0x113000, 0x10170: 0x114000, 0x10174: 0x115000, 0x10178: 0x116000}
blob = {}; started = []; log = []; tk = None; gtk = None; state = {}; seq = [0] * 8; red = None; CLIENTE = False

flock = threading.Lock()
def frame(*a, **k):
    with flock: _frame(*a, **k)
def _frame(da, sa, etype, payload, tid=0, qos=True, sn=None, reord=False, enc=None, amsdu=None, group=False):
    """Trama 802.11 como la entrega el chip: 60 bytes de cabecera, MAC, IV, LLC, datos y 8 de MIC"""
    if (os.path.exists("/tmp/sin_aire") or os.path.exists("/tmp/sin_nada")) and any(x[12:16] != b"\xc0\xa8\x32\x01" for x in ([y for e, y in amsdu if e == 0x800] if amsdu else [payload] if etype == 0x800 else [])): return        # el modem contesta, internet no
    enc = state.get("keys", False) if enc is None else enc
    if sn is None: seq[tid] = (seq[tid] + 1) & 0xfff; sn = seq[tid]
    h = bytes([0x88 if qos else 0x08, 0x02]) + b"\0\0" + da + state["bssid"] + sa + struct.pack("<H", sn << 4)
    if qos: h += bytes([tid | (0x80 if amsdu else 0), 0])
    if enc: h += b"\0" * 8
    if amsdu:
        b = b""
        for et, pl in amsdu:
            s = b"\xaa\xaa\x03\0\0\0" + struct.pack(">H", et) + pl; b += b"\0" * (-len(b) % 4) + da + sa + struct.pack(">H", len(s)) + s
        h += b
    else: h += b"\xaa\xaa\x03\0\0\0" + struct.pack(">H", etype) + payload
    if enc: h += os.urandom(8)
    head = bytearray(60); struct.pack_into("<HB", head, 0, len(h), 0)
    head[12] = 5 | (1 << 4 if CASA["ancho"] else 0); struct.pack_into("<I", head, 12 + V1 - 4, 11 | (1 << 7 if CASA["ancho"] else 0)); struct.pack_into("<b", head, HRSSI, -48 + (random.randint(-7, 7) if os.path.exists("/tmp/se_mueve") else random.choice((0, 0, 0, 1))))
    struct.pack_into("<I", head, HSTAT, (3 << 2) if enc else 0)
    struct.pack_into("<I", head, HFLAGS, (1 << 5 if reord else 0) | 1 << 6 | 0 << 8 | 5 << 16 | 0xff << 24)
    usb_in(bytes(head) + h)
# len+tsf(12) vector1(6 bytes fijos + 12 de la union) vector2(8) estado(4) canal(8) banderas(4) patron(4)
HRSSI, HSTAT, HFLAGS = 12 + 5, None, None
V1 = int(sys.argv[5]); HSTAT = 12 + V1 + 8; HFLAGS = HSTAT + 4 + 8; HRSSI = 12 + V1 - int(sys.argv[6]) - 1

def ip4(src, dst, proto, body):
    h = bytearray(struct.pack(">BBHHHBBH4s4s", 0x45, 0, 20 + len(body), 0, 0, 64, proto, 0, src, dst))
    s = sum(struct.unpack(">10H", h)); s = (s & 0xffff) + (s >> 16); s += s >> 16; struct.pack_into(">H", h, 10, ~s & 0xffff); return bytes(h) + body

# ---- WPA3 (SAE con P-256), escrito aparte del driver ----
Pp = 2**256 - 2**224 + 2**192 + 2**96 - 1; Rr = 0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551; Bb = 0x5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b
def suma_p(a, b):
    if a is None: return b
    if b is None: return a
    if a[0] == b[0] and (a[1] + b[1]) % Pp == 0: return None
    m = (3 * a[0] * a[0] - 3) * pow(2 * a[1], -1, Pp) if a == b else (b[1] - a[1]) * pow(b[0] - a[0], -1, Pp)
    x = (m * m - a[0] - b[0]) % Pp; return x, (m * (a[0] - x) - a[1]) % Pp
def por_p(k, a):
    r = None
    while k:
        if k & 1: r = suma_p(r, a)
        a = suma_p(a, a); k >>= 1
    return r
def h256(k, d): return hmac.new(k, d, hashlib.sha256).digest()
def kdf(k, label, d, n):
    o = b""; i = 1
    while len(o) < n: o += h256(k, struct.pack("<H", i) + label + d + struct.pack("<H", n * 8)); i += 1
    return o[:n]
def pwe(pw, a, b):
    for i in range(1, 41):
        s = h256(max(a, b) + min(a, b), pw.encode() + bytes([i])); x = int.from_bytes(kdf(s, b"SAE Hunting and Pecking", Pp.to_bytes(32, "big"), 32), "big")
        if x >= Pp: continue
        v = (x**3 - 3 * x + Bb) % Pp; y = pow(v, (Pp + 1) // 4, Pp)
        if y * y % Pp == v: return x, y if y & 1 == s[31] & 1 else Pp - y
def cmac(k, d):
    from cryptography.hazmat.primitives.cmac import CMAC; from cryptography.hazmat.primitives.ciphers.algorithms import AES
    c = CMAC(AES(k)); c.update(d); return c.finalize()
b32 = lambda v: v.to_bytes(32, "big")
def auth_tx(seq, st, body):
    """Trama de administracion: el chip la entrega tal cual"""
    h = b"\xb0\0\0\0" + MAC + state["bssid"] * 2 + b"\0\0" + struct.pack("<HHH", 3, seq, st) + body; head = bytearray(60)
    struct.pack_into("<HB", head, 0, len(h), 0); struct.pack_into("<b", head, HRSSI, -48); struct.pack_into("<I", head, HFLAGS, 1 << 1 | 0xff << 24); usb_in(bytes(head) + h)
def on_auth(f):
    need(f[4:10] == state["bssid"] and f[10:16] == MAC and f[24:26] == b"\3\0", "cabecera de la trama SAE"); seq, st = struct.unpack("<HH", f[26:30]); d = f[30:]; S = state["sae"]
    if seq == 1:
        if not S.get("ficha"): S["ficha"] = os.urandom(32); auth_tx(1, 76, b"\x13\0" + S["ficha"]); return     # router ocupado: primero pide su ficha
        need(d[:34] == b"\x13\0" + S["ficha"] and len(d) == 130, "repite el compromiso con la ficha"); d = d[34:]; sc = int.from_bytes(d[:32], "big"); el = (int.from_bytes(d[32:64], "big"), int.from_bytes(d[64:96], "big"))
        P = pwe(state["pass"], MAC, state["bssid"]); r, m = (int.from_bytes(os.urandom(32), "big") % (Rr - 2) + 1 for _ in "12"); my = (r + m) % Rr; e = por_p(m, P); e = (e[0], Pp - e[1]); mine = b32(my) + b32(e[0]) + b32(e[1])
        K = por_p(r, suma_p(por_p(sc, P), el)); ks = h256(bytes(32), b32(K[0])); k = kdf(ks, b"SAE KCK and PMK", b32((sc + my) % Rr), 64); S.update(kck=k[:32], pmk=k[32:], mine=mine, peer=d); auth_tx(1, 0, b"\x13\0" + mine)
    elif seq == 2:
        if d[2:34] != h256(S["kck"], d[:2] + S["peer"] + S["mine"]): S["mal"] = True; return             # callado, como hacen muchos
        auth_tx(2, 0, b"\1\0" + h256(S["kck"], b"\1\0" + S["mine"] + S["peer"])); S["ok"] = True

# ---- IPv6 del router ----
RLL = bytes.fromhex("fe80000000000000") + bytes(7) + b"\1"; PREF = bytes.fromhex("20010db800500000")
def icmp6(src, dst, body, hop=255):
    b = bytearray(body); x = src + dst + struct.pack(">II", len(b), 58) + bytes(b); x += b"\0" * (len(x) & 1); s = sum(struct.unpack(f">{len(x) // 2}H", x))
    while s >> 16: s = (s & 0xffff) + (s >> 16)
    struct.pack_into(">H", b, 2, ~s & 0xffff); return struct.pack(">IHBB", 0x60000000, len(b), 58, hop) + src + dst + bytes(b)
def on_ip6(p, da):
    src, dst = p[8:24], p[24:40]
    if p[6] == 0: need(p[48] == 143 and da[:2] == b"\x33\x33", "aviso MLD"); return
    if p[6] != 58 and NET: return             # el router lo reparte, pero no lleva a ningun lado
    need(p[6] == 58, "solo ICMPv6 en la prueba"); t = p[40]
    x = p[8:40] + struct.pack(">II", len(p) - 40, 58) + p[40:]; x += b"\0" * (len(x) & 1); s = sum(struct.unpack(f">{len(x) // 2}H", x))
    while s >> 16: s = (s & 0xffff) + (s >> 16)
    if t in (133, 135, 136): need(s == 0xffff, "suma ICMPv6")
    if t == 133:
        state["rs"] = state.get("rs", 0) + 1
        if state["rs"] == 1: return            # el primero se pierde
        o = b"\1\1" + GWMAC + b"\5\1\0\0" + struct.pack(">I", 1480) + b"\3\4\x40\xc0" + struct.pack(">III", 7200, 3600, 0) + PREF + bytes(8) + b"\x19\3\0\0" + struct.pack(">I", 1200) + PREF + bytes(7) + b"\1"
        frame(b"\x33\x33\0\0\0\1", GWMAC, 0x86dd, icmp6(RLL, bytes.fromhex("ff02") + bytes(13) + b"\1", b"\x86\0\0\0" + b"\x40\0" + struct.pack(">HII", 1800, 0, 0) + o), qos=False)
    elif t == 135:
        tg = p[48:64]; m = GWMAC if tg == RLL else PEER if tg == PREF + bytes(7) + b"\x77" else None
        if m: frame(MAC, m, 0x86dd, icmp6(tg, src, b"\x88\0\0\0\x60\0\0\0" + tg + b"\2\1" + m))
    elif t == 128:
        near = dst == PREF + bytes(7) + b"\x77"; need(da == (PEER if near else GWMAC), "MAC de IPv6"); frame(MAC, da, 0x86dd, icmp6(dst, src, b"\x81" + p[41:], 64))

# ---- autenticador WPA2 y WPA3 ----
def firma(b): return cmac(state["ptk"][:16], bytes(b)) if state.get("sae") else hmac.new(state["ptk"][:16], bytes(b), hashlib.sha1).digest()[:16]
def prf(k, label, d, n):
    o = b""; i = 0
    while len(o) < n: o += hmac.new(k, label + b"\0" + d + bytes([i]), hashlib.sha1).digest(); i += 1
    return o[:n]
def eapol(info, nonce=bytes(32), data=b"", mic=False):
    state["rc"] += 1
    b = bytearray(struct.pack(">BBHBHHQ", 2, 3, 95 + len(data), 2, info, 16, state["rc"]) + nonce + bytes(16 + 8 + 8) + bytes(16) + struct.pack(">H", len(data)) + data)
    if state.get("sae"): struct.pack_into(">H", b, 5, info & ~7)
    if mic: b[81:97] = firma(b)
    frame(MAC, state["bssid"], 0x888e, bytes(b), qos=False)
def gtk_kde(idx):
    d = state["rsn"] + bytes([0xdd, 22, 0, 0x0f, 0xac, 1, idx, 0]) + gtk[idx]; d += bytes([0xdd, 28, 0, 0x0f, 0xac, 9, 4, 0]) + bytes(6) + state["igtk"] if state.get("sae") else b""; d += b"\xdd" if len(d) % 8 else b""; d += b"\0" * (-len(d) % 8); return aes_key_wrap(state["ptk"][16:32], d)
def on_eapol(b):
    info = struct.unpack(">H", b[5:7])[0]; mic = b[81:97]; z = bytearray(b); z[81:97] = bytes(16)
    need(struct.unpack(">Q", b[9:17])[0] == state["rc"], "contador de repeticion")
    if state["step"] == 1:
        sn = b[17:49]; dl = struct.unpack(">H", b[97:99])[0]; need(b[99:99 + dl] == state["assoc_ie"], "el RSN del mensaje 2 es el de la asociacion")
        a, s = state["bssid"], MAC; mezcla = min(a, s) + max(a, s) + min(state["an"], sn) + max(state["an"], sn)
        if state.get("sae"): need(info & 7 == 0, "version de la llave en WPA3"); state["ptk"] = kdf(state["sae"]["pmk"], b"Pairwise key expansion", mezcla, 48)
        else: state["ptk"] = prf(hashlib.pbkdf2_hmac("sha1", state["pass"].encode(), state["ssid"], 4096, 32), b"Pairwise key expansion", mezcla, 48)
        if firma(z) != mic:
            state["badmic"] = state.get("badmic", 0) + 1
            if state["badmic"] < 3: threading.Timer(.1, lambda: eapol(0x008a, state["an"])).start()
            else: disc(15)
            return
        state["step"] = 3; eapol(0x13ca, state["an"], gtk_kde(1), True)
        eapol_dup = 0
    elif state["step"] == 3:
        need(firma(z) == mic, "firma del mensaje 4"); need(info & 0x0308 == 0x0308, "banderas del mensaje 4"); state["step"] = 4
    elif state["step"] == 5:
        need(hmac.new(state["ptk"][:16], bytes(z), hashlib.sha1).digest()[:16] == mic, "respuesta al cambio de llave"); state["step"] = 6
def disc(reason):
    state["on"] = state["keys"] = False; e2a("SM_DISCONNECT_IND", struct.pack("<HBBBx", reason, 0, 0, 0))

def udp(sp, dp, b): return struct.pack(">HHHH", sp, dp, 8 + len(b), 0) + b
NET = None
if sock_path.startswith("tcp:"):
    import salida; NET = salida.Salida(lambda src, dst, proto, b: None if state.get("dead") or not state.get("open") else frame(MAC, GWMAC, 0x800, ip4(src, dst, proto, b)))
def on_ip(p):
    global LEASE
    s = sum(struct.unpack(">10H", p[:20])); s = (s & 0xffff) + (s >> 16); s += s >> 16
    tot = struct.unpack(">H", p[2:4])[0]; src, dst, body = p[12:16], p[16:20], p[20:tot]
    if p[9] == 17 and body[:4] == b"\0\x44\0\x43":
        need(s & 0xffff == 0xffff, "suma de la cabecera IP del DHCP"); d = body[8:]; o = d[240:]; t = {}; i = 0
        while i < len(o) and o[i] != 255:
            if o[i] == 0: i += 1; continue
            t[o[i]] = o[i + 2:i + 2 + o[i + 1]]; i += 2 + o[i + 1]
        state["dhcp_n"] = state.get("dhcp_n", 0) + 1
        if t[53] == b"\1": LEASE = bytes([192, 168, 50, 23 if t[61][0] == 1 else 100 + sum(t[61][1:]) % 100]); print("direccion", LEASE[3], "para", t.get(12, b"sin nombre").decode(), flush=True)
        if state["dhcp_n"] == 1: return          # el primero se pierde a proposito
        if t[53] == b"\3": need(t.get(50) == LEASE and t.get(54) == GW, "DHCP REQUEST pide lo ofrecido")
        r = bytearray(d[:240]); r[0] = 2; r[16:20] = LEASE
        r = bytes(r) + bytes([53, 1, 2 if t[53] == b"\1" else 5, 1, 4, 255, 255, 255, 0, 3, 4]) + GW + bytes([6, 8]) + GW + bytes([1, 1, 1, 1, 51, 4, 0, 1, 0x51, 0x80, 54, 4]) + GW + b"\xff"
        frame(MAC, GWMAC, 0x800, ip4(GW, LEASE, 17, udp(67, 68, r))); return
    if not NET and p[9] == 17 and body[2:4] == b"\0\x35":      # DNS del router, para los aparatos que salen por el adaptador
        need(src == LEASE and dst == GW, "la pregunta sale con la direccion del adaptador"); x = src + dst + struct.pack(">HH", 17, len(body)) + body; x += b"\0" * (len(x) & 1); s = sum(struct.unpack(f">{len(x) // 2}H", x))
        while s >> 16: s = (s & 0xffff) + (s >> 16)
        need(s == 0xffff or body[6:8] == b"\0\0", "suma UDP despues de cambiarle la direccion"); sp = struct.unpack(">H", body[:2])[0]; need(sp >= 61010, "puerto prestado"); state["nat"] = state.get("nat", 0) + 1
        frame(MAC, GWMAC, 0x800, ip4(dst, src, 17, udp(53, sp, body[8:10] + b"\x81\x80" + body[12:]))); return
    if os.path.exists("/tmp/sin_nada") and dst != GW: return        # ni sale ni entra
    if NET and p[9] in (6, 17): NET.entra(src, dst, p[9], body); return
    if p[9] == 1:
        if dst[:3] == bytes([10, 99, 1]): CASA["temp"] = dst[3]; print("temperatura", dst[3], flush=True)       # 10.99.1.N: el chip dice N grados
        if dst == bytes([10, 99, 0, 6]): CASA["ancho"] = 0; print("el router se baja a 20 MHz", flush=True)
        if dst == bytes([10, 99, 0, 7]): CASA["ancho"] = 5; print("el router ofrece 40 MHz", flush=True)
        if dst == bytes([10, 99, 0, 8]): CASA["gemela"] = True; print("aparece una red gemela sin contraseña", flush=True)
        if dst == bytes([10, 99, 0, 9]): NET.portal = True; print("la red pide entrar en una pagina", flush=True)
        if dst == bytes([10, 99, 0, 10]): NET.portal = False
        if dst == bytes([10, 99, 0, 1]): threading.Thread(target=flood).start(); return
        if dst == bytes([10, 99, 0, 2]): gtk[2] = os.urandom(16); state["step"] = 5; eapol(0x1382, bytes(32), gtk_kde(2), True); return
        if dst == bytes([10, 99, 0, 3]): disc(4); return
        if dst == bytes([10, 99, 0, 4]): state["dead"] = True; print("el chip se traba", flush=True); return
        if dst == bytes([10, 99, 0, 5]): state["callado"] = True; return
        r = bytearray(b"\0" + body[1:]); r[2:4] = b"\0\0"; r += bytes(len(r) % 2)     # la suma cambia porque cambia el tipo
        s = sum(struct.unpack(f">{len(r) // 2}H", r)); s = (s & 0xffff) + (s >> 16); s += s >> 16; struct.pack_into(">H", r, 2, ~s & 0xffff)
        frame(MAC, GWMAC, 0x800, ip4(dst, src, 1, bytes(r)[:len(body)]))
def flood():
    """3000 paquetes: revueltos dentro de la ventana, unos en A-MSDU y con el contador dando la vuelta"""
    rnd = random.Random(7); pk = [ip4(GW, LEASE, 253, struct.pack("<I", i) + bytes(i % 1400)) for i in range(3000)]; units = []; i = 0
    while i < 3000:
        if i % 7 == 0 and i + 3 <= 3000 and sum(len(x) for x in pk[i:i + 3]) < 3800: units.append(pk[i:i + 3]); i += 3
        else: units.append([pk[i]]); i += 1
    sn0 = 3900; order = [(sn0 + k) & 0xfff for k in range(len(units))]; idx = list(range(len(units)))
    for a in range(1, len(idx) - 20, 20):
        w = idx[a:a + 20]; rnd.shuffle(w); idx[a:a + 20] = w
    state["pega"] = True
    for k in idx:
        u = units[k]
        if len(u) == 1: frame(MAC, GWMAC, 0x800, u[0], tid=3, sn=order[k], reord=True)
        else: frame(MAC, GWMAC, 0, b"", tid=3, sn=order[k], reord=True, amsdu=[(0x800, x) for x in u])
    state["pega"] = False; usb_in(b"")
# ---- modo repetidor: el adaptador es el punto de acceso ----
def aire(f, sta, cif, senal):
    head = bytearray(60); struct.pack_into("<HB", head, 0, len(f), 0); head[12] = 2; struct.pack_into("<b", head, HRSSI, senal); struct.pack_into("<I", head, HSTAT, (3 << 2) if cif else 0)
    struct.pack_into("<I", head, HFLAGS, (1 << 6 if f[0] & 0x0c else 1 << 1) | 0 << 8 | sta << 16 | 0xff << 24); usb_in(bytes(head) + f)
def on_data_ap(b):
    if not red: return
    need(b[0] | b[1] << 8 == len(b), "cabecera USB de datos"); d = b[4:32]; plen = struct.unpack("<H", d[:2])[0]; pl = b[32:32 + plen]; vif, sta, fl = d[24], d[25], struct.unpack("<H", d[26:28])[0]; need(vif == red["vif"] and len(pl) == plen, "descriptor del repetidor"); MAC = red["mac"]
    if fl & 8:
        need(sta == 0xff and pl[10:16] == MAC == pl[16:22], "trama de administracion")
        for c in red["cli"]:
            if pl[4:10] in (c.mac, b"\xff" * 6): c.oye_mgmt(pl)
        return
    da, sa = d[8:14], d[14:20]; et = struct.unpack(">H", d[20:22])[0]
    if sta == 9:
        need(da[0] & 1, "a todos con direccion de grupo")
        for c in red["cli"]:
            if c.tk_ok and c.mac != sa: c.oye(da, sa, et, pl)
        return
    c = next((c for c in red["cli"] if c.sta == sta), None); need(c and da == c.mac, "destino del aparato")
    if c and c.dormido: need(red["cuota"].get(sta, 0) > 0, "no le manda nada a quien duerme"); red["cuota"][sta] = red["cuota"].get(sta, 0) - 1; c.mas = bool(fl & 4)
    if c: need(et == 0x888e or red["abiertos"].get(sta), "nada antes de abrir el puerto"); c.oye(da, sa, et, pl)
def visitas():
    import cliente; MAC = red["mac"]; m = {"mac": MAC, "ssid": red["ssid"], "abiertos": red["abiertos"]}
    def nuevo(i, clave, nombre, senal): c = cliente.Cliente(aire, need, m, bytes([0x5a, 0x11, 0x22, 0x33, 0x44, i]), clave, nombre, senal); c.dormido = c.mas = False; red["cli"].append(c); return c
    if red["ssid"] == b"Invitados": print("red de invitados, sin visitas", flush=True); return       # su clave se inventa cada vez
    time.sleep(.3); clave = open("/tmp/clave_rep").read().strip() if os.path.exists("/tmp/clave_rep") else "clave del repetidor"; x = nuevo(9, "no es la clave", "malo", -80); need(not x.entra() and x.fuera, "echa a quien no sabe la clave")
    a, b = nuevo(1, clave, "Tablet de Lalo", -45), nuevo(2, clave, "tele", -67)
    for c in (a, b): need(c.entra() and c.dhcp(), "entra " + c.nombre)
    need(a.ip != b.ip and a.ip[:3] == a.gw[:3], "direcciones distintas"); need(a.mac_de(a.gw) == MAC and a.ping(a.gw, MAC), "ping al repetidor"); need(a.mac_de(b.ip) == b.mac and a.ping(b.ip, b.mac), "los aparatos se ven entre ellos")
    # se duerme: lo suyo se guarda hasta que lo pide
    b.dormido = True; e2a("MM_PS_CHANGE_IND", bytes([b.sta, 1])); time.sleep(.1); n = b.echo
    for _ in range(3): a.ping(b.ip, b.mac) if False else a.dato(b.mac, 0x800, cliente.ip4(a.ip, b.ip, 17, b"\0\1\0\1\0\x0c\0\0hola"))
    time.sleep(.5); need(red["tim"].get(b.sta) == 1, "avisa que tiene algo guardado"); red["cuota"][b.sta] = 1; e2a("MM_TRAFFIC_REQ_IND", bytes([b.sta, 1, 0])); need(b.espera("udp", 2) is not None and b.mas, "entrega uno y dice que hay mas")
    red["cuota"][b.sta] = 9; e2a("MM_TRAFFIC_REQ_IND", bytes([b.sta, 0, 0])); need(b.espera("udp", 2) is not None and b.espera("udp", 2) is not None and not b.mas, "entrega lo demas"); time.sleep(.3); need(red["tim"].get(b.sta) == 0, "quita el aviso"); b.dormido = False; e2a("MM_PS_CHANGE_IND", bytes([b.sta, 0]))
    r = a.udp(a.gw, 53, b"\x12\x34\1\0\0\1\0\0\0\0\0\0\7example\3com\0\0\1\0\1"); need(r and r[:2] == b"\x12\x34", "el DNS contesta por el repetidor"); print("visita: DNS", bool(r), flush=True)
    if sock_path.startswith("tcp:"):
        ip = r[-4:] if r and r[7] else None
        if ip: h = a.http(ip, "example.com"); print("visita: pagina de", len(h), "bytes", h[:15], flush=True); need(b"Example Domain" in h, "una pagina completa por el repetidor")
    red["listo"] = True; print("visitas listas", flush=True)
    k = 0
    while red and not state.get("dead"):       # la tablet se acerca y se aleja, para el radar
        k += 1; a.senal = -45 - abs(k % 40 - 20); b.senal = -67; time.sleep(.5)
        for c in (a, b): c.dato(MAC, 0x800, cliente.ip4(c.ip, c.gw, 1, b"\0\0\0\0\0\0\0\0"))
        if red and red["junto"]: b.dato(MAC, 0x800, cliente.ip4(b.ip, bytes([8, 8, 8, 8]), 1, b"\x08\0\xf7\xff\0\0\0\0"))
def on_msg_ap(nm, p):
    """Ordenes del modo repetidor. True: ya se contesto"""
    global red
    global CLIENTE
    if nm == "MM_REMOVE_IF_REQ":
        if p[0] == 0: CLIENTE = False
        e2a("MM_REMOVE_IF_CFM"); return True
    if nm == "MM_ADD_IF_REQ" and p[0]:
        dos = p[0] == 2 and CLIENTE; suya = bytes([(MAC[0] | 2) ^ 4]) + MAC[1:] if dos else MAC
        if dos: need(state.get("open"), "la segunda interfaz se pide ya conectado")
        if dos and os.path.exists("/tmp/sin_junto"): e2a("MM_ADD_IF_CFM", b"\1\0"); return True
        need(p[2:8] == suya, "MAC de la interfaz"); e2a("MM_ADD_IF_CFM", b"\0\1")
        if p[0] == 2: red = {"vif": 1, "cli": [], "abiertos": {}, "tim": {}, "cuota": {}, "n": 0, "mac": suya, "junto": dos}
        return True
    if nm == "MM_ADD_IF_REQ": CLIENTE = True
    if not red: return False
    if red["junto"] and (nm in ("MM_GET_STA_INFO_REQ",) or (nm == "ME_SET_CONTROL_PORT_REQ" and p[0] == 5) or (nm == "MM_KEY_ADD_REQ" and p[42 - 1] == 0)): return False      # lo de la conexion con el router sigue igual
    MAC_ = red["mac"]
    if nm == "APM_SET_BEACON_IE_REQ":
        l = struct.unpack("<H", p[2:4])[0]; f = p[4:4 + l]; need(f[0] == 0x80 and f[10:16] == MAC_ and f[36] == 0, "anuncio"); red["ssid"] = f[38:38 + f[37]]; red["bcn"] = f; e2a("APM_SET_BEACON_IE_CFM")
    elif nm == "APM_START_REQ":
        need(p[0] == 4 and p[1:5] == b"\x82\x84\x8b\x96", "velocidades basicas"); f1 = struct.unpack("<I", p[20:24])[0]; need(f1 in range(2412, 2473, 5), "canal %d" % f1); need(not red["junto"] or f1 == state["freq"], "reparte en el mismo canal del router"); ln, tim, bi = struct.unpack("<HHH", p[36:42]); need(ln == len(red["bcn"]) and red["bcn"][tim] == 5 and bi == 100, "donde va el mapa de dormidos"); need(struct.unpack("<I", p[44:48])[0] == 9 and p[48:50] == b"\x88\x8e" and p[50:52] == b"\6\1", "banderas del repetidor")
        e2a("APM_START_CFM", bytes([0, 1, 0, 9])); print("repetidor:", red["ssid"], f1, "junto" if red["junto"] else "solo", flush=True); threading.Thread(target=visitas, daemon=True).start()
    elif nm == "APM_STOP_REQ": red = None; e2a("APM_STOP_CFM"); print("repetidor apagado", flush=True)
    elif nm == "ME_STA_ADD_REQ":
        c = next(c for c in reversed(red["cli"]) if c.mac == p[:6]); need(p[6] == 12, "velocidades del aparato"); c.sta = red["n"]; red["n"] += 1; e2a("ME_STA_ADD_CFM", bytes([c.sta, 0, 0, 0]))
    elif nm == "ME_STA_DEL_REQ": e2a("ME_STA_DEL_CFM")
    elif nm == "ME_TRAFFIC_IND_REQ": red["tim"][p[0]] = p[1]; e2a("ME_TRAFFIC_IND_CFM")
    elif nm == "MM_KEY_ADD_REQ":
        idx, sta, l = p[0], p[1], p[4]; key = p[8:8 + l]; ci, inst, spp, pw = p[40:44]; need(ci == 2 and l == 16 and inst == 1, "llave del repetidor")
        if pw: c = next(c for c in red["cli"] if c.sta == sta); need(key == c.ptk[32:48] and c.gtk == red["gtk"], "llave de pareja")
        else: need(sta == 0xff and idx == 1, "llave de grupo"); red["gtk"] = key
        e2a("MM_KEY_ADD_CFM", bytes([0, idx]))
    elif nm == "ME_SET_CONTROL_PORT_REQ": red["abiertos"][p[0]] = p[1]; e2a("ME_SET_CONTROL_PORT_CFM")
    else: return False
    return True

def on_data(b):
    global LEASE
    if red and (not red["junto"] or b[4 + 24] == red["vif"]): on_data_ap(b); return
    if state.get("dead") or state.get("callado"): return
    ln = b[0] | b[1] << 8; need(ln == len(b) and b[2] == 1, "cabecera USB de datos"); d = b[4:32]
    if d[26] & 8: need(state.get("sae") is not None and d[22] == 3 and d[25] == 0xff and struct.unpack("<H", d[:2])[0] == len(b) - 32, "descriptor de administracion"); on_auth(b[32:]); return
    plen, _, cfm = struct.unpack("<HHI", d[:8]); da, sa = d[8:14], d[14:20]; et = struct.unpack(">H", d[20:22])[0]; ac, tid, vif, sta = d[22:26]; pl = b[32:32 + plen]
    need(len(pl) == plen and sa == MAC and vif == 0 and sta == 5 and (ac, tid) in ((1, 0), (2, 5)), "descriptor de envio %r" % d.hex())
    if cfm: need(cfm >> 31 and len(b) % 4 == 0, "marca de confirmacion"); usb_in(struct.pack("<HBBII", 8, 0x12, 0, 1, cfm & 0x7fffffff))
    if et == 0x888e: on_eapol(pl); return
    need(state.get("open"), "no manda datos antes de abrir el puerto")
    if et == 0x806:
        op = pl[7]; tip = pl[24:28]
        if pl[14:18] != bytes(4) and pl[14:17] == GW[:3] and pl[14:18] != LEASE: LEASE = bytes(pl[14:18])      # llego con una direccion puesta a mano
        if op == 1 and tip in (GW, bytes([192, 168, 50, 77])):
            m = GWMAC if tip == GW else PEER; frame(MAC, m, 0x806, b"\0\1\x08\0\6\4\0\2" + m + tip + pl[8:14] + pl[14:18])
        return
    if et == 0x86dd: on_ip6(pl, da); return
    if et == 0x800:
        if pl[16:20] == bytes([192, 168, 50, 77]): need(da == PEER, "MAC del vecino")
        elif pl[9] == 1: need(da == GWMAC, "MAC del router")
        on_ip(pl)

def beacon(ssid):
    bssid, freq, pw = AP[ssid]; akm = 8 if ssid in SAE else 2; cap = 0x01 | (0x10 if pw else 0)
    rsn = b"" if not pw else bytes([48, 20, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, akm, 0xc0 if akm == 8 else 0, 0])
    f = b"\x80\0\0\0" + b"\xff" * 6 + bssid * 2 + b"\0\0" + struct.pack("<Q", int((time.time() - T0 + 25920) * 1e6)) + struct.pack("<HH", 100, cap) + bytes([0, len(ssid)]) + ssid + (bytes([1, 5, 0x82, 0x84, 0x8b, 0x96, 0xfb]) if ssid == b"Solo H2E" else bytes([1, 4, 0x82, 0x84, 0x8b, 0x96])) + rsn + (bytes([45, 26, 0x6f, 0x01]) + bytes(24) + bytes([127, 1, 1]) + bytes([255, 5, 35]) + bytes(4) + bytes([61, 22, 6, CASA["ancho"]]) + bytes(20) + bytes([11, 5, 3, 0, 77, 0, 0]) + bytes([221, 24, 0, 0x50, 0xf2, 2, 1, 1, 0, 0, 3, 0xa4, 0, 0, 0x27, 0xa4, 0, 0, 0x42, 0x43, 0x5e, 0, 0x62, 0x32, 0x2f, 0]) if ssid == b"Casa Lalo" else b"")
    return struct.pack("<HHHBBBb", len(f), 0x80, freq, 0, 0xff, 0, -40 - freq % 30) + b"\0\0" + f, rsn
def do_scan(busca=False):
    time.sleep(.2)
    for s in AP: b = beacon(s)[0]; e2a("SCANU_RESULT_IND", b if s != b"Escondida" else b.replace(b"\0\x09Escondida", b"\0\x09" + bytes(9)))      # la oculta se anuncia sin nombre
    if busca: e2a("SCANU_RESULT_IND", beacon(b"Escondida")[0])
    for k, (nombre, canal, senal, ancho, carga) in enumerate(VECINOS):
        ie = bytes([0, len(nombre)]) + nombre + bytes([45, 26, 0, 0, 0, 255, 255]) + bytes(21) + bytes([61, 22, canal, {0: 0, 1: 5, 3: 7}[ancho]]) + bytes(20) + bytes([11, 5, 4, 0, carga, 0, 0]) + beacon(b"Casa Lalo")[1]
        f = b"\x80\0\0\0" + b"\xff" * 6 + bytes([0x9c, 0x9d, 0x7e, 0, 0, k]) * 2 + b"\0\0" + bytes(8) + struct.pack("<HH", 100, 0x11) + ie
        e2a("SCANU_RESULT_IND", struct.pack("<HHHBBBb", len(f), 0x80, 2407 + 5 * canal, 0, 0xff, 0, senal) + b"\0\0" + f)
    if CASA.get("gemela"): f = b"\x80\0\0\0" + b"\xff" * 6 + bytes.fromhex("deadbe000001") * 2 + b"\0\0" + bytes(8) + struct.pack("<HH", 100, 1) + b"\0\x09Casa Lalo\1\4\x82\x84\x8b\x96"; e2a("SCANU_RESULT_IND", struct.pack("<HHHBBBb", len(f), 0x80, 2462, 0, 0xff, 0, -70) + b"\0\0" + f)
    e2a("SCANU_START_CFM", b"\0\0\3")
def do_assoc():
    time.sleep(.05); open_ = state["pass"] is None
    if not open_: eapol(0x008a, state["an"])       # llega antes que el aviso de conexion, como pasa a veces
    e2a("SM_CONNECT_IND", struct.pack("<H6sBBBBBBHH", 0, state["bssid"], 0, 0, 5, 0, 1, 0, 0, 0) + bytes(802) + struct.pack("<HBxHBxII4I", 1, 0, state["freq"], 0, state["freq"], 0, 0, 0, 0, 0))
def on_msg(b):
    global gtk, MAC
    ln = b[0] | (b[1] & 15) << 8; need(ln + 4 == len(b) and b[2] == 0x11, "cabecera USB de orden")
    mid, dest, srcid, pl = struct.unpack("<HHHH", b[8:16]); p = b[16:]; need(len(p) == pl, "largo de la orden"); need(dest == mid >> 10 and srcid == 100, "destino de la orden")
    nm = name_of.get(mid, hex(mid)); log.append(nm); u = lambda k: struct.unpack("<%dI" % k, p[:4 * k])
    if nm == "DBG_START_APP_REQ" and state.get("dead"): started.append(u(2))
    if MUTE or state.get("dead"): return
    if on_msg_ap(nm, p): return
    if nm == "DBG_MEM_READ_REQ": a = u(1)[0]; e2a("DBG_MEM_READ_CFM", struct.pack("<II", a, mem.get(a, 0)))
    elif nm == "DBG_MEM_WRITE_REQ": a, d = u(2); mem[a] = d; e2a("DBG_MEM_WRITE_CFM", struct.pack("<II", a, d))
    elif nm == "DBG_MEM_MASK_WRITE_REQ": a, m, d = u(3); mem[a] = mem.get(a, 0) & ~m | d & m; e2a("DBG_MEM_MASK_WRITE_CFM", struct.pack("<II", a, mem[a]))
    elif nm == "DBG_MEM_BLOCK_WRITE_REQ":
        a, k = u(2); need(k <= 512, "bloque de mas de 512"); blob.update(zip(range(a, a + k), p[8:8 + k])); e2a("DBG_MEM_BLOCK_WRITE_CFM", b"\0" * 4)
    elif nm == "DBG_START_APP_REQ": started.append(u(2)); e2a("DBG_START_APP_CFM", b"\0" * 4)
    elif nm == "MM_SET_STACK_START_REQ": e2a("MM_SET_STACK_START_CFM", b"\0\0")
    elif nm == "MM_GET_FW_VERSION_REQ": e2a("MM_GET_FW_VERSION_CFM", bytes([8]) + b"sim-0001".ljust(63, b"\0"))
    elif nm == "MM_GET_MAC_ADDR_REQ": e2a("MM_GET_MAC_ADDR_CFM", FABRICA)
    elif nm == "MM_ADD_IF_REQ":
        need(p[0] == 0 and not p[2] & 1, "interfaz con una MAC que sirva")
        if p[2:8] != MAC: MAC = bytes(p[2:8]); print("otra MAC:", MAC.hex(), flush=True)
        e2a("MM_ADD_IF_CFM", b"\0\0")
    elif nm == "SCANU_START_REQ": e2a("SCANU_START_CFM_ADDTIONAL", b"\0\0\0"); threading.Thread(target=do_scan, args=(b"Escondida" in p,)).start()
    elif nm == "SM_CONNECT_REQ":
        ssid = p[1:1 + p[0]]; q = 34 if False else 33; q += q & 1; bssid = p[q:q + 6]; freq = struct.unpack("<H", p[q + 6:q + 8])[0]; k = q + 12; k += -k % 4
        flags, et, iel = struct.unpack("<IHH", p[k:k + 8]); kie = k + 8 + 2 + 4; kie += -kie % 4; ie = p[kie:kie + iel]
        need(AP[ssid][:2] == (bssid, freq), "conecta al punto de acceso correcto %r" % ((ssid, bssid.hex(), freq),)); w3 = ssid in SAE; need(flags == (0x19 if w3 else 9) and et == 0x8e88 and p[k + 8 + 3] == (3 if w3 else 0), "banderas de conexion %r" % ((flags, p[k + 8:k + 14].hex()),))
        need(ie == (bytes.fromhex("301a0100000fac040100000fac040100000fac08c0000000000fac06") if w3 else beacon(ssid)[1] if AP[ssid][2] else b""), "RSN de la asociacion"); gtk = {1: os.urandom(16)}; dn = 0
        state.clear(); state.update(bssid=bssid, freq=freq, ssid=ssid, rc=0, an=os.urandom(32), step=1, assoc_ie=ie, rsn=beacon(ssid)[1], dhcp_n=dn); state["pass"] = AP[ssid][2]; state["igtk"] = os.urandom(16)
        e2a("SM_CONNECT_CFM", b"\0")
        if w3: state["sae"] = {}; threading.Timer(.05, lambda: e2a("SM_EXTERNAL_AUTH_REQUIRED_IND", b"\0" + bytes([len(ssid)]) + ssid.ljust(32, b"\0") + bssid + struct.pack("<I", 0x000fac08))).start()
        else: threading.Thread(target=do_assoc).start()
    elif nm == "SM_EXTERNAL_AUTH_REQUIRED_RSP":
        st = struct.unpack("<H", p[2:4])[0]; e2a("SM_EXTERNAL_AUTH_REQUIRED_RSP_CFM"); need((st == 0) == bool(state["sae"].get("ok")), "resultado de SAE")
        if st == 0: threading.Thread(target=do_assoc).start()
        else: e2a("SM_CONNECT_IND", struct.pack("<H", 1) + bytes(860))
    elif nm == "SM_DISCONNECT_REQ": was = state.get("step"); e2a("SM_DISCONNECT_CFM"); disc(3)
    elif nm == "MM_KEY_ADD_REQ":
        idx, sta, l = p[0], p[1], p[4]; key = p[8:8 + l]; ci, inst, spp, pw = p[40:44]; need(ci in (2, 5) and inst == 0 and l == 16, "forma de la llave")
        if ci == 5: need(sta == 0xff and idx == 4 and key == state["igtk"], "llave IGTK")
        elif pw: need(sta == 5 and key == state["ptk"][32:48] and state["step"] == 4, "llave de pareja")
        else: need(sta == 0xff and key == gtk[idx], "llave de grupo"); state["keys"] = True
        e2a("MM_KEY_ADD_CFM", bytes([0, idx]))
    elif nm == "ME_SET_CONTROL_PORT_REQ": need(p[:2] == b"\5\1", "abre el puerto"); state["open"] = True; e2a("ME_SET_CONTROL_PORT_CFM")
    elif nm == "MM_GET_STA_INFO_REQ":
        need(p[:4] == b"\5sta", "consulta del enlace"); state["ct"] = state.get("ct", 0) + 1; n = state["ct"]
        e2a("MM_GET_STA_INFO_CFM", struct.pack("<IIBxxxIIIII", 11 | (1 << 7 if CASA["ancho"] else 0) | 5 << 11, 3, 208, 1000 * n, 340 * n, 40, 9000, 100)[:12 if viejo() else None])
    elif nm == "MM_SET_VENDOR_HWCONFIG_REQ": need(u(1)[0] == 5, "consulta de temperatura"); e2a("MM_SET_VENDOR_HWCONFIG_CFM", b"" if viejo() else struct.pack("<Ibxxx", 5, CASA["temp"]) + bytes(8))
    elif nm == "MM_VERSION_REQ": e2a("MM_VERSION_CFM", struct.pack("<IIIIIIHB", 0x06040101, 0x55, 0x66, 0x14000000, 0, FUNCIONES, 32, 4))
    elif nm == "MM_SET_VENDOR_SWCONFIG_REQ": need(u(1)[0] in (2, 4) and not any(p[4:]), "el examen solo lee"); e2a("MM_SET_VENDOR_SWCONFIG_CFM", struct.pack("<I", u(1)[0]) + (bytes([0, CASA["temp"], 0, 0]) if u(1)[0] == 2 else struct.pack("<I", 0x11)))
    elif nm == "MM_GET_WIFI_DISABLE_REQ": e2a("MM_GET_WIFI_DISABLE_CFM", b"\0")
    elif nm == "DBG_GET_SYS_STAT_REQ": e2a("DBG_GET_SYS_STAT_CFM", struct.pack("<III", 300, 50, 1000))
    elif nm == "ME_RC_STATS_REQ":
        need(p == b"\5", "tasas de nuestro router"); v = [(11, 4, 200, 180, 58000, 2430), (10, 4, 60, 58, 63000, 2200), (9, 4, 12, 12, 65000, 1900)] + [(0, 0, 0, 0, 0, 0)] * 8
        if os.environ.get("VARIA"): v[0] = (11, 4, (n := random.randint(120, 240)), int(n * (random.uniform(.3, .4) if os.path.exists("/tmp/enlace_malo") else random.uniform(.86, .97))), 58000, 2430)       # como uno de verdad: cada muestra es distinta
        e2a("ME_RC_STATS_CFM", struct.pack("<BxHHHIBB4H", 5, 3, 40, 12, 9 << 16, 0, 5, 0, 1, 2, 2) + b"".join(struct.pack("<HHHH4x", a, b, c, m | 1 << 7 | 5 << 11 if a else 0) for m, _, a, b, c, _ in v) + b"\0\0" + struct.pack("<11I", *[x[5] for x in v]))
    elif nm == "MM_GET_STATISTIC_REQ": pass        # este firmware no la sabe
    elif nm == "DBG_EF_USRDATA_READ_REQ": e2a("DBG_EF_USRDATA_READ_CFM", bytes(range(16)))
    elif nm == "MM_GET_APF_PROG_REQ":
        if os.path.exists("/tmp/examen_traba"): state["dead"] = True
    elif nm in ("DBG_GPIO_WRITE_REQ", "DBG_GPIO_INIT_REQ", "DBG_PWM_INIT_REQ", "DBG_RFTEST_CMD_REQ", "DBG_CUSTOM_MSG_REQ", "MM_SET_APF_PROG_REQ"): need(False, "orden que cambia algo: " + nm)
    elif nm.endswith("_REQ"): e2a(nm[:-4] + "_CFM", b"\0" * 32 if nm in ("MM_VERSION_REQ", "MM_SET_RF_CALIB_REQ") else b"")
    else: need(False, "orden desconocida " + nm)

try:
    while True:
        h = rd(5); b = rd(h[1] | h[2] << 8)
        if h[0]: on_msg(b)
        else: on_data(b)
except (EOFError, ConnectionError): pass

if not MUTE:
    def same(name, base): d = open(os.path.join(fw_dir, name), "rb").read(); return all(blob.get(base + i) == x for i, x in enumerate(d))
    s = {0: "", 1: "_u02", 2: "_h_u02"}[SUB]
    need(same("fmacfw_patch_8800dc%s.bin" % s, 0x180000), "el parche llega completo a 0x180000")
    if SUB: need(same("fmacfw_calib_8800dc%s.bin" % s, 0x130000), "la calibracion llega completa a 0x130000"); need((0x130009, 4) in started, "corre la calibracion")
    need((0x150000, 5) in started, "arranca el firmware"); need(started[-1] == (2000, 3) or started[-1][0] == 2000, "reinicia el chip al cerrar")
    order = [x for x in log if not x.startswith("DBG_")][:14]; print("orden:", " ".join(order))
print("SIMULADOR:", "%d fallas" % len(errors) if errors else "sin quejas", flush=True); sys.exit(bool(errors))
