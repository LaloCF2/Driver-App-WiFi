"""El servidor de WireGuard, en Python: comprueba que wg.c se entienda con alguien que no es la app. Uso: wg.py biblioteca.so"""
import ctypes, hashlib, hmac, os, struct, sys, time
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey as Priv, X25519PublicKey as Pub
from cryptography.hazmat.primitives.ciphers.aead import ChaCha20Poly1305 as Cha
B = lambda *x: hashlib.blake2s(b"".join(x)).digest()
def kdf(c, d, n=1):
    h = lambda k, x: hmac.new(k, x, hashlib.blake2s).digest(); s = h(c, d); v = [h(s, b"\1")]
    for i in range(2, n + 1): v.append(h(s, v[-1] + bytes([i])))
    return v if n > 1 else v[0]
crudo = lambda k: k.public_bytes_raw(); nonce = lambda n: bytes(4) + struct.pack("<Q", n)
def suma(b):
    if len(b) & 1: b += b"\0"
    s = sum(struct.unpack(f">{len(b) // 2}H", b))
    while s >> 16: s = (s & 0xffff) + (s >> 16)
    return s ^ 0xffff
class Servidor:
    """Contesta saludos y abre lo que llega"""
    def __init__(s, cliente, psk=bytes(32)): s.p = Priv.generate(); s.pub = crudo(s.p.public_key()); s.cli = cliente; s.psk = psk; s.ses = {}; s.saludos = 0; s.ts = b""
    def saluda(s, m):
        assert len(m) == 148 and m[1:4] == bytes(3), "forma del saludo"; assert hashlib.blake2s(m[:116], key=B(b"mac1----", s.pub), digest_size=16).digest() == m[116:132], "mac1"
        c = B(b"Noise_IKpsk2_25519_ChaChaPoly_BLAKE2s"); h = B(B(c, b"WireGuard v1 zx2c4 Jason@zx2c4.com"), s.pub); e = m[8:40]; c = kdf(c, e); h = B(h, e); c, k = kdf(c, s.p.exchange(Pub.from_public_bytes(e)), 2)
        quien = Cha(k).decrypt(bytes(12), m[40:88], h); assert quien == s.cli, "llave del cliente"; h = B(h, m[40:88]); c, k = kdf(c, s.p.exchange(Pub.from_public_bytes(quien)), 2); ts = Cha(k).decrypt(bytes(12), m[88:116], h); assert ts > s.ts, "la hora va hacia adelante"; s.ts = ts; h = B(h, m[88:116])
        er = Priv.generate(); ep = crudo(er.public_key()); c = kdf(c, ep); h = B(h, ep); c = kdf(c, er.exchange(Pub.from_public_bytes(e))); c = kdf(c, er.exchange(Pub.from_public_bytes(quien))); c, t, k = kdf(c, s.psk, 3); h = B(h, t); x = Cha(k).encrypt(bytes(12), b"", h); rx, tx = kdf(c, b"", 2)
        yo = struct.unpack("<I", os.urandom(4))[0]; s.ses[yo] = [m[4:8], rx, tx, 0]; s.saludos += 1; s.ultima = yo; r = b"\2\0\0\0" + struct.pack("<I", yo) + m[4:8] + ep + x; r += hashlib.blake2s(r, key=B(b"mac1----", s.cli), digest_size=16).digest() + bytes(16); return r
    def abre(s, m): i = struct.unpack("<I", m[4:8])[0]; n = struct.unpack("<Q", m[8:16])[0]; return i, n, Cha(s.ses[i][1]).decrypt(nonce(n), m[16:], b"")
    def cierra(s, p, i=None): q = s.ses[i or s.ultima]; p += bytes(-len(p) % 16); n = q[3]; q[3] += 1; return b"\4\0\0\0" + q[0] + struct.pack("<Q", n) + Cha(q[2]).encrypt(nonce(n), p, b"")
if __name__ == "__main__":
    L = ctypes.CDLL(sys.argv[1]); PK = ctypes.CFUNCTYPE(None, ctypes.POINTER(ctypes.c_uint8), ctypes.c_size_t)
    class Ip(ctypes.Structure): _fields_ = [(x, ctypes.c_uint32) for x in ("ip", "gw", "dns1", "dns2")] + [("prefix", ctypes.c_int), ("mtu", ctypes.c_int)]
    class Conf(ctypes.Structure): _fields_ = [("priv", ctypes.c_uint8 * 32), ("pub", ctypes.c_uint8 * 32), ("psk", ctypes.c_uint8 * 32), ("ip", ctypes.c_uint32), ("dns", ctypes.c_uint32), ("server", ctypes.c_uint32), ("port", ctypes.c_uint16), ("keepalive", ctypes.c_int)]
    IP = ctypes.CFUNCTYPE(ctypes.c_bool, ctypes.POINTER(Ip)); red = lambda t: struct.unpack("=I", bytes(map(int, t.split("."))))[0]
    PREP = ctypes.CFUNCTYPE(ctypes.c_int, ctypes.c_int)
    class Ops(ctypes.Structure): _fields_ = [("sale", PK), ("entra", PK), ("mi_ip", IP), ("casa", IP), ("prepara", PREP)]
    afuera, apps = [], []
    linea = [True]
    def mia(p): p[0].ip = red("192.168.50.23"); p[0].gw = red("192.168.50.1"); p[0].prefix = 24; p[0].mtu = 1500; return linea[0]
    def casa(p): mia(p); return True
    ops = Ops(PK(lambda p, n: afuera.append(ctypes.string_at(p, n))), PK(lambda p, n: apps.append(ctypes.string_at(p, n))), IP(mia), IP(casa), PREP(lambda f: 0)); assert L.wg_iniciar(ctypes.byref(ops)) == 0
    sale_n = L.wg_sale; sale_n.restype = ctypes.c_bool; sale_n.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_size_t]; L.wg_entra.restype = ctypes.c_bool; L.wg_entra.argtypes = [ctypes.c_char_p, ctypes.c_size_t]; sale = lambda a, n: sale_n(0, a, n); poner = lambda q, solo, i=0: L.wg_poner(i, q, ctypes.c_bool(solo)); estado = lambda e, i=0: L.wg_estado(i, e)
    # las piezas, contra la biblioteca de Python
    for n in (0, 1, 15, 16, 17, 63, 64, 65, 500, 1420):
        k, d, a = os.urandom(32), os.urandom(n), os.urandom(n % 40); o = ctypes.create_string_buffer(n + 16); L.sella(o, k, ctypes.c_uint64(7 << 33 | n), a, ctypes.c_size_t(len(a)), d, ctypes.c_size_t(n)); assert o.raw == Cha(k).encrypt(nonce(7 << 33 | n), d, a), ("sello", n)
        h = ctypes.create_string_buffer(32); L.blake2s(h, ctypes.c_size_t(32), k, ctypes.c_size_t(32), d, ctypes.c_size_t(n)); assert h.raw == hashlib.blake2s(d, key=k).digest(); L.hmac_blake2s(h, d, ctypes.c_size_t(n), a, ctypes.c_size_t(len(a))); assert h.raw == hmac.new(d, a, hashlib.blake2s).digest()
    for _ in range(40): a, b = Priv.generate(), Priv.generate(); o = ctypes.create_string_buffer(32); L.x25519(o, a.private_bytes_raw(), crudo(b.public_key())); assert o.raw == a.exchange(b.public_key())
    print("BIEN  las piezas dan lo mismo que la biblioteca de Python")
    def ip(src, dst, proto, d): h = struct.pack(">BBHHHBBH4s4s", 0x45, 0, 20 + len(d), 7, 0, 64, proto, 0, bytes(map(int, src.split("."))), bytes(map(int, dst.split(".")))); return h[:10] + struct.pack(">H", suma(h)) + h[12:] + d
    def udp(src, dst, a, b, d): ps = bytes(map(int, src.split("."))) + bytes(map(int, dst.split("."))) + struct.pack(">BBH", 0, 17, 8 + len(d)); u = struct.pack(">HHHH", a, b, 8 + len(d), 0) + d; return ip(src, dst, 17, u[:6] + struct.pack(">H", suma(ps + u) or 0xffff) + d)
    def sano(p): h = p[:20]; assert suma(h) == 0, "suma de IP"; u = p[20:struct.unpack(">H", p[2:4])[0]]; assert suma(p[12:20] + struct.pack(">BBH", 0, p[9], len(u)) + u) == 0, "suma de arriba"; return u
    yo = Priv.generate(); psk = os.urandom(32); S = Servidor(crudo(yo.public_key()), psk); c = Conf(ip=red("10.2.0.2"), dns=red("10.2.0.1"), server=red("203.0.113.9"), port=51820, keepalive=1)
    ctypes.memmove(c.priv, yo.private_bytes_raw(), 32); ctypes.memmove(c.pub, S.pub, 32); ctypes.memmove(c.psk, psk, 32); poner(ctypes.byref(c), False)
    def fuera(p): assert p[9] == 17 and p[12:16] == bytes([192, 168, 50, 23]) and p[16:20] == bytes([203, 0, 113, 9]); u = sano(p); assert struct.unpack(">H", u[2:4])[0] == 51820; return u[8:], struct.unpack(">H", u[:2])[0]
    m, pto = fuera(afuera.pop(0)); a = udp("192.168.50.23", "1.1.1.1", 4000, 53, b"primero"); assert sale(a, len(a)), "lo que llega antes del saludo se guarda"; lan = udp("192.168.50.23", "192.168.50.1", 4000, 80, b"x"); assert not sale(lan, len(lan)), "lo de la casa no va por la VPN"
    def dentro(b): p = udp("203.0.113.9", "192.168.50.23", 51820, pto, b); assert L.wg_entra(p, len(p))
    dentro(S.saluda(m)); assert len(afuera) == 1; _, n, p = S.abre(fuera(afuera.pop())[0]); p = p[:struct.unpack(">H", p[2:4])[0]]; assert n == 0 and p[12:16] == bytes([10, 2, 0, 2]) and sano(p)[8:] == b"primero"; print("BIEN  saluda, y lo que esperaba sale cifrado con la dirección de la VPN")
    r = udp("1.1.1.1", "10.2.0.2", 53, 4000, b"respuesta"); z = S.cierra(r); dentro(z); assert len(apps) == 1 and apps[0][16:20] == bytes([192, 168, 50, 23]) and sano(apps[0])[8:] == b"respuesta"; dentro(z); assert len(apps) == 1, "repetido"; dentro(z[:-1] + bytes([z[-1] ^ 1])); assert len(apps) == 1, "cambiado"; print("BIEN  las respuestas regresan a la app, y lo repetido o cambiado se tira")
    d = udp("192.168.50.23", "10.2.0.1", 4001, 53, b"dns"); assert sale(d, len(d)); assert sano(S.abre(fuera(afuera.pop())[0])[2][:31])[8:] == b"dns"
    v = [S.cierra(udp("1.1.1.1", "10.2.0.2", 53, 4000, bytes([i]))) for i in range(40)]; [dentro(x) for x in v[::-1]]; assert len(apps) == 41, "en desorden"; time.sleep(1.6); q = [fuera(x)[0] for x in afuera]; assert q and all(len(x) == 32 for x in q), "pulso"; afuera.clear(); print("BIEN  aguanta el desorden y se mantiene despierta")
    t = time.time(); big = udp("192.168.50.23", "1.1.1.1", 4000, 9, os.urandom(1392)); n = 0
    while time.time() - t < 1: sale(big, len(big)); n += 1
    print(f"BIEN  cifra a {n * 1420 * 8 / 1e6:.0f} Mbps en esta máquina"); afuera.clear(); e = (ctypes.c_int64 * 6)(); estado(e); assert e[0] == 2 and e[2] > 0 and e[3] > 0
    poner(None, False); assert not sale(a, len(a)); poner(ctypes.byref(c), True); afuera.clear(); assert sale(a, len(a)), "en modo estricto nada sale sin cifrar"; time.sleep(5.6); assert any(fuera(x)[0][0] == 1 for x in afuera), "insiste"; print("BIEN  si nadie contesta, insiste, y en modo estricto nada sale sin cifrar")
    poner(ctypes.byref(c), False); m, pto = fuera(afuera[-1]); dentro(S.saluda(m)); estado(e); assert e[0] == 2; t = time.time(); assert sale(a, len(a))
    while e[0] == 2 and time.time() - t < 60: time.sleep(.5); estado(e)
    print(f"  el servidor se calló y se notó a los {time.time() - t:.0f} s"); assert time.time() - t < 45 and not sale(a, len(a)); m, pto = fuera(afuera[-1]); dentro(S.saluda(m)); estado(e); assert e[0] == 2 and sale(a, len(a)); print("BIEN  si el servidor se cae se nota pronto, y al volver se usa otra vez")
    # dos túneles a la vez: el de una app, con su propio DNS
    yo2 = Priv.generate(); S2 = Servidor(crudo(yo2.public_key())); c2 = Conf(ip=red("10.2.0.2"), dns=red("10.2.0.1"), server=red("203.0.113.9"), port=51820, keepalive=0); ctypes.memmove(c2.priv, yo2.private_bytes_raw(), 32); ctypes.memmove(c2.pub, S2.pub, 32); afuera.clear(); poner(ctypes.byref(c2), True, 2); m, pto2 = fuera(afuera.pop()); p = udp("203.0.113.9", "192.168.50.23", 51820, pto2, S2.saluda(m)); assert L.wg_entra(p, len(p)); afuera.clear(); apps.clear()
    d = udp("192.168.50.23", "192.168.50.1", 4555, 53, b"dns"); assert sale_n(2, d, len(d)), "la pregunta de esa app va por su tunel"; m = fuera(afuera.pop())[0]; p = S2.abre(m)[2][:31]; assert p[16:20] == bytes([10, 2, 0, 1]) and sano(p)[8:] == b"dns"
    z = S2.cierra(udp("10.2.0.1", "10.2.0.2", 53, 4555, b"ya")); p = udp("203.0.113.9", "192.168.50.23", 51820, pto2, z); assert L.wg_entra(p, len(p)); assert apps[-1][12:16] == bytes([192, 168, 50, 1]) and sano(apps[-1])[8:] == b"ya", "y regresa del DNS al que le pregunto"; assert sale(a, len(a)); S.abre(fuera(afuera.pop())[0]); print("BIEN  dos túneles a la vez, cada uno con su DNS"); L.wg_poner(2, None, ctypes.c_bool(False))
    # el puerto abierto: entra por el público y la app contesta sin saberlo
    L.wg_puerta(40123, 19132, 47816); apps.clear(); dentro(S.cierra(udp("198.51.100.7", "10.2.0.2", 5000, 40123, b"hola"))); u = sano(apps[-1]); assert struct.unpack(">HH", u[:4]) == (5000, 19132) and u[8:] == b"hola" and L.wg_visitantes() == 1; x = udp("192.168.50.23", "198.51.100.7", 19132, 5000, b"pasa"); afuera.clear(); assert sale(x, len(x)); u = sano(S.abre(fuera(afuera.pop())[0])[2][:32]); assert struct.unpack(">HH", u[:4]) == (40123, 5000)
    x = udp("192.168.50.23", "198.51.100.8", 19132, 5000, b"otro"); assert sale(x, len(x)); u = sano(S.abre(fuera(afuera.pop())[0])[2][:32]); assert struct.unpack(">HH", u[:4]) == (19132, 5000), "a quien no entro por ahi no se le cambia"; L.wg_puerta(0, 0, 0); print("BIEN  lo que llega al puerto abierto se entrega al servidor de aquí, y su respuesta sale por el mismo")
    # cambio sin cortes: el adaptador se va y la misma sesión sigue por el teléfono
    import socket; w = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); w.bind(("127.0.0.1", 0)); w.settimeout(3); c.server = red("127.0.0.1"); c.port = w.getsockname()[1]; afuera.clear(); poner(ctypes.byref(c), False); m = afuera.pop(); u = sano(m); pto = struct.unpack(">H", u[:2])[0]; r_ = udp("127.0.0.1", "192.168.50.23", c.port, pto, S.saluda(u[8:])); assert L.wg_entra(r_, len(r_)); n0 = S.saludos; afuera.clear()
    assert L.wg_camino(1) == 0; linea[0] = False; b, de = w.recvfrom(2048); assert struct.unpack(">HH", S.abre(b)[2][20:24]) == (1053, 53), "pregunta algo, para que el servidor sepa a donde contestar"; assert sale(a, len(a)); b, de = w.recvfrom(2048); assert sano(S.abre(b)[2][:struct.unpack(">H", S.abre(b)[2][2:4])[0]])[8:] == b"primero" and not afuera; apps.clear(); w.sendto(S.cierra(r), de); time.sleep(.3); assert apps and sano(apps[-1])[8:] == b"respuesta" and S.saludos == n0, "misma sesion"
    linea[0] = True; assert L.wg_camino(0) == 0; assert afuera; afuera.clear(); assert sale(a, len(a)) and len(afuera) == 1; S.abre(sano(afuera[0])[8:]); print("BIEN  pasa del adaptador al teléfono y de regreso con la misma sesión")
    # el portero: TCP va a otro puerto, se ve quién entró, y al que se saca ya no entra
    def tcp(x, y, p, q): h = struct.pack(">BBHHHBBH4s4s", 0x45, 0, 40, 1, 0, 64, 6, 0, socket.inet_aton(x), socket.inet_aton(y)); return h + struct.pack(">HHIIBBHHH", p, q, 1, 0, 0x50, 2, 1000, 0, 0)
    L.wg_puerta(40123, 19132, 47816);     time.sleep(.1); mete = lambda z: L.wg_entra(z, len(z)); v = lambda q: udp("127.0.0.1", "192.168.50.23", c.port, pto, S.cierra(q)); apps.clear(); z = v(tcp("198.51.100.9", "10.2.0.2", 6000, 40123)); mete(z); assert struct.unpack(">HH", apps[-1][20:24]) == (6000, 47816)
    buf = ctypes.create_string_buffer(8000); L.wg_visitas(buf, 8000); t = buf.value.decode().splitlines(); assert any(l.startswith("198.51.100.9|6|6000|") for l in t) and any(l.startswith("198.51.100.7|17|5000|") for l in t), t
    L.wg_fuera((ctypes.c_uint32 * 1)(red("198.51.100.9")), 1); apps.clear(); mete(v(tcp("198.51.100.9", "10.2.0.2", 6000, 40123))); assert not apps; mete(v(udp("198.51.100.7", "10.2.0.2", 5000, 40123, b"hola"))); assert len(apps) == 1; L.wg_visitas(buf, 8000); t = buf.value.decode().splitlines(); assert t[0] == "1" and not any("100.9|" in l for l in t); L.wg_fuera((ctypes.c_uint32 * 1)(), 0); print("BIEN  el portero ve quién entra y saca a quien se le diga")
    # un ping por el túnel y otro directo, sin que se entere ninguna app
    afuera.clear(); assert L.wg_eco(0, red("9.9.9.9"), 3); q = S.abre(sano(afuera.pop())[8:])[2][:60]; assert suma(q[:20]) == 0 and suma(q[20:]) == 0 and q[20] == 8 and q[16:20] == bytes([9] * 4) and q[12:16] == bytes([10, 2, 0, 2]); assert L.wg_eco_ms10(3) == -1
    def vuelta(q): h = bytearray(q); h[12:16], h[16:20] = q[16:20], q[12:16]; h[20] = 0; return bytes(h)
    time.sleep(.03); apps.clear(); mete(v(vuelta(q))); assert 290 <= L.wg_eco_ms10(3) < 900 and not apps, L.wg_eco_ms10(3); afuera.clear(); assert L.wg_eco(-1, red("9.9.9.9"), 4); q = afuera.pop(); assert q[12:16] == bytes([192, 168, 50, 23]); z = vuelta(q); assert mete(z) and L.wg_eco_ms10(4) >= 0; print("BIEN  mide el ping por un túnel y directo")
    # lo mismo por los dos lados
    def vacia(seg=.25):
        n = 0; w.settimeout(seg)
        try:
            while True: w.recvfrom(2048); n += 1
        except TimeoutError: w.settimeout(2); return n
    assert L.wg_doble(1) == 0; vacia(); afuera.clear(); j = udp("192.168.50.23", "1.1.1.1", 7000, 7777, b"disparo"); assert sale(j, len(j)); b, de = w.recvfrom(2048); x = sano(afuera.pop())[8:]; assert x == b and b"disparo" in S.abre(b)[2], "los dos lados llevan el mismo paquete, con el mismo número"
    j = tcp("192.168.50.23", "1.1.1.1", 7000, 80); assert sale(j, len(j)); assert len(afuera) == 1 and not vacia(), "lo que no corre prisa no se repite"
    apps.clear(); w.sendto(S.cierra(udp("1.1.1.1", "10.2.0.2", 7777, 7000, b"por el telefono")), de); time.sleep(.15); z = v(udp("1.1.1.1", "10.2.0.2", 7777, 7000, b"por el adaptador")); mete(z); assert len(apps) == 2; n5 = (ctypes.c_int64 * 5)(); L.wg_cuentas(n5); assert n5[1] == 1 and n5[2] == 1 and n5[3] == 1 and n5[4] == 1 and n5[0] > 0, list(n5)
    L.wg_doble(0); vacia(); afuera.clear(); j = udp("192.168.50.23", "1.1.1.1", 7000, 7777, b"disparo"); assert sale(j, len(j)) and len(afuera) == 1 and not vacia(); print("BIEN  manda lo mismo por los dos lados y oye los dos")
    # lo último que se mandó no llevaba respuesta: se pregunta antes de creer que no hay internet
    time.sleep(.1); afuera.clear(); mete = lambda z: L.wg_entra(z, len(z)); v = lambda q: udp("127.0.0.1", "192.168.50.23", c.port, pto, S.cierra(q)); sonda = lambda x: S.abre(sano(x)[8:])[2][:57]
    mete(v(r)); estado(e); assert e[5] == 0; assert sale(a, len(a)); S.abre(sano(afuera.pop())[8:]); time.sleep(1.3); llenos = lambda: [z for z in map(sonda, [afuera.pop(0) for _ in range(len(afuera))]) if z]; z = llenos(); assert len(z) == 1, "pregunta una vez"; q = z[0]; u = sano(q); assert q[16:20] == bytes([10, 2, 0, 1]) and struct.unpack(">HH", u[:4]) == (1053, 53) and b"example" in u
    n = len(apps); mete(v(udp("10.2.0.1", "10.2.0.2", 53, 1053, b"ya"))); estado(e); assert e[5] == 0 and len(apps) == n, "la respuesta no le llega a ninguna app"; time.sleep(1.5); assert not llenos(), "y ya contestada no insiste"
    assert sale(a, len(a)); time.sleep(3.4); estado(e); assert e[5] > 3000 and len(llenos()) >= 4, "si nada contesta se nota a los tres segundos"; print("BIEN  distingue entre no tener nada que oír y haberse quedado sin internet")
    afuera.clear(); L.wg_aire(); u = sano(afuera.pop()); assert struct.unpack(">HH", u[:4]) == (1054, 53) and not L.wg_aire() >= 0; z = udp("1.1.1.1", "192.168.50.23", 53, 1054, b"x" * 20); assert mete(z) and 0 <= L.wg_aire() < 50, "sabe si el adaptador ya tiene internet"; print("BIEN  le pregunta al adaptador por fuera de la VPN"); os._exit(0)
