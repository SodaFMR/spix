# Spix

Dictado por voz para Android. Cuando hay un teclado abierto aparece una burbuja con un micrófono. Al tocarla graba la voz, y al tocarla otra vez escribe el texto en el campo que esté activo.

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figuras/dictado-movil.svg">
  <img src="docs/figuras/dictado.svg" width="100%" alt="Animación de un dictado. La persona dice «te mando el presupuesto mañana no perdón pasado mañana a primera hora», la aplicación tacha «mañana no perdón» y escribe «Te mando el presupuesto pasado mañana a primera hora.»">
</picture>
</p>

La aplicación transcribe la voz con los modelos Whisper de Groq y usa la clave gratuita de cada persona. Está escrita en Kotlin y el APK ocupa 119 kB.

## Recorrido de un dictado

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figuras/recorrido-movil.svg">
  <img src="docs/figuras/recorrido.svg" width="100%" alt="Esquema del recorrido. El audio pasa del micrófono a Whisper large v3, después a gpt-oss-20b y termina en el campo de texto. Hay un desvío por Whisper large v3 turbo si se produce un error 429, 404 o 5xx, y otro que evita gpt-oss-20b en dictados de hasta 4 palabras.">
</picture>
</p>

La aplicación comprime la voz en AAC y la envía a Groq con la clave guardada en el móvil. Diez segundos de audio ocupan unos 33 kB. Whisper large v3 los transcribe, y gpt-oss-20b quita las muletillas, corrige la puntuación y aplica las correcciones hechas al hablar.

Si Whisper large v3 ha llegado a su límite de uso o devuelve un error del servidor, la aplicación repite la petición con la versión turbo. Los dictados de hasta cuatro palabras se escriben sin refinar, así que gastan una sola petición.

Cuando un dictado falla por un problema de conexión o de Groq, el móvil guarda el último audio durante 24 horas. Se puede reintentar desde la pantalla principal.

## Estados de la burbuja

| Estado | Significado |
| :-: | :-- |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-lista-oscuro.svg"><img src="docs/figuras/burbuja-lista-claro.svg" width="80" alt="Burbuja con un micrófono"></picture><br>Lista | Un toque empieza a grabar. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-grabando-oscuro.svg"><img src="docs/figuras/burbuja-grabando-claro.svg" width="80" alt="Burbuja roja con un cuadrado blanco y un aspa pequeña"></picture><br>Grabando | El halo sigue el volumen de la voz. Un toque en la burbuja termina la grabación y un toque en el aspa la cancela. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-transcribiendo-oscuro.svg"><img src="docs/figuras/burbuja-transcribiendo-claro.svg" width="80" alt="Burbuja con un arco que gira"></picture><br>Transcribiendo | Groq está procesando el audio. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-escrito-oscuro.svg"><img src="docs/figuras/burbuja-escrito-claro.svg" width="80" alt="Burbuja con una marca de verificación"></picture><br>Escrito | El texto ya está en el campo. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-sin-voz-oscuro.svg"><img src="docs/figuras/burbuja-sin-voz-claro.svg" width="80" alt="Burbuja con una exclamación ámbar"></picture><br>Sin voz | No se ha detectado voz en la grabación. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-error-oscuro.svg"><img src="docs/figuras/burbuja-error-claro.svg" width="80" alt="Burbuja con una exclamación roja"></picture><br>Error | El dictado ha fallado. Un aviso sobre el teclado indica el motivo. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-configurar-oscuro.svg"><img src="docs/figuras/burbuja-configurar-claro.svg" width="80" alt="Burbuja con un punto ámbar en la esquina"></picture><br>Sin configurar | Falta la clave de Groq o el permiso del micrófono. |

La burbuja se mueve arrastrándola. Si se mantiene pulsada, se oculta hasta que se cierra el teclado.

## Pantallas

Las pantallas siguen el diseño de los Ajustes de Android 17. A partir de Android 12 toman los colores del tema del móvil, en modo claro y en modo oscuro.

<p>
  <img src="docs/capturas/dictado.webp" width="32%" alt="Grabación de un dictado en la aplicación Mensajes, con la burbuja roja sobre el teclado">
  <img src="docs/capturas/principal.webp" width="32%" alt="Pantalla principal de Spix con el historial de dictados">
  <img src="docs/capturas/ajustes.webp" width="32%" alt="Pantalla de ajustes de Spix">
</p>

## Instalación

Hace falta un móvil con Android 8 o posterior.

1. Descarga el APK de la [última versión](https://github.com/SodaFMR/spix/releases/latest) y ábrelo en el móvil.
2. Crea una clave en la [consola de Groq](https://console.groq.com/keys) y guárdala en la aplicación.
3. Permite el micrófono.
4. Activa el servicio de accesibilidad. La aplicación lo usa para saber cuándo hay un teclado abierto y para escribir el texto.

Si Android muestra «Ajuste restringido» en el último paso, abre Ajustes, Aplicaciones, Spix, toca los tres puntos y elige «Permitir ajustes restringidos».

Android rechaza la instalación si el móvil ya tiene una copia firmada con otra clave. En ese caso hay que desinstalar antes la copia anterior, y con ella se borran la clave de Groq y el historial.

## Consumo

| Medida | 0.1.0 | 0.2.0 |
| :-- | --: | --: |
| CPU durante 60 s sin teclado | 1,3&nbsp;ms | 0,4&nbsp;ms |
| CPU al abrir y cerrar el teclado diez veces | 28 a 29&nbsp;ms | 124 a 154&nbsp;ms |

La versión 0.2.0 trabaja más al abrir el teclado, y en esa misma prueba la burbuja de la 0.1.0 no llegaba a reaccionar.

La 0.3.0 se comparó con la 0.2.0 en una prueba distinta, con la aplicación Mensajes.

| Medida | 0.2.0 | 0.3.0 |
| :-- | --: | --: |
| CPU durante 15 s sin teclado | 0,3&nbsp;ms | 0,2&nbsp;ms |
| CPU al abrir y cerrar el teclado diez veces | 93&nbsp;ms | 100&nbsp;ms |

Todas las medidas se tomaron en un emulador de Android. La batería que gasta en un móvil está sin medir.

## Desarrollo

El código está en [`android`](android). Para compilarlo hacen falta JDK 17 y el SDK de Android con la plataforma 36. Gradle busca el SDK en la variable `ANDROID_HOME`.

```sh
cd android
./gradlew testDebugUnitTest lintDebug
./gradlew assembleRelease
```

El APK queda en `app/build/outputs/apk/release/app-release.apk`. Si no existe `keystore.properties`, Gradle lo firma con la clave de depuración del ordenador. Un APK compilado en otro ordenador lleva otra firma y Android no lo acepta como actualización.

| Paquete | Contenido |
| :-- | :-- |
| `audio` | Grabación en AAC, 16 kHz y mono |
| `core` | Lógica sin dependencias de Android, con pruebas unitarias |
| `data` | Ajustes, clave cifrada, historial y audio pendiente |
| `dictation` | Transcripción, refinado y reintentos |
| `groq` | Cliente HTTP y límites de uso |
| `service` | Servicio de accesibilidad, burbuja y escritura del texto |
| `ui` | Pantallas |

Las figuras de esta página se generan con [`docs/figuras/generar.py`](docs/figuras/generar.py).

## Versiones

Cada versión tiene una etiqueta en Git.

| Versión | Contenido |
| :-- | :-- |
| [`v0.1.0`](https://github.com/SodaFMR/spix/tree/v0.1.0) | Código original, con el nombre FreeFlow |
| [`v0.2.0`](https://github.com/SodaFMR/spix/compare/v0.1.0...v0.2.0) | Burbuja con más estados, reintento de los dictados que fallan y colores del tema |
| [`v0.3.0`](https://github.com/SodaFMR/spix/compare/v0.2.0...v0.3.0) | Nombre Spix, pantallas con el diseño de Android 17 y burbuja con relieve |

Las tres versiones comparten el identificador interno `es.vidaqr.freeflow`, así que cada una se instala como actualización de la anterior si está firmada con la misma clave.

## Origen y licencia

La aplicación adapta a Android las instrucciones y las opciones de los modelos de [FreeFlow](https://github.com/zachlatta/freeflow), de Zach Latta, publicado con licencia MIT. El texto de la licencia está en [`FreeFlow-MIT.txt`](android/licenses/FreeFlow-MIT.txt). Los iconos son [Material Symbols](https://github.com/google/material-design-icons), de Google, con [licencia Apache 2.0](android/licenses/Material-Symbols-Apache-2.0.txt). La versión 0.1.0 la hizo un amigo.
