"""Aparatos de mentira que se conectan a la red que crea el adaptador (modo repetidor).

El saludo WPA2 esta escrito aparte del driver, con hashlib y la libreria cryptography.
"""
import hashlib, hmac, os, queue, struct, threading, time
from cryptography.hazmat.primitives.keywrap import aes_key_unwrap
def prf(k, d, n):
    o = b""; i = 0
    while len(o) < n: o += hmac.new(k, b"Pairwise key expansion\0" + d + bytes([i]), hashlib.sha1).digest(); i += 1
    return o[:n]
def suma(b):
    b = bytes(b) + b"\0" * (len(b) & 1); s = sum(struct.unpack(f">{len(b) // 2}H", b))
    while s >> 16: s = (s & 0xffff) + (s >> 16)
    return ~s & 0xffff
def ip4(src, dst, proto, body):
    h = bytearray(struct.pack(">BBHHHBBH4s4s", 0x45, 0, 20 + len(body), 0, 0, 64, proto, 0, src, dst)); struct.pack_into(">H", h, 10, suma(h)); return bytes(h) + body
RSN = bytes([48, 20, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, 4, 1, 0, 0, 0x0f, 0xac, 2, 0, 0])
class Cliente:
    """aire(trama, sta, cifrada, senal): lo que oye el adaptador"""
    def __init__(s, aire, need, ap, mac, clave, nombre, senal, dormilon=False):
        s.aire, s.need, s.ap, s.mac, s.clave, s.nombre, s.senal = aire, need, ap, mac, clave, nombre, senal; s.sta = 0xff; s.q = queue.Queue(); s.ptk = None; s.ip = bytes(4); s.gw = None; s.seq = 0; s.arp = {}; s.echo = 0; s.tk_ok = False; s.fuera = False; s.gtk = None; s.puerto = 40000 + mac[5]; s.con = None
    def mg(s, tipo, cuerpo, a1=None): s.seq += 1; s.aire(bytes([tipo, 0, 0, 0]) + (a1 or s.ap["mac"]) + s.mac + (a1 or s.ap["mac"]) + struct.pack("<H", (s.seq & 0xfff) << 4) + cuerpo, s.sta, False, s.senal)
    def dato(s, da, et, p):
        s.seq += 1; h = bytes([0x88, 1, 0, 0]) + s.ap["mac"] + s.mac + da + struct.pack("<H", (s.seq & 0xfff) << 4) + b"\0\0"
        if s.tk_ok: h += bytes(8)
        s.aire(h + b"\xaa\xaa\3\0\0\0" + struct.pack(">H", et) + p + (bytes(8) if s.tk_ok else b""), s.sta, s.tk_ok, s.senal)
    def espera(s, que, t=6):
        fin = time.time() + t
        while time.time() < fin:
            try: x = s.q.get(timeout=max(.01, fin - time.time()))
            except queue.Empty: break
            if x[0] == que: return x[1]
    def oye_mgmt(s, f):
        t = f[0]
        if t == 0xc0: s.fuera = True; s.q.put(("fuera", f[24])); return
        s.q.put((t, f[24:]))
    def oye(s, da, sa, et, p):
        if et == 0x888e: s.q.put(("eapol", p)); return
        if et == 0x806:
            if p[7] == 1 and p[24:28] == s.ip and any(s.ip): s.dato(sa, 0x806, p[:6] + b"\0\2" + s.mac + s.ip + p[8:18])
            elif p[7] == 2: s.arp[p[14:18]] = p[8:14]; s.q.put(("arp", p[14:18]))
            return
        if et != 0x800: return
        s.need(suma(p[:20]) == 0, "suma IP hacia el aparato"); b = p[20:]
        if p[9] == 17 and b[:4] == b"\0\x43\0\x44": s.q.put(("dhcp", b[8:])); return
        s.need(p[16:20] == s.ip, "llega a su direccion")
        if p[9] == 1 and b[0] == 8: s.dato(sa, 0x800, ip4(s.ip, p[12:16], 1, b"\0\0" + struct.pack(">H", suma(b"\0\0\0\0" + b[4:])) + b[4:]))
        elif p[9] == 1: s.echo += 1; s.q.put(("eco", b))
        elif p[9] == 17: s.q.put(("udp", b[8:]))
        elif p[9] == 6: s.q.put(("tcp", b))
    def eapol(s, info, rc, nonce=bytes(32), data=b""):
        b = bytearray(struct.pack(">BBHBHHQ", 1, 3, 95 + len(data), 2, info, 0, rc) + nonce + bytes(32) + bytes(16) + bytes(0) + struct.pack(">H", len(data)) + data); b[81:97] = hmac.new(s.ptk[:16], bytes(b), hashlib.sha1).digest()[:16]; s.dato(s.ap["mac"], 0x888e, bytes(b))
    def entra(s):
        n = s.ap["ssid"]; s.mg(0x40, b"\0\0" + bytes([1, 4, 2, 4, 11, 22]), b"\xff" * 6); r = s.espera(0x50)
        if not r: s.need(False, "contesta que red es"); return False
        s.need(r[12:14 + len(n)] == bytes([0, len(n)]) + n and RSN in r, "la respuesta trae el nombre y WPA2"); s.mg(0xb0, b"\0\0\1\0\0\0"); r = s.espera(0xb0)
        if r != b"\0\0\2\0\0\0": return False
        ht = bytes([45, 26, 0x2d, 1, 0x17, 0xff]) + bytes(22); s.mg(0, struct.pack("<HH", 0x431, 10) + bytes([0, len(n)]) + n + bytes([1, 8, 0x82, 0x84, 0x8b, 0x96, 12, 18, 24, 36, 50, 4, 48, 72, 96, 108]) + RSN + ht + bytes([221, 7, 0, 0x50, 0xf2, 2, 0, 1, 0])); r = s.espera(0x10)
        if not r or r[2:4] != b"\0\0": s.need(False, "acepta al aparato"); return False
        pmk = hashlib.pbkdf2_hmac("sha1", s.clave.encode(), n, 4096, 32); sn = os.urandom(32)
        while True:
            m = s.espera("eapol", 8)
            if not m or s.fuera: return False
            info, rc = struct.unpack(">H", m[5:7])[0], struct.unpack(">Q", m[9:17])[0]; an = m[17:49]
            if not info & 0x100: a, b = s.ap["mac"], s.mac; s.ptk = prf(pmk, min(a, b) + max(a, b) + min(an, sn) + max(an, sn), 48); s.eapol(0x010a, rc, sn, RSN); continue
            z = bytearray(m); z[81:97] = bytes(16); s.need(hmac.new(s.ptk[:16], bytes(z), hashlib.sha1).digest()[:16] == m[81:97], "firma del tercer paso"); d = aes_key_unwrap(s.ptk[16:32], m[99:99 + struct.unpack(">H", m[97:99])[0]])
            s.need(d[:22] == RSN and d[22:30] == bytes([0xdd, 22, 0, 0x0f, 0xac, 1, 1, 0]), "la llave de grupo viene bien"); s.gtk = d[30:46]; s.eapol(0x030a, rc); break
        fin = time.time() + 5
        while not s.ap["abiertos"].get(s.sta) and time.time() < fin: time.sleep(.02)
        s.tk_ok = True; return bool(s.ap["abiertos"].get(s.sta))
    def dhcp(s):
        x = os.urandom(4)
        def pide(t, o): s.dato(b"\xff" * 6, 0x800, ip4(bytes(4), b"\xff" * 4, 17, struct.pack(">HHHH", 68, 67, 8 + 240 + 3 + len(o) + 1, 0) + bytes([1, 1, 6, 0]) + x + bytes(20) + s.mac + bytes(202) + bytes([99, 130, 83, 99, 53, 1, t]) + o + b"\xff")); return s.espera("dhcp")
        nom = bytes([12, len(s.nombre)]) + s.nombre.encode(); r = pide(1, nom)
        if not r: s.need(False, "ofrece direccion"); return False
        s.need(r[4:8] == x and r[242] == 2, "oferta DHCP"); ip = r[16:20]; s.gw = r[20:24]; r = pide(3, bytes([50, 4]) + ip + bytes([54, 4]) + s.gw + nom); s.need(r and r[242] == 5 and r[16:20] == ip, "confirma la direccion"); s.ip = ip; return True
    def mac_de(s, ip):
        s.dato(b"\xff" * 6, 0x806, b"\0\1\x08\0\6\4\0\1" + s.mac + s.ip + bytes(6) + ip); s.espera("arp", 3); return s.arp.get(ip)
    def ping(s, ip, mac): c = b"\x12\x34\0\1" + bytes(range(48)); s.dato(mac, 0x800, ip4(s.ip, ip, 1, b"\x08\0" + struct.pack(">H", suma(b"\x08\0\0\0" + c)) + c)); return s.espera("eco", 3) is not None
    def udp(s, ip, dp, b, t=5): s.puerto += 1; s.dato(s.ap["mac"], 0x800, ip4(s.ip, ip, 17, struct.pack(">HHHH", s.puerto, dp, 8 + len(b), 0) + b)); return s.espera("udp", t)
    def http(s, ip, host, ruta="/", t=20):
        """Una descarga completa con un TCP minimo"""
        s.puerto += 1; sp = s.puerto; mio = 1000; suyo = 0; todo = b""; fin = time.time() + t
        def seg(fl, d=b"", op=b""): h = struct.pack(">HHIIBBHHH", sp, 80, mio, suyo, (20 + len(op)) << 2, fl, 64000, 0, 0) + op; x = suma(s.ip + ip + struct.pack(">HH", 6, len(h) + len(d)) + h + d); s.dato(s.ap["mac"], 0x800, ip4(s.ip, ip, 6, h[:16] + struct.pack(">H", x) + h[18:] + d))
        seg(2, op=b"\2\4\5\xb4")
        while time.time() < fin:
            b = s.espera("tcp", 5)
            if not b: break
            if struct.unpack(">H", b[2:4])[0] != sp: continue
            seq = struct.unpack(">I", b[4:8])[0]; d = b[(b[12] >> 4) * 4:]
            if b[13] & 4: break
            if b[13] & 2: suyo = seq + 1 & 0xffffffff; mio += 1; g = f"GET {ruta} HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\n\r\n".encode(); seg(0x18, g); mio += len(g); continue
            if d and seq == suyo: todo += d; suyo = suyo + len(d) & 0xffffffff
            if b[13] & 1 and seq + len(d) & 0xffffffff == suyo: suyo += 1; seg(0x11); return todo
            if d or b[13] & 1: seg(0x10)
        return todo
