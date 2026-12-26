"""El otro aparato, en Python: comprueba que el cifrado y los mensajes de Pareja.kt los entienda alguien que no es la app."""
import hashlib, json, os, socket, struct, zlib
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
def llave(codigo): return hashlib.pbkdf2_hmac("sha256", codigo.encode(), b"wifidriver-pareja", 120_000, 32)
def _todo(s, n):
    b = b""
    while len(b) < n:
        x = s.recv(n - len(b))
        if not x: raise EOFError("colgó")
        b += x
    return b
def pide(k, q, tipo=1, puerto=47815, reto_falso=False):
    with socket.create_connection(("127.0.0.1", puerto), 5) as s:
        s.settimeout(40); s.sendall(bytes([tipo])); reto = _todo(s, 16)
        if reto_falso: reto = bytes(16)
        iv = os.urandom(12); m = iv + AESGCM(k).encrypt(iv, zlib.compress(json.dumps(q).encode()), b"WFDP1" + reto + b"\2\0"); s.sendall(struct.pack(">I", len(m)) + m)
        n = struct.unpack(">I", _todo(s, 4))[0]; b = _todo(s, n); return json.loads(zlib.decompress(AESGCM(k).decrypt(b[:12], b[12:], b"WFDP1" + reto + b"\1\0")))
