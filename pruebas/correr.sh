#!/bin/sh
# Compila el motor para esta computadora y lo prueba contra el adaptador simulado.
set -e
cd "$(dirname "$0")"; C=../app/src/main/cpp; O=$(mktemp -d); trap 'rm -rf "$O"' EXIT
CC=${CC:-gcc}; F="-std=gnu11 -g -O1 -Wall -Wextra -Wno-unused-parameter -Wno-unused-function -Wno-unused-variable -Wno-unused-but-set-variable -Wno-sign-compare -I$C/shim -I$C/vendor -I$C ${SAN--fsanitize=address,undefined}"
$CC $F arnes.c $C/ap.c $C/drv.c $C/nat.c $C/net.c $C/net6.c $C/sae.c $C/wpa.c $C/crypto.c $C/vendor/*.c -lpthread -o "$O/arnes"
printf '#include "rx_hdr_extract.h"\n#include <stdio.h>\nint main(void){printf("%%zu %%zu",sizeof(struct rx_vector_1),sizeof(((struct rx_vector_1*)0)->he));}' > "$O/t.c"
$CC -I$C/shim -I$C/vendor "$O/t.c" -o "$O/t" 2>/dev/null; V=$("$O/t")
bad=0
gcc -O2 -shared -fPIC -I$C $C/wg.c $C/noise.c -lpthread -o "$O/wg.so"; echo "=== wireguard"; python3 -c "import cryptography.hazmat.primitives.asymmetric.x25519" 2>/dev/null && { timeout 200 python3 wg.py "$O/wg.so" || bad=1; }
echo "=== wpa3"; $CC $F sae.c $C/sae.c $C/crypto.c -o "$O/sae" && "$O/sae" || bad=1
echo "=== filtro"; $CC $F filtro.c $C/filtro.c $C/casa.c $C/mal.c $C/wg.c $C/noise.c $C/net.c -lpthread -o "$O/filtro" && "$O/filtro" ../app/src/main/assets/anuncios.txt || bad=1
echo "=== extra"; $CC $F extra.c $C/filtro.c $C/casa.c $C/mal.c $C/wg.c $C/noise.c $C/net.c -lpthread -o "$O/extra" && "$O/extra" || bad=1
echo "=== envio"; $CC $F -w fila.c -lpthread -o "$O/fila" && timeout 90 "$O/fila" || bad=1
echo "=== traductor"; $CC $F nat.c $C/nat.c -lpthread -o "$O/nat" && "$O/nat" || bad=1
echo "=== prioridad"; $CC $F -w prioridad.c $C/net.c $C/wpa.c $C/crypto.c -lpthread -o "$O/prioridad" && "$O/prioridad" || bad=1
if [ "$(id -u)" = 0 ] && [ -w /dev/net/tun ]; then      # necesitan redes propias
  gcc -O2 -shared -fPIC -I$C $C/suma.c -lpthread -o "$O/suma.so"; for t in suma acelera dos; do echo "=== $t"; timeout 150 python3 $t.py "$O/suma.so" || bad=1; done
fi
for caso in "u02 normal" "h arranque" "u01 arranque" "u02 presenta" "u02 trabado" "u02 examen" "mudo mudo"; do
  set -- $caso; echo "=== chip $1, prueba $2"
  python3 chip_simulado.py "$O/s" ../app/src/main/assets/fw $C/vendor/lmac_msg.h $1 $V & P=$!
  for i in 1 2 3 4 5 6 7 8 9 10; do [ -S "$O/s" ] && break; sleep .3; done
  timeout 180 "$O/arnes" "$O/s" ../app/src/main/assets/fw $2 || bad=1
  wait $P || bad=1; rm -f "$O/s"
done
[ $bad = 0 ] && echo "PRUEBAS: TODO BIEN" || { echo "PRUEBAS: HAY FALLAS"; exit 1; }
