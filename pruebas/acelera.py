# Lo que pasa con el adaptador como unico internet: Android deja 110 KB por conexion y el router queda a 50 ms.
# La app y nuestros sockets viven en la red A; del otro lado del retraso, en la red B, esta el servidor.
import ctypes, fcntl, os, random, socket, struct, sys, threading, time, collections
os.unshare(os.CLONE_NEWNET)
def ifr(s, c, n, *a): fcntl.ioctl(s, c, struct.pack("16sH", n, a[0]) + (a[1] if len(a) > 1 else b"") + bytes(22 - len(a[1] if len(a) > 1 else b"")))
def ad(ip): return b"\0\0" + socket.inet_aton(ip) + bytes(8)
def tun(n, ip):
    f = os.open("/dev/net/tun", os.O_RDWR); fcntl.ioctl(f, 0x400454ca, struct.pack("16sH22x", n, 0x1001)); s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    ifr(s, 0x8916, n, 2, ad(ip)); ifr(s, 0x891c, n, 2, ad("255.0.0.0")); ifr(s, 0x8914, n, 0x41); return f
A = tun(b"ta", "20.0.0.1"); nsA = os.open("/proc/self/ns/net", 0)
for k, v in (("rmem", "4096 87380 110208"), ("wmem", "4096 16384 110208")): open(f"/proc/sys/net/ipv4/tcp_{k}", "w").write(v)
os.unshare(os.CLONE_NEWNET); B = tun(b"tb", "20.0.0.2"); DATA = random.Random(1).randbytes(12_000_000)
srv = socket.socket(); srv.bind(("20.0.0.2", 443)); srv.listen(50)
def atiende(c): c.recv(1); c.sendall(DATA); c.shutdown(1); c.recv(1); c.close()
def oye():
    while True: c, _ = srv.accept(); threading.Thread(target=atiende, args=(c,), daemon=True).start()
threading.Thread(target=oye, daemon=True).start()
class Retraso:
    def __init__(s, f): s.f = f; s.q = collections.deque(); s.c = threading.Condition(); threading.Thread(target=s.va, daemon=True).start()
    def mete(s, b):
        with s.c: s.q.append((time.time() + .025, b)); s.c.notify()
    def va(s):
        while True:
            with s.c:
                while not s.q: s.c.wait()
                t, b = s.q.popleft()
            d = t - time.time()
            if d > 0: time.sleep(d)
            os.write(s.f, b)
ida = Retraso(B); vuelta = Retraso(A)
def de_b():
    while True: vuelta.mete(os.read(B, 2048))
threading.Thread(target=de_b, daemon=True).start()
L = ctypes.CDLL(sys.argv[1]); PK = ctypes.CFUNCTYPE(None, ctypes.POINTER(ctypes.c_uint8), ctypes.c_size_t); PR = ctypes.CFUNCTYPE(ctypes.c_int, ctypes.c_int); PP = ctypes.CFUNCTYPE(None, ctypes.c_int, ctypes.c_int)
nuestros = set()
class O(ctypes.Structure): _fields_ = [("a", PK), ("b", PK), ("c", PR), ("d", PK), ("e", PP)]
def app(p, n): os.write(A, ctypes.string_at(p, n))
os.setns(nsA, os.CLONE_NEWNET)
ops = O(PK(app), PK(lambda p, n: ida.mete(ctypes.string_at(p, n))), PR(lambda fd: 1), PK(app), PP(lambda p, u: nuestros.add(p))); assert L.suma_iniciar(ctypes.byref(ops)) == 0; L.suma_sale.restype = ctypes.c_bool
def lee():
    while True:
        b = os.read(A, 2048); mio = struct.unpack(">H", b[20:22])[0] in nuestros
        if not L.suma_sale(b, ctypes.c_size_t(len(b)), False, -2 if mio else 10100, None): ida.mete(b)
threading.Thread(target=lee, daemon=True).start()
def baja():
    c = socket.create_connection(("20.0.0.2", 443), 8); c.settimeout(30); t = time.time(); c.sendall(b"b"); h = bytearray()
    while (x := c.recv(1 << 18)): h += x
    c.close(); assert bytes(h) == DATA; return 96 / (time.time() - t)
L.suma_acelera(False); a = baja(); L.suma_acelera(True); b = baja(); ok = b > a * 2 and len(nuestros) == 1
print("  una descarga a 50 ms: %.0f Mbps con la ventana de Android, %.0f Mbps acelerada" % (a, b)); L.suma_acelera(False); baja(); print("TODO BIEN" if ok else "FALLA"); sys.stdout.flush(); os._exit(not ok)
