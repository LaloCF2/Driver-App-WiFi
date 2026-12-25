# La app vive en la red A y habla con 20.0.0.2 por el tun; el "telefono" sale por loopback de la red B, donde escucha el servidor
import ctypes, fcntl, hashlib, os, socket, struct, threading, time, random, sys
os.unshare(os.CLONE_NEWNET)
def ifr(s, c, n, *a): fcntl.ioctl(s, c, struct.pack("16sH", n, a[0]) + (a[1] if len(a) > 1 else b"") + bytes(22 - len(a[1] if len(a) > 1 else b"")))
def ad(ip): return b"\0\0" + socket.inet_aton(ip) + bytes(8)
def tun(n, ip):
    f = os.open("/dev/net/tun", os.O_RDWR); fcntl.ioctl(f, 0x400454ca, struct.pack("16sH22x", n, 0x1001)); s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    ifr(s, 0x8916, n, 2, ad(ip)); ifr(s, 0x891c, n, 2, ad("255.0.0.0")); ifr(s, 0x8914, n, 0x41); return f
A = tun(b"ta", "20.0.0.1"); nsA = os.open("/proc/self/ns/net", 0); os.unshare(os.CLONE_NEWNET); nsB = os.open("/proc/self/ns/net", 0)
s0 = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); ifr(s0, 0x8914, b"lo", 0x49); ifr(s0, 0x8916, b"lo:1", 2, ad("20.0.0.2"))
srv = socket.socket(); srv.setsockopt(1, 2, 1); srv.bind(("20.0.0.2", 443)); srv.listen(200); DATA = random.Random(1).randbytes(40_000_000)
def atiende(c):
    q = c.recv(1)
    try:
        if q == b"b": n = struct.unpack("<I", c.recv(4, socket.MSG_WAITALL))[0]; c.sendall(DATA[:n]); c.shutdown(1); c.recv(1)
        elif q == b"s":
            h = hashlib.md5(); 
            while (x := c.recv(65536)): h.update(x)
            c.sendall(h.digest())
        elif q == b"r": c.setsockopt(1, 13, struct.pack("ii", 1, 0))
        elif q == b"e":
            while (x := c.recv(4096)): c.sendall(x)
    except OSError as e: print("  servidor:", e)
    c.close()
def oye():
    while True: c, _ = srv.accept(); threading.Thread(target=atiende, args=(c,), daemon=True).start()
threading.Thread(target=oye, daemon=True).start()
L = ctypes.CDLL(sys.argv[1]); PK = ctypes.CFUNCTYPE(None, ctypes.POINTER(ctypes.c_uint8), ctypes.c_size_t); PR = ctypes.CFUNCTYPE(ctypes.c_int, ctypes.c_int); PP = ctypes.CFUNCTYPE(None, ctypes.c_int, ctypes.c_int)
pierde = [0]; regres = []
def a_app(p, n):
    if pierde[0] and random.random() < pierde[0]: return
    os.write(A, ctypes.string_at(p, n))
class O(ctypes.Structure): _fields_ = [("a", PK), ("b", PK), ("c", PR), ("d", PK), ("e", PP)]
ops = O(PK(a_app), PK(lambda p, n: regres.append(ctypes.string_at(p, n))), PR(lambda fd: 0), PK(a_app), PP(lambda p, u: None)); assert L.suma_iniciar(ctypes.byref(ops)) == 0; L.suma_pesos(1, 1000000); L.suma_sale.restype = ctypes.c_bool; os.setns(nsA, os.CLONE_NEWNET); fuera = []
def lee():
    while True:
        b = os.read(A, 2048)
        if not L.suma_sale(b, ctypes.c_size_t(len(b)), True, -2, None): fuera.append(b)
threading.Thread(target=lee, daemon=True).start(); mal = 0
def ok(c, q):
    global mal; print("BIEN " if c else "FALLA", q); mal += not c
def con(): c = socket.create_connection(("20.0.0.2", 443), 5); c.settimeout(20); return c
con().close()      # el primer credito se gasta aqui
def baja(n):
    c = con(); c.sendall(b"b" + struct.pack("<I", n)); h = bytearray()
    while (x := c.recv(1 << 18)): h += x
    c.close(); return bytes(h) == DATA[:n]
t = time.time(); b = baja(40_000_000); print("  %.0f Mbps" % (320 / (time.time() - t))); ok(b, "baja 40 MB sin un byte de diferencia")
c = con(); c.sendall(b"s"); t = time.time(); c.sendall(DATA); c.shutdown(1); r = c.recv(16, socket.MSG_WAITALL); print("  %.0f Mbps" % (320 / (time.time() - t))); ok(r == hashlib.md5(DATA).digest(), "sube 40 MB y cierra a medias bien"); c.close()
R = []; H = [threading.Thread(target=lambda n: R.append(baja(n)), args=(random.randrange(1, 900000),)) for _ in range(90)]; [h.start() for h in H]; [h.join() for h in H]; ok(len(R) == 90 and all(R), "90 descargas a la vez")
c = con(); c.sendall(b"e"); w = []
for i in range(200): t = time.time(); c.sendall(b"%04d" % i); assert c.recv(4) == b"%04d" % i; w.append(time.time() - t)
print("  ida y vuelta %.2f ms" % (sorted(w)[100] * 1000)); ok(sorted(w)[100] < .005, "ida y vuelta rapida"); c.close()
c = con(); c.sendall(b"r")
try: r = c.recv(1); ok(False, "corte %r" % r)
except ConnectionResetError: ok(True, "si el servidor corta, la app se entera")
pierde[0] = .01; ok(baja(4_000_000), "con 1 % de perdida tambien llega completo"); pierde[0] = 0
c = con(); c.sendall(b"b" + struct.pack("<I", 20_000_000)); time.sleep(2); n = 0        # la app deja de leer: no se debe juntar todo en memoria
while (x := c.recv(1 << 16)): n += len(x)
ok(n == 20_000_000, "aguanta que la app no lea por un rato"); c.close()
print("  fuera", [(x[33], len(x), x[20:24].hex()) for x in fuera][:8]); time.sleep(.5); v = (ctypes.c_int64 * 5)(); L.suma_cuentas(v); print("  cuentas", list(v)); ok(v[2] == 0 and v[0] > 60_000_000, "no quedan conexiones colgadas"); ok(not [x for x in fuera if not x[33] & 6], "nada se fue por el otro lado")
fuera.clear(); regres.clear(); c = socket.socket(); c.setblocking(False); c.connect_ex(("20.0.0.2", 81)); time.sleep(1.5); ok(len(regres) == 1 and len(fuera) >= 1, "si por ahi no hay camino, la conexion se va por el adaptador"); L.suma_parar(); print("TODO BIEN" if not mal else "%d FALLAS" % mal); os._exit(bool(mal))
