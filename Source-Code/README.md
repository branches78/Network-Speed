# Network Speed para Android y Android TV

Una sola app (un solo APK) para teléfonos y Android TV / Google TV, que se puede usar entera con el control remoto. Identificador: `com.networkspeed.net`. Requiere Android 10 (API 29) o superior.

La prueba usa el motor y la interfaz web de [SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test) (licencia MIT). Dentro de la app, el medidor no muestra el logo ni el nombre de OpenSpeedTest (se ve su escala desde el inicio), y el pie de la prueba conserva los créditos de OpenSpeedTest. "OpenSpeedTest" es una marca de sus autores.

## Qué hace

Tres pestañas (abajo en el teléfono; en un riel lateral en la TV):

| Pestaña | Para qué sirve |
| --- | --- |
| **Internet** | Mide la velocidad de internet con la misma interfaz y el mismo motor de OpenSpeedTest. El repositorio solo trae la versión para red local, así que la app sirve esa misma web desde el APK y la apunta a los servidores públicos de `speed.cloudflare.com`. |
| **Servidor** | El teléfono o TV sirve la prueba en `http://IP:8080` (máximo 48 conexiones a la vez). Funciona como servicio con notificación: sigue activo aunque cambies de pestaña o salgas de la app, y se apaga solo tras 15 minutos sin actividad. |
| **Dispositivos** | Mide contra otro equipo de la red, con la misma interfaz que la pestaña Internet (la página siempre es la del APK; solo las mediciones van al servidor). Muestra una sola lista de servidores disponibles: los que anuncia esta app (mDNS) y los usados antes que siguen respondiendo (se guardan los últimos 5), cada uno una vez y con su nombre. El propio dispositivo nunca aparece. También se puede escribir la dirección de un servidor Docker/NGINX (`192.168.1.10:3000`). |

En las dos pruebas, un mismo botón bajo el medidor cambia de "Iniciar prueba" a "Detener prueba" y, al terminar, a "Repetir prueba". Debajo de la tarjeta de ping se indica el servidor, y abajo se muestran los créditos de OpenSpeedTest (en el idioma de la app). Si se sale de la app o se cambia de pestaña, una prueba en curso se detiene.

La web (`web/index.html` + `web/assets/`) se copia al APK al compilar, así que no hay archivos duplicados. La misma carpeta `web/` sirve para montar OpenSpeedTest en NGINX o Docker sin la app (ver su [README original](web/README.md)).

### Control remoto

- En la TV, moverse por el riel cambia de pestaña. Derecha (u OK) entra en el contenido e Izquierda vuelve al riel.
- El riel no da la vuelta: en la primera pestaña Arriba se queda ahí y en la última Abajo también.
- Las dos pruebas (Internet y Dispositivos) se manejan igual: **OK** hace lo que dice el botón (iniciar, detener o repetir), **Play/Pausa** repite, **Arriba** va a "Cambiar servidor" (prueba local) e **Izquierda** vuelve al riel.
- **Atrás**: con una prueba en curso, primero la detiene. En TV, desde el contenido vuelve al botón de la pestaña y, desde ahí, sale de la app. En el teléfono cierra la prueba local, después va a la pestaña Internet y después sale.
- Arriba/Abajo no sacan el foco del contenido hacia el riel al llegar al borde superior o inferior.
- Cuadro de la dirección (TV): se selecciona sin escribir; **OK** abre el teclado, **Atrás** lo cierra y **Derecha** va a "Medir".
- En la lista de servidores, una pulsación larga de **OK** quita un servidor guardado.

## Estructura

```
Source-Code/
  app/src/main/java/com/networkspeed/net/
    MainActivity.kt      pestañas, márgenes de cámara/barras, teclas del remoto
    Tabs.kt              las tres pestañas (Internet, Servidor, Dispositivos)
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
