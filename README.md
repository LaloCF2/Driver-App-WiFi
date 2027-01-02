# WiFi Driver

App de Android que hace funcionar adaptadores Wi-Fi USB con chip **AIC8800DC, DW o FC** (los "WiFi 6 AX300 Driver Free") en teléfonos y tablets, **sin root**.

El driver corre dentro de la app: habla con el adaptador por USB, le carga el firmware, se conecta a la red y le pasa el internet al teléfono con la interfaz de VPN de Android.

**Estado: 1.0.0-10.** Funciona con un adaptador AIC8800FC real en un Galaxy S24. Si el chip se traba, la app lo reinicia y se vuelve a conectar sola.

## Qué puede y qué no

- Redes WPA2, WPA3 (SAE con P-256) y abiertas, con IPv4 e IPv6.
- 20 y 40 MHz. El ancho lo decide el router; la app explica por qué va en uno u otro.
- También crea su propia red WPA2 (hasta 8 aparatos). Conectado a un módem **recibe y reparte a la vez** en el mismo canal, y lo que sale es el internet del adaptador, el del teléfono o los dos. Con una sola antena eso parte la velocidad más o menos a la mitad. Falta probarlo en más adaptadores.
- Todavía no: redes de empresa. El adaptador no tiene chip de celular: los datos móviles siempre son los del teléfono.
- No aparece en el menú de Wi-Fi de Android y no convive con otra VPN abierta al mismo tiempo. Lo que sí hace es conectarse ella misma a Proton, o a cualquiera que use WireGuard, con el archivo que dan (`wg.c`, `noise.c`).

## Herramientas

Prueba de velocidad (servidores públicos de [LibreSpeed](https://librespeed.org)), ping en vivo, ping por zonas para juegos, analizador de canales, señal en vivo, información completa del enlace, equipos en la red, comparador de DNS, ruta, datos usados por día, bloqueo de anuncios por lista, tráfico por app (cortar, frenar o dejar sin internet) y un afinador que mide los ajustes de radio y deja los mejores. El dibujo de inicio se puede ver plano o en 3D.

Para el módem: una caja negra anota cada minuto la velocidad, el ping, el canal y cuánto lleva encendido; avisa cuando va mucho más rápido de lo normal y pregunta antes de tocar algo. «¿Por qué cambió la velocidad?» revisa siete lugares, uno por toque. Encuentra causas, no quita límites de la compañía. También lleva la cuenta del paquete de datos y hace un reporte en PDF.

«¿Dónde pongo el módem?» arma un mapa en 3D de la casa mientras caminas con el teléfono (pasos, brújula y giroscopio) y marca el mejor lugar. El radar gira contigo y apunta hacia donde llega más fuerte el internet. Las dos cosas son aproximadas: las paredes desvían la señal. También: batería y señal del módem cuando él las dice, calendario de velocidad y cinco dibujos de módem en 3D, detectados o a mano.

Las apps frenadas o sin internet se guardan **por cada red** y se aplican solas al cambiar, con el adaptador o sin él. Hay reglas de «si pasa esto, haz esto» y un aviso si una app gasta mucho más de lo normal. «Que agarre lo mejor» escoge entre router y repetidor si tienen el mismo nombre, afina la radio de madrugada y agranda la ventana de las descargas cuando Android la deja chica.

Descargas en partes según lo que pesa el archivo, con pausa y a buena hora (enlaces directos a archivos, no videos de otras apps). Un enlace compartido desde otra app empieza solo, y hay un **navegador ligero** (el motor web de Android) que baja con la sesión de la página. Además: buscador de herramientas, QR de la red, antes y después, perfil por red, tablero grande, modo reposo para la tablet y un cielo en 3D según la hora.

Lo que hace sola: nota cuándo juegas y hace que lo demás ceda, deja libre un poco del internet para que el ping no suba, baja la potencia si el chip se calienta, cambia de DNS o vuelve a entrar si algo falla, y anota todo en un diario. También hay perfiles de un toque, horarios por app, a dónde se conecta cada una, listas de sitios peligrosos, apuestas y adultos, bloqueo sin el adaptador, comparación entre adaptador, Wi-Fi y datos, suma de dos internet (en prueba), mapa de señal, radar en 3D, horas buenas y malas, y una tarjeta de la semana para compartir.
 Lo nuevo de la 1.0.0: repetidor, internet de respaldo y escoger entre el adaptador y los datos móviles; radar limpio con los aparatos acercándose y alejándose, también por Bluetooth; la señal pintada encima de la cámara; mapas guardados por módem y por piso (barómetro), con comparación de antes y después; entrar con un código QR y a redes de plazas y hoteles; enlazar el teléfono con la tablet para que tengan lo mismo y manejar uno desde el otro; calificación del día, aviso de redes falsas y de cambios en el router; un globo 3D con los países con los que hablas, tu día como ciudad, clima real en el cielo y el módem con tus colores. Las herramientas están en diez grupos.

La red de invitados lleva una contraseña que se vence sola y solo deja ver internet. A cada visita se le puede poner un tope de velocidad o de megas al día. «¿Por qué brinca el ping?» mide al módem y a internet en el mismo instante y dice si el brinco es del Wi-Fi, de una descarga, del módem que se duerme o de la compañía; el **ping parejo** manda un paquete diminuto para que el módem no apague su antena entre uno y otro.

El radar se calibra poniendo un aparato a un metro, junta lo que oyen el adaptador, el Wi-Fi y el Bluetooth del teléfono, y con la tablet enlazada ve a los mismos aparatos desde dos lugares. También: copia completa cifrada, punto de regreso, récords, inicio que se acomoda, seis iconos, cuánta pila gasta el adaptador y un aviso si el ahorro de batería puede cerrar la app.

«¿Por qué va lento?» revisa en un minuto todo el camino, del teléfono a los sitios, y dice quién tiene la culpa y qué hacer. El historial dibuja velocidad, ping y señal por hora, día, semana y mes. El tablero enseña hasta 18 datos y **graba** sesiones segundo por segundo, a mano o solas cuando una app descarga fuerte. Cada grabación, prueba y diagnóstico queda en un archivo: se comparten como texto, tabla o ZIP, van en la copia completa y hay una copia diaria en Descargas.

**Proton por lugar** pone un servidor en casa, otro en la red de un conocido y otro en la calle; se guía por la red y, si se le da permiso, por la ubicación, que no sale del teléfono. Con la VPN puesta hay **cambio sin cortes**: la misma sesión pasa del adaptador al Wi-Fi o los datos del teléfono. También puede mandar cada app por otro servidor, repartir la VPN con el repetidor y pedir un puerto (NAT-PMP) para que alguien entre a un servidor de este teléfono.

**Por los dos lados** manda cada paquete del juego por el adaptador y por el teléfono, con el mismo número: el servidor de la VPN se queda con el primero, tira el repetido y contesta por donde llegó. Va junto con un **presupuesto de datos** al día. La puerta tiene **portero** (quién entra, de qué país, cerrar a uno, horario) e **invitación** de Minecraft con QR. **Entrar a tu casa** abre desde la calle las páginas de la red de casa, a través del otro aparato enlazado: va cifrado entre los dos, solo TCP, y la dirección se deja cifrada en ntfy.sh (se puede apagar).

Para jugar: **Mis partidas** apunta el ping y a qué minuto y por qué brincó, **El mejor camino** compara ir directo contra cada servidor de la VPN, y **¿Alcanza para esto?** mide y dice en qué calidad. **Quién entra y a qué hora** dibuja el día de cada aparato (apagado de fábrica, solo en la propia casa, ocho días). El **Doctor** mira 20 segundos a un aparato del Repetidor. Hay **widgets** y **Pregúntale a la app**, que contesta con reglas y con lo ya medido, sin mandar nada fuera.

Cuando se usan dos internet **cooperan**: la app siente cuándo se llena cada lado, manda lo nuevo al que tiene lugar y frena un poco lo pesado. Dos redes que salen por la misma línea no pueden dar más que esa línea.

El **Laboratorio** trae sentir movimiento con la señal del propio módem (pistas, no pruebas), los últimos cinco minutos segundo por segundo, el expediente de una app, capturas para Wireshark, mal internet a propósito, oír el ping, nombres para la casa y memoria de direcciones. Todo se prende y se apaga.

El **Examen del chip** le hace 16 preguntas que solo leen y dice cuáles contesta, qué funciones anuncia y cuáles usa la app. Si una pregunta lo traba, la app lo reinicia y no la repite. También descarga y sube algo (hasta 40 MB, se puede apagar) para medir velocidad, ping, señal y cuántos envíos llegan. Cada prueba lleva el aparato y si fue con o sin cable: se guarda o se repite, se comparan todas y se mandan en un solo archivo. Con el otro aparato enlazado se pasan solas.

El **Enlace en vivo** dibuja los paquetes entre el adaptador y el módem: a qué velocidad van de ida y de vuelta y cuántos llegan a la primera.

**Sumar dos internet** usa a la vez el adaptador y el Wi-Fi del teléfono, en dos redes o en la misma. Cada conexión nueva va por el lado que tenga lugar (`cpp/suma.c`); una sola conexión no se puede partir. Suman todas las apps menos los bancos, o solo las escogidas, y mientras tanto dejan de usar QUIC e IPv6. En "Wi-Fi" las apps van directo por el teléfono y el adaptador las cubre si se queda sin internet. "¿Me conviene sumar?" mide el adaptador, el Wi-Fi y los dos juntos, y dice qué lo frena: compara la dirección con que sale cada lado y mide si la fila se hace en el Wi-Fi o después del módem. `pruebas/dos.py` comprueba con dos internet simulados que sí se suman.

**Tu tope de verdad** descarga 30 segundos con 8 conexiones de varios servidores y da el promedio y lo más alto. **El mejor lugar** mide cuánto rinde el enlace en cada sitio, no solo la señal. **Salud del adaptador** compara los exámenes con el tiempo. Cada minuto con tráfico se anota cómo va el enlace, y si se pone malo tres veces seguidas, avisa.

Lo que el adaptador conectado no da (por ejemplo la temperatura) no se enseña; si otro sí lo da, aparece solo. Las herramientas parecidas comparten botón y se cambian con pestañas; el buscador las sigue encontrando una por una.

Mientras graba se puede **marcar un momento** («se trabó»), y sale numerado en la gráfica. Dos investigaciones se pueden poner **frente a frente**, encimadas desde su arranque. «¿Cuánto va a tardar?» calcula una descarga con la velocidad que de verdad ha dado esa red. Al tocar un aviso se abre la herramienta que lo resuelve.

En el repetidor un aparato puede ir primero: mientras usa la red, los demás se reparten lo que se les deje. También: alcance en metros, concentración, avisos con horas de silencio, ajustes para casas de visita, pasar la configuración con códigos QR sin internet, glosario y temas propios.

El radar solo mide qué tan fuerte llega la señal de los aparatos de tu propia red y los anuncios Bluetooth de alrededor. No lee lo que mandan ni guarda por dónde anduvo nadie, y las distancias son aproximadas.

En Ajustes: ancho de canal, generación, potencia, ahorro de energía, prioridad para juegos, DNS, MTU, apps que no usan el adaptador y copia cifrada de contraseñas.
- **Cómo te ve la red**: añadir una red oculta, IP fija o automática, otra MAC (al azar, distinta cada vez o escrita), nombre del equipo, y pedir otra IP cada cierto tiempo. **¿Qué ven de mí?** dice tu IP de afuera, el país y quién resuelve tus páginas.
- **Proton y otras VPN**: varios servidores guardados, cambio de servidor solo, y «Nada sale sin ella» si se quiere. **Apps que no te dejan entrar** busca quién bloquea los anuncios.

## Cómo está hecho

| Carpeta | Qué hay |
|---|---|
| `app/src/main/cpp/vendor` | Partes del driver de Linux, sin cambios |
| `app/src/main/cpp/shim` | Cabeceras que imitan al kernel para que ese código compile |
| `app/src/main/cpp` | Lo propio: transporte USB, saludo WPA2 y WPA3, DHCP, ARP, IPv6, filtro y el puente con la app |
| `app/src/main/assets/fw` | Firmware del fabricante (AICSemi) |
| `app/src/main/assets/oui.txt` | Fabricantes por dirección MAC: datos públicos de la IEEE, tomados del paquete `oui-data` (BSD-2-Clause) |
| `app/src/main/assets/ip.bin` | País de cada dirección: [ip-location-db](https://github.com/sapics/ip-location-db) `geo-whois-asn-country` (CC0) |
| `app/src/main/assets/mundo.bin`, `paises.txt` | Mapa del globo, hecho con `world-atlas` (ISC), datos de Natural Earth |
| `app/src/main/assets/anuncios.txt` | Sitios de anuncios: lista unificada de [Steven Black](https://github.com/StevenBlack/hosts) (MIT) |
| Listas opcionales (se descargan al prenderlas) | Peligrosos: [Dandelion Sprout](https://github.com/DandelionSprout/adfilt) y [DurableNapkin](https://github.com/durablenapkin/scamblocklist). Apuestas y adultos: Steven Black |
| `pruebas` | Adaptador simulado y pruebas. `pruebas/correr.sh` las corre en una PC con Linux |

## Licencia y créditos

Los códigos QR se leen con [ZXing](https://github.com/zxing/zxing) (Apache 2.0). El clima, si se prende, viene de [Open-Meteo](https://open-meteo.com) (CC BY 4.0).

GPL-2.0 (ver `LICENSE`). Usa código de [radxa-pkg/aic8800](https://github.com/radxa-pkg/aic8800), driver de AICSemi y RivieraWaves, con sus arreglos de la comunidad. El archivo `fmacfw_patch_8800dc.bin` viene de [shenmintao/aic8800dc](https://github.com/shenmintao/aic8800dc). El firmware es propiedad de AICSemi y se incluye tal como lo reparten esos proyectos.
