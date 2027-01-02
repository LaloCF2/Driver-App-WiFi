"""Internet de verdad para el adaptador simulado: pasa UDP y TCP a sockets normales de esta computadora.

Solo se usa en el Android virtual. El TCP reenvia lo que falte, porque la app tira paquetes a proposito
cuando frena a una app, y asi se prueba que eso no rompa las descargas.
"""
import random, select, socket, struct, threading, time
GW = bytes([192, 168, 50, 1]); PASO = 1360

def suma(b):
    b += b"\0" * (len(b) & 1); s = sum(struct.unpack(f">{len(b) // 2}H", b))
    while s >> 16: s = (s & 0xffff) + (s >> 16)
    return ~s & 0xffff

class Salida:
    def __init__(self, mandar): self.mandar = mandar; self.udp = {}; self.tcp = {}; self.l = threading.Lock(); self.portal = False
    def entra(self, src, dst, proto, b):
        if proto == 17: self.en_udp(src, dst, b)
        elif proto == 6: self.en_tcp(src, dst, b)
    def en_udp(self, src, dst, b):
        sp, dp = struct.unpack(">HH", b[:4]); k = (sp, dst, dp); c = self.udp.get(k)
        if dst[0] >= 224 or dst[:2] == b"\xc0\xa8" and not (dst == GW and dp == 53): return
        if c is None:
            c = self.udp[k] = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); c.settimeout(30)
            def lee():
                try:
                    while True: d = c.recv(4096); self.mandar(dst, src, 17, struct.pack(">HHHH", dp, sp, 8 + len(d), 0) + d)
                except OSError: pass
                self.udp.pop(k, None); c.close()
            threading.Thread(target=lee, daemon=True).start()
        try: c.sendto(b[8:], ("8.8.8.8" if dst == GW else "127.0.0.1" if dst == bytes([10, 99, 2, 2]) else socket.inet_ntoa(dst), dp))
        except OSError: pass
    def en_tcp(self, src, dst, b):
        sp, dp, seq, ack, off, fl, win = struct.unpack(">HHIIBBH", b[:16]); k = (sp, dst, dp); c = self.tcp.get(k); d = b[(off >> 4) * 4:]
        if fl & 2 and not fl & 16:
            if c and c.irs == seq: return
            esc = 0; o = b[20:(off >> 4) * 4]; i = 0
            while i < len(o) and o[i]:
                if o[i] == 1: i += 1; continue
                if o[i] == 3: esc = o[i + 2]
                i += max(o[i + 1], 2)
            c = self.tcp[k] = Tcp(self, k, src, seq, esc); threading.Thread(target=c.corre, daemon=True).start(); return
        if c: c.llega(seq, ack, fl, win, d)
        elif not fl & 4: self.seg(src, dst, sp, dp, ack, seq + len(d) + (fl & 1), 0x14, b"")
    def seg(self, src, dst, sp, dp, seq, ack, fl, d, op=b""):
        h = struct.pack(">HHIIBBHHH", dp, sp, seq & 0xffffffff, ack & 0xffffffff, (20 + len(op)) << 2, fl, 65535, 0, 0) + op; x = suma(dst + src + struct.pack(">HH", 6, len(h) + len(d)) + h + d)
        self.mandar(dst, src, 6, h[:16] + struct.pack(">H", x) + h[18:] + d)

class Tcp:
    def __init__(self, s, k, src, irs, esc): self.s, self.k, self.src, self.irs, self.esc = s, k, src, irs, esc; self.rcv = irs + 1 & 0xffffffff; self.iss = random.getrandbits(32); self.una = 0; self.sig = 0; self.buf = bytearray(); self.win = 65535; self.cv = threading.Condition(); self.vivo = True; self.fin = False; self.rep = 0; self.sk = None; self.finrx = False
    def manda(self, off, fl, d=b"", op=b""): self.s.seg(self.src, self.k[1], self.k[0], self.k[2], self.iss + off, self.rcv, fl, d, op)
    def llega(self, seq, ack, fl, win, d):
        with self.cv:
            if fl & 4: self.vivo = False; self.cv.notify_all(); return
            a = ack - self.iss & 0xffffffff; self.win = win << self.esc
            if self.una < a <= max(self.sig, len(self.buf) + max(self.una, 1) + 1): del self.buf[:max(a - 1, 0) - max(self.una - 1, 0)]; self.una = a; self.sig = max(self.sig, a); self.rep = 0
            elif a == self.una and not d and self.sig > self.una: self.rep += 1
            if d or fl & 1:
                if seq == self.rcv and not self.finrx:
                    try:
                        if d: self.sk.sendall(d)
                        self.rcv = self.rcv + len(d) & 0xffffffff
                        if fl & 1: self.finrx = True; self.rcv = self.rcv + 1 & 0xffffffff; self.sk.shutdown(socket.SHUT_WR)
                    except (OSError, AttributeError): self.vivo = False
                self.manda(self.sig, 0x10)
            self.cv.notify_all()
    def corre(self):
        d = (self.k[1], self.k[2])
        if self.s.portal:      # como en una plaza: lo de http lleva a su pagina y lo demas no pasa
            if d[1] != 80: self.manda(0, 0x14); self.s.tcp.pop(self.k, None); return
            d = (bytes([10, 99, 2, 2]), puerta(self.s))
        try: self.sk = socket.create_connection(("127.0.0.1" if d[0] == bytes([10, 99, 2, 2]) else socket.inet_ntoa(d[0]) if d != (GW, 80) else "127.0.0.1", d[1] if d != (GW, 80) else 8096), 8)        # 10.99.2.2 es esta computadora; la página del router, otra de mentira
        except OSError: self.manda(0, 0x14); self.s.tcp.pop(self.k, None); return
        for _ in range(6):
            self.manda(0, 0x12, op=struct.pack(">BBHBBBB", 2, 4, PASO, 1, 3, 3, 0)); 
            with self.cv: self.sig = max(self.sig, 1); self.cv.wait_for(lambda: self.una >= 1 or not self.vivo, .8)
            if self.una >= 1 or not self.vivo: break
        threading.Thread(target=self.lee, daemon=True).start(); t = time.time(); cw = 20 * PASO; ult = 0; otra = rec = 0        # otra: el ultimo pedazo repetido; rec: hasta donde se habia mandado cuando falto algo
        while self.vivo:
            with self.cv:
                hay = len(self.buf) + max(self.una, 1); tope = min(self.una + min(self.win, cw), hay)
                if self.una != ult: ult = self.una; t = time.time(); cw = min(cw + PASO, 400_000)
                hueco = self.sig > self.una and otra != self.una and (self.rep >= 3 or self.una < rec)
                if hueco: rec = max(rec, self.sig) if self.una >= rec else rec; otra = self.una; self.rep = 0; t = time.time(); en = max(self.una, 1); d = bytes(self.buf[:PASO])
                elif self.sig > self.una and time.time() - t > .25: self.sig = max(self.una, 1); self.rep = 0; t = time.time(); cw = max(cw // 2, 10 * PASO); tope = min(self.una + cw, hay)
                if hueco: pass
                elif self.sig < tope: o = self.sig - max(self.una, 1); d = bytes(self.buf[o:o + min(PASO, tope - self.sig)]); en = self.sig; self.sig += len(d)
                elif self.fin and self.una >= hay: break
                else: self.cv.wait(.1); continue
            self.manda(en, 0x18, d)
        if self.vivo:
            for _ in range(5):
                self.manda(self.sig, 0x11); q = self.sig + 1
                with self.cv:
                    self.sig, viejo = q, self.sig; ok = self.cv.wait_for(lambda: self.una >= q or not self.vivo, .6)
                    if ok: break
                    self.sig = viejo
            fin = time.time() + 15
            while self.vivo and not self.finrx and time.time() < fin:
                with self.cv: self.cv.wait(.5)
        self.vivo = False; self.sk.close(); time.sleep(1)
        if self.s.tcp.get(self.k) is self: self.s.tcp.pop(self.k, None)
    def lee(self):
        try:
            while self.vivo:
                with self.cv: self.cv.wait_for(lambda: len(self.buf) < 600_000 or not self.vivo, 1); lleno = len(self.buf) >= 600_000
                if lleno: continue
                if not select.select([self.sk], [], [], 1)[0]: continue
                d = self.sk.recv(65536)
                if not d: break
                with self.cv: self.buf += d; self.cv.notify_all()
        except (OSError, ValueError): pass
        with self.cv: self.fin = True; self.cv.notify_all()

PUERTA = []
def puerta(s):
    """La pagina de una red publica: hasta tocar Entrar, todo lleva ahi"""
    if PUERTA: return PUERTA[0]
    import http.server
    class P(http.server.BaseHTTPRequestHandler):
        def log_message(self, *a): pass
        def do_GET(self):
            if self.path == "/entrar": s.portal = False; b = b"<h1>Listo</h1>"; self.send_response(200)
            elif self.path == "/hola": b = b"<meta name=viewport content='width=device-width'><h1>Plaza de prueba</h1><a href=/entrar style='display:block;padding:80px;font-size:40px;background:#cde'>Entrar</a>"; self.send_response(200)
            else: b = b""; self.send_response(302); self.send_header("Location", "http://192.168.50.1/hola")
            self.send_header("Content-Type", "text/html"); self.send_header("Content-Length", str(len(b))); self.send_header("Connection", "close"); self.end_headers(); self.wfile.write(b)
    h = http.server.ThreadingHTTPServer(("127.0.0.1", 0), P); threading.Thread(target=h.serve_forever, daemon=True).start(); PUERTA.append(h.server_port); return h.server_port
