# Network Speed para Android y Android TV

Una sola app (un solo APK) para teléfonos y Android TV / Google TV, que se puede usar entera con el control remoto. Identificador: `com.networkspeed.net`. Requiere Android 10 (API 29) o superior.

La prueba usa el motor y el medidor de [SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test) (licencia MIT). Dentro de la app, la página original queda oculta y encima se dibuja la interfaz de la app, igual en TV y teléfono (solo cambia la distribución según la orientación): descarga, medidor original y carga; debajo, ping, jitter y las calidades de video (SD, HD, FHD, 2K, 4K y 8K, que se encienden según la descarga). No se ve el logo ni el nombre de OpenSpeedTest, y sus créditos (el pie de la página original) se muestran en la pestaña Acerca de. "OpenSpeedTest" es una marca de sus autores.

## Qué hace

Cuatro pestañas: en el teléfono, en una barra abajo (en Acerca de se quita el logo de arriba, porque ya está en la página, y la pestaña usa ese espacio); en la TV, en una barra arriba con el logo a la derecha. En la TV, al cambiar de pestaña el contenido se desliza a la izquierda o a la derecha, como indica la guía de pestañas de Android TV.

| Pestaña | Para qué sirve |
| --- | --- |
| **Internet** | Mide la velocidad de internet con la misma interfaz y el mismo motor de OpenSpeedTest. El repositorio solo trae la versión para red local, así que la app sirve esa misma web desde el APK y la apunta a los servidores públicos de `speed.cloudflare.com`. |
| **Servidor** | El teléfono o TV sirve la prueba en `http://IP:8080` (máximo 48 conexiones a la vez). Funciona como servicio con notificación: sigue activo aunque cambies de pestaña o salgas de la app, y se apaga solo tras 15 minutos sin actividad. |
| **Dispositivos** | Mide contra otro equipo de la red, con la misma interfaz que la pestaña Internet (la página siempre es la del APK; solo las mediciones van al servidor). Muestra una sola lista de servidores disponibles: los que anuncia esta app (mDNS) y los usados antes que siguen respondiendo (se guardan los últimos 5), cada uno una vez y con su nombre. El propio dispositivo nunca aparece. También se puede escribir la dirección de un servidor Docker/NGINX (`192.168.1.10:3000`). |
| **Acerca de** | Versión de la app, créditos de OpenSpeedTest, licencia MIT de OpenSpeedTest (se puede leer completa), aviso sobre los servidores de Cloudflare y privacidad. |

La app usa la fuente del sistema (Google Sans Flex, Google Sans Text o Google Sans si el dispositivo la trae; si no, Roboto o la que eligió el usuario) y, desde Android 12, los colores del sistema (Material You). En Android 10 y 11 usa su propia paleta azul.

En el teléfono, el botón de la esquina superior izquierda (debajo del logo) cambia el tema en este orden: automático (el del sistema), claro y oscuro. La elección se guarda. La TV siempre usa el tema oscuro. Los colores del tema claro están en `values-notnight/` y `values-notnight-v31/`.

En las dos pruebas, en el centro del medidor hay un botón redondo que dice "Iniciar prueba", "Detener prueba" mientras corre y "Repetir prueba" al terminar (la velocidad en vivo se ve a los lados). Debajo de las calidades se indica el servidor (o el aviso si falló la conexión). Si se sale de la app o se cambia de pestaña, una prueba en curso se detiene.

La web (`web/index.html` + `web/assets/`) se copia al APK al compilar, así que no hay archivos duplicados. La misma carpeta `web/` sirve para montar OpenSpeedTest en NGINX o Docker sin la app (ver su [README original](web/README.md)).

### Control remoto

- En la TV, la pestaña que tiene el control es la que queda abierta: Izquierda/Derecha en la barra cambian de pestaña (sin dar la vuelta en los extremos). Abajo (u OK) entra en el contenido y Arriba, desde el borde superior del contenido, vuelve a la barra.
- Las dos pruebas (Internet y Dispositivos) se manejan igual: **OK** hace lo que dice el botón (iniciar, detener o repetir), **Play/Pausa** repite, **Arriba** va a la barra y **Abajo** a "Cambiar servidor" (prueba local).
- Prueba de velocidad: el medidor y los datos van centrados en todo el alto disponible (en el teléfono, entre el logo y la barra de pestañas; en la TV, entre la barra de pestañas y el borde inferior), con el mismo tamaño en Internet y Dispositivos. En la prueba local, "Cambiar servidor" va encima de la página, en el borde de abajo: centrado con el teléfono en vertical y en la esquina inferior derecha en horizontal (teléfono girado o TV).
- Prueba local en la TV: Abajo desde la pestaña llega al botón "Iniciar prueba"; **Abajo** o **Derecha** pasan a "Cambiar servidor". Desde ahí, Arriba o Izquierda vuelven a "Iniciar prueba" y Atrás sube a la pestaña.
- Prueba local: cada 3 segundos se comprueba si el servidor responde. Si deja de responder dos veces seguidas, la prueba se cierra y se vuelve a la lista de servidores.
- **Atrás**: con una prueba en curso, primero la detiene. En TV, desde el contenido (también desde "Cambiar servidor") vuelve a la pestaña de la barra; desde la barra, a la pestaña Internet, y desde Internet sale de la app. En el teléfono cierra la prueba local, después va a la pestaña Internet y después sale.
- Abajo, Izquierda y Derecha no sacan el foco del contenido al llegar a un borde.
- Cuadro de la dirección (TV): se selecciona sin escribir; **OK** abre el teclado, **Atrás** lo cierra y **Derecha** va a "Medir".
- En la lista de servidores, una pulsación larga de **OK** quita un servidor guardado.

## Estructura

```
Source-Code/
  app/src/main/java/com/networkspeed/net/
    MainActivity.kt      pestañas, márgenes de cámara/barras, teclas del remoto
    NavBar.kt            barra de pestañas (abajo en el teléfono, arriba con píldora deslizante en la TV)
    Tabs.kt              pestañas Internet, Servidor y Dispositivos
    AboutTab.kt          pestaña Acerca de (versión, licencias, créditos)
    AppTheme.kt          tema del teléfono: automático, claro u oscuro
    AppFont.kt           fuente del sistema (Google Sans si el dispositivo la trae)
    PageColors.kt        colores de la app aplicados a la página de OpenSpeedTest
    InternetTest.kt      web del APK, servidores de Cloudflare, ajustes de la página y del medidor
    ServerService.kt     modo servidor en primer plano (notificación, WifiLock)
    SpeedTestView.kt     la prueba de velocidad (misma vista para internet y red local)
    SpeedTestServer.kt   servidor HTTP/1.1 propio: /, /downloading, /upload, CORS
    Discovery.kt         anuncio y búsqueda mDNS (NsdManager)
    Util.kt              utilidades y servidores recientes
  app/src/main/res/layout/             interfaz de teléfono
  app/src/main/res/layout-television/  interfaz de TV
  app/src/test/...                     pruebas JUnit (corren en el PC)
  web/                                 la web original de OpenSpeedTest (index.html, assets/, downloading, upload)
```

## Compilar

Requisitos: Android SDK 36 y un JDK 17 o 21. (El JBR 25 de Android Studio no sirve para Gradle 8.14.)

```powershell
cd Source-Code
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\jbr-21.0.11"
.\gradlew assembleDebug          # deja el APK en Releases\Debug Releases\
.\gradlew testDebugUnitTest      # pruebas
```

La versión debug se llama "Network Speed Debug" y usa el paquete `com.networkspeed.net.debug`, así que se puede instalar junto a la versión release.

`.\gradlew assembleRelease` deja el APK firmado en `Releases\APK Releases\`. Para firmarlo hace falta un archivo `Source-Code/keystore.properties` (no se sube a git) con los datos de tu keystore:

```properties
storeFile=C:/ruta/a/network-speed-release.jks
storePassword=...
keyAlias=network-speed
keyPassword=...
```

Sin ese archivo, `assembleRelease` se detiene con un aviso. Guarda la keystore y sus contraseñas en un lugar seguro: Google Play exige la misma clave para todas las actualizaciones. Los APK se llaman `NetworkSpeed-<versión>-debug.apk` / `-release.apk`. Las imágenes del logo (ícono, banner de TV e imagen para la ficha de Google Play) están en `Imagenes/`, en la raíz del repositorio.

También se puede abrir la carpeta `Source-Code/` directamente en Android Studio.

## Limitaciones conocidas

- La pestaña Internet depende de los endpoints públicos de Cloudflare (`/__down` y `/__up`). Si cambian, hay que ajustar `InternetTest.kt`.
- Los resultados en un navegador o WebView son aproximados. OpenSpeedTest aplica una compensación del 4 %.
