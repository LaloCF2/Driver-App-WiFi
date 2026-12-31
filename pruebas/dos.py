# Dos internet separados, cada uno con su retardo y su tope, y la app en medio: que sumando den casi lo de los dos
import ctypes, fcntl, os, socket, struct, threading, time, sys, collections, select
os.unshare(os.CLONE_NEWNET)
def ad(ip): return b"\0\0" + socket.inet_aton(ip) + bytes(8)
def ifr(s, c, n, *a): fcntl.ioctl(s, c, struct.pack("16sH", n, a[0]) + (a[1] if len(a) > 1 else b"") + bytes(22 - len(a[1] if len(a) > 1 else b"")))
def tun(n, ip, m):
    f = os.open("/dev/net/tun", os.O_RDWR); fcntl.ioctl(f, 0x400454ca, struct.pack("16sH22x", n, 0x1001)); s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    ifr(s, 0x8916, n, 2, ad(ip)); ifr(s, 0x891c, n, 2, ad(m)); ifr(s, 0x8914, n, 0x41); return f
def red(): os.unshare(os.CLONE_NEWNET); return os.open("/proc/self/ns/net", 0)
nA = os.open("/proc/self/ns/net", 0); A = tun(b"ta", "65.0.0.1", "192.0.0.0"); nC = red(); CA = tun(b"ca", "65.0.0.9", "255.0.0.0"); CW = tun(b"cw", "66.0.0.9", "255.0.0.0"); s0 = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); ifr(s0, 0x8914, b"lo", 0x49); ifr(s0, 0x8916, b"lo:1", 2, ad("70.0.0.2")); ifr(s0, 0x891c, b"lo:1", 2, ad("255.255.255.255"))
srv = socket.socket(); srv.setsockopt(1, 2, 1); srv.bind(("70.0.0.2", 443)); srv.listen(200); BLOQUE = os.urandom(65536); lento = [0]
def atiende(c):
    try:
        c.recv(1)
        while True: c.sendall(BLOQUE[:32768 if lento[0] else 65536]); lento[0] and time.sleep(32768 / lento[0])
    except OSError: pass
    c.close()
def oye():
    while True: c, _ = srv.accept(); threading.Thread(target=atiende, args=(c,), daemon=True).start()
threading.Thread(target=oye, daemon=True).start()
nB = red(); W = tun(b"tb", "66.0.0.1", "192.0.0.0")
class Cano:
    """Un sentido de un enlace: retardo, tope y una fila de tamaño limitado, como la de un módem"""
    def __init__(s, sale, ms, tope): s.f = collections.deque(); s.sale = sale; s.ms = ms / 1000; s.tope = tope; s.libre = 0; s.v = threading.Condition(); s.n = 0; threading.Thread(target=s.anda, daemon=True).start()
    def mete(s, p):
        t = time.monotonic(); q = s.tope
        with q.l:
            q.libre = max(q.libre, t); 
            if q.libre - t > .12: return
            q.libre += len(p) * 8 / q.bps; k = q.libre + s.ms
        with s.v: s.f.append((k, p)); s.v.notify()
    def anda(s):
        while True:
            with s.v:
                while not s.f: s.v.wait()
                k, p = s.f.popleft()
            d = k - time.monotonic()
            if d > 0: time.sleep(d)
            s.n += len(p); os.write(s.sale, p)
class Tope:
    def __init__(s, m): s.bps = m * 1e6; s.libre = 0; s.l = threading.Lock()
A_MB, W_MB = 12, 9; ta, tw, mucho = Tope(A_MB), Tope(W_MB), Tope(1000)
aC, Ca = Cano(CA, 25, mucho), Cano(A, 25, ta); wC, Cw = Cano(CW, 25, mucho), Cano(W, 25, tw)
def pasa(f, q):
    while True: q.mete(os.read(f, 2048))
threading.Thread(target=pasa, args=(CA, Ca), daemon=True).start(); threading.Thread(target=pasa, args=(CW, Cw), daemon=True).start(); threading.Thread(target=pasa, args=(W, wC), daemon=True).start()
L = ctypes.CDLL(sys.argv[1]); PK = ctypes.CFUNCTYPE(None, ctypes.POINTER(ctypes.c_uint8), ctypes.c_size_t); PR = ctypes.CFUNCTYPE(ctypes.c_int, ctypes.c_int); PP = ctypes.CFUNCTYPE(None, ctypes.c_int, ctypes.c_int)
a_app = PK(lambda p, n: os.write(A, ctypes.string_at(p, n)) and None)
class O(ctypes.Structure): _fields_ = [("a", PK), ("b", PK), ("c", PR), ("d", PK), ("e", PP)]
ops = O(a_app, PK(lambda p, n: aC.mete(ctypes.string_at(p, n))), PR(lambda fd: 0), a_app, PP(lambda p, u: None)); L.suma_sale.restype = ctypes.c_bool; assert L.suma_iniciar(ctypes.byref(ops)) == 0
def lee():
    while True:
        b = os.read(A, 2048)
        if not L.suma_sale(b, ctypes.c_size_t(len(b)), True, -2, None): aC.mete(b)
threading.Thread(target=lee, daemon=True).start(); os.setns(nA, os.CLONE_NEWNET); mal = 0
def ok(c, q):
    global mal; print("BIEN " if c else "FALLA", q, flush=True); mal += not c
def corre(hilos, seg=9):
    n = [0]; fin = time.time() + seg; t0 = time.time(); cuenta = [0, 0]
    def una(k):
        time.sleep(k * .08)
        try:
            c = socket.create_connection(("70.0.0.2", 443), 6); c.settimeout(3); c.sendall(b"b")
            while time.time() < fin:
                x = len(c.recv(1 << 16))
                if time.time() - t0 > 3: n[0] += x
            c.setsockopt(1, 13, struct.pack("ii", 1, 0)); c.close()
        except OSError: pass
    h = [threading.Thread(target=una, args=(k,)) for k in range(hilos)]; a, w = 0, 0; [x.start() for x in h]; time.sleep(3); a, w = Ca.n, Cw.n; [x.join() for x in h]; time.sleep(1.2); return n[0] * 8e-6 / (seg - 3), (Ca.n - a) * 8e-6 / (seg - 3), (Cw.n - w) * 8e-6 / (seg - 3)
def modo(a, t, solo=False): L.suma_solo(ctypes.c_bool(solo)); L.suma_pesos(a, t); L.suma_carga(0, 0)
modo(1, 0); a = corre(4); modo(1, 1, True); w = corre(4); print(f"  solos: adaptador {a[0]:.1f} de {A_MB}, telefono {w[0]:.1f} de {W_MB}"); ok(a[0] > A_MB * .8 and w[0] > W_MB * .8, "cada lado solo da casi todo lo suyo")
modo(12000, 9000); d = corre(8); print(f"  juntos: {d[0]:.1f} (adaptador {d[1]:.1f}, telefono {d[2]:.1f})"); ok(d[0] > (A_MB + W_MB) * .8, "dos internet distintos se suman")
modo(12000, 9000); u = corre(1); print(f"  una sola conexion: {u[0]:.1f}"); ok(u[0] < A_MB * 1.1, "una sola conexion no se parte")
# el internet del telefono se traba un rato: se deja de usar, y en cuanto vuelve se usa otra vez
L.suma_solo(ctypes.c_bool(False)); L.suma_pesos(12000, 9000); normal = tw.bps; tw.bps = 100; x = corre(6, 14); print(f"  con el telefono muerto: {x[0]:.1f}"); ok(x[0] > A_MB * .45, "si un lado no contesta, el otro sigue"); tw.bps = normal; tw.libre = 0; Cw.f.clear(); time.sleep(4); x = corre(8); print(f"  y al volver: {x[0]:.1f} (telefono {x[2]:.1f})"); ok(x[2] > W_MB * .5, "y al volver se usa otra vez, sin esperar medio minuto")
Cw.tope = ta; modo(1, 1); m = corre(8); print(f"  el mismo internet dos veces: {m[0]:.1f} de {A_MB}"); ok(m[0] > A_MB * .75, "con el mismo internet no se gana, pero tampoco se pierde mucho")
print("DOS INTERNET:", "HAY FALLAS" if mal else "BIEN"); os._exit(mal > 0)
