# WiFi Driver

App de Android que hace funcionar adaptadores Wi-Fi USB con chip **AIC8800DC, DW o FC** (los "WiFi 6 AX300 Driver Free") en teléfonos y tablets, **sin root**.

El driver corre dentro de la app: habla con el adaptador por USB, le carga el firmware, se conecta a la red y le pasa el internet al teléfono con la interfaz de VPN de Android.

**Estado: 0.6.0.** Funciona con un adaptador AIC8800FC real en un Galaxy S24. Si el chip se traba, la app lo reinicia y se vuelve a conectar sola.

## Qué puede y qué no

- Redes WPA2 (y WPA2/WPA3 mixtas) y abiertas, con IPv4.
- Todavía no: redes solo WPA3, redes de empresa, compartir como punto de acceso, IPv6.
- No aparece en el menú de Wi-Fi de Android y no convive con otra VPN.

## Herramientas

Prueba de velocidad (servidores públicos de [LibreSpeed](https://librespeed.org)), ping en vivo, ping por zonas para juegos, analizador de canales, señal en vivo, información completa del enlace, equipos en la red, comparador de DNS, ruta, datos usados por día, bloqueo de anuncios por lista, tráfico por app (cortar, frenar o dejar sin internet) y un afinador que mide los ajustes de radio y deja los mejores. El dibujo de inicio se puede ver plano o en 3D. En Ajustes: ancho de canal, generación, potencia, ahorro de energía, prioridad para juegos, DNS, MTU, apps que no usan el adaptador y copia cifrada de contraseñas.

## Cómo está hecho

| Carpeta | Qué hay |
|---|---|
| `app/src/main/cpp/vendor` | Partes del driver de Linux, sin cambios |
| `app/src/main/cpp/shim` | Cabeceras que imitan al kernel para que ese código compile |
| `app/src/main/cpp` | Lo propio: transporte USB, saludo WPA2, DHCP, ARP y el puente con la app |
| `app/src/main/assets/fw` | Firmware del fabricante (AICSemi) |
| `app/src/main/assets/oui.txt` | Fabricantes por dirección MAC: datos públicos de la IEEE, tomados del paquete `oui-data` (BSD-2-Clause) |
| `app/src/main/assets/anuncios.txt` | Sitios de anuncios: lista unificada de [Steven Black](https://github.com/StevenBlack/hosts) (MIT) |
| `pruebas` | Adaptador simulado y pruebas. `pruebas/correr.sh` las corre en una PC con Linux |

## Licencia y créditos

GPL-2.0 (ver `LICENSE`). Usa código de [radxa-pkg/aic8800](https://github.com/radxa-pkg/aic8800), driver de AICSemi y RivieraWaves, con sus arreglos de la comunidad. El archivo `fmacfw_patch_8800dc.bin` viene de [shenmintao/aic8800dc](https://github.com/shenmintao/aic8800dc). El firmware es propiedad de AICSemi y se incluye tal como lo reparten esos proyectos.
