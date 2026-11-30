<p align="center">
  <img src="Imagenes/network_speed_feature_graphic_1024x500.png" alt="Network Speed" width="640">
</p>

# Network Speed

App de prueba de velocidad para **teléfonos Android** y **Android TV / Google TV**. Un solo APK para los dos, que en la TV se maneja entero con el control remoto.

Mide la velocidad de tu conexión a internet y también la de tu red local, entre dos equipos de tu casa u oficina, para saber si el cuello de botella está en internet o en el WiFi.

## Qué hace

La app tiene tres pestañas: abajo en el teléfono y en un menú lateral en la TV.

| Pestaña | Para qué sirve |
| --- | --- |
| **Internet** | Mide descarga, subida, ping y jitter contra los servidores de Cloudflare. |
| **Servidor** | Convierte el teléfono o la TV en un servidor de pruebas para tu red local. Otros equipos miden contra él desde la app o desde cualquier navegador (`http://IP:8080`). Sigue activo en segundo plano y se apaga solo tras 15 minutos sin actividad. |
| **Dispositivos** | Mide la velocidad entre este equipo y otro de la red. Encuentra solos los servidores de Network Speed de la red y recuerda los últimos usados. También acepta la dirección de un servidor OpenSpeedTest en Docker o NGINX (por ejemplo, `192.168.1.10:3000`). |

Otras características:

- Interfaz en español e inglés, según el idioma del sistema.
- En la TV: menú lateral con navegación por flechas, un único botón de iniciar, detener o repetir, y **Atrás** detiene la prueba en curso.
- Sin anuncios, sin cuentas y sin recopilar datos: los resultados no salen del dispositivo.
- Requiere Android 6.0 o superior.

## Descarga

El APK está en la carpeta [`Releases/`](Releases/):

- `Releases/APK Releases/`: versiones firmadas para instalar.
- `Releases/Debug Releases/`: versiones de prueba.

Para instalarlo en una TV, copia el APK con una memoria USB o con una app como *Downloader*, y permite la instalación desde fuentes desconocidas.

## Código fuente

El proyecto Android está en [`Source-Code/`](Source-Code/). En su [README](Source-Code/README.md) se explican cómo compilar, la estructura del código y todos los atajos del control remoto.

```
Imagenes/       logo, ícono, banner de TV e imagen para Google Play
Releases/       APK compilados
Source-Code/    proyecto Android (Kotlin) y la página de la prueba (web/)
```

## Créditos y licencia

La prueba de velocidad usa el motor y la interfaz web de **[SpeedTest by OpenSpeedTest™](https://github.com/openspeedtest/Speed-Test)**, de Vishnu y colaboradores, publicados bajo licencia MIT. Este repositorio nació como un fork de ese proyecto. Su documentación original, que explica cómo alojar la página web en NGINX o Docker, está en [`Source-Code/web/README.md`](Source-Code/web/README.md).

"OpenSpeedTest" es una marca de sus autores. Network Speed no es un producto oficial de OpenSpeedTest ni está respaldado por ellos.

La pestaña Internet usa los servidores públicos de prueba de velocidad de Cloudflare (`speed.cloudflare.com`).

Licencia: MIT. Ver [`License.md`](License.md).
